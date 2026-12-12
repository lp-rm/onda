package com.ondalive.app

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.io.EOFException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLException

private val StartupDelays = longArrayOf(1_000L, 2_000L, 4_000L)
private const val MaxStartupDelayMs = 5_000L

internal fun startupRetryDelayMs(
    attempt: Int,
    httpStatus: Int? = null,
    transientNetwork: Boolean = false,
    retryAfter: String? = null,
    nowMillis: Long = System.currentTimeMillis(),
): Long {
    val delay = StartupDelays.getOrNull(attempt - 1) ?: return C.TIME_UNSET
    val backoff = when (httpStatus) {
        null -> if (transientNetwork) delay else return C.TIME_UNSET
        403 -> if (attempt == 1) 2_500L else return C.TIME_UNSET
        408, 429, in 500..599 -> delay
        else -> return C.TIME_UNSET
    }
    if (retryAfter == null) return backoff
    val retryAfterMs = parseRetryAfter(retryAfter.trim(), nowMillis) ?: return C.TIME_UNSET
    return maxOf(backoff, retryAfterMs)
}

private fun parseRetryAfter(value: String, nowMillis: Long): Long? {
    if (value.isNotEmpty() && value.all { it in '0'..'9' }) {
        val seconds = value.toLongOrNull() ?: return null
        return seconds.takeIf { it <= MaxStartupDelayMs / 1_000L }?.times(1_000L)
    }
    val position = ParsePosition(0)
    val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("GMT")
    }
    val retryAt = format.parse(value, position)?.time ?: return null
    if (position.index != value.length) return null
    return (retryAt - nowMillis).coerceAtLeast(0).takeIf { it <= MaxStartupDelayMs }
}

@OptIn(UnstableApi::class)
internal class StartupLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy() {
    @Volatile var allowStartupRetries = true
    @Volatile var hasStarted = false
    private var retries = 0
    private var retriedForbidden = false

    @Synchronized
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        if (hasStarted) return super.getRetryDelayMsFor(loadErrorInfo)
        if (!allowStartupRetries || retries >= StartupDelays.size) return C.TIME_UNSET

        val causes = generateSequence<Throwable>(loadErrorInfo.exception) { it.cause }.toList()
        if (causes.any { it is SSLException || it is CertificateException || it is ParserException }) return C.TIME_UNSET
        val response = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        val forbidden = response?.responseCode == 403
        if (forbidden && retriedForbidden) return C.TIME_UNSET
        val transientNetwork = response == null && causes.any { cause ->
            cause is SocketException || cause is SocketTimeoutException || cause is UnknownHostException ||
                cause is EOFException || (cause is DataSourceException &&
                (cause.reason == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    cause.reason == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        }
        val delay = startupRetryDelayMs(
            attempt = if (forbidden) 1 else retries + 1,
            httpStatus = response?.responseCode,
            transientNetwork = transientNetwork,
            retryAfter = response?.headerFields?.entries?.firstOrNull { it.key.equals("Retry-After", true) }
                ?.value?.firstOrNull(),
        )
        if (delay != C.TIME_UNSET) {
            retries++
            if (forbidden) retriedForbidden = true
        }
        return delay
    }
}
