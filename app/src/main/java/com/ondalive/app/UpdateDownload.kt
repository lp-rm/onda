package com.ondalive.app

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal data class OndaRelease(
    val versionCode: Long,
    val versionName: String,
    val sizeBytes: Long,
    val sha256: String,
    val notes: String,
) : java.io.Serializable

internal fun parseRelease(text: String): OndaRelease {
    val json = JSONObject(text)
    return OndaRelease(
        json.getLong("versionCode"),
        json.getString("versionName"),
        json.getLong("sizeBytes"),
        json.getString("sha256").lowercase(),
        json.optString("notes").trim().take(400),
    ).also {
        require(it.versionCode in 1..Int.MAX_VALUE.toLong())
        require(it.versionName.matches(Regex("""\d{1,6}\.\d{1,6}\.\d{1,6}""")))
        require(it.sizeBytes in 1..128L * 1024 * 1024)
        require(it.sha256.matches(Regex("[a-f0-9]{64}")))
    }
}

internal fun isUpdateUrl(url: URL): Boolean =
    url.protocol == "https" && url.userInfo == null && url.port in listOf(-1, 443) &&
        url.host in setOf("github.com", "release-assets.githubusercontent.com",
            "objects.githubusercontent.com", "github-releases.githubusercontent.com")

private fun <T> Network.readAsset(name: String, read: (InputStream) -> T): T {
    var url = URL("https://github.com/${BuildConfig.UPDATES_REPO}/releases/latest/download/$name")
    repeat(5) {
        require(isUpdateUrl(url))
        val connection = openConnection(url) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            when (connection.responseCode) {
                200 -> return connection.inputStream.use(read)
                301, 302, 303, 307, 308 -> url = URL(url, requireNotNull(connection.getHeaderField("Location")))
                else -> error("Release unavailable")
            }
        } finally {
            connection.disconnect()
        }
    }
    error("Too many redirects")
}

internal fun verifiedDownload(
    directory: File,
    release: OndaRelease,
    checkActive: () -> Unit,
    download: ((InputStream) -> Unit) -> Unit,
): File {
    directory.mkdirs()
    val apk = File(directory, "Onda.apk")
    val partial = File(directory, "download.part")
    fun matches(file: File): Boolean {
        if (file.length() != release.sizeBytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == release.sha256
    }
    if (matches(apk)) return apk
    checkActive()
    apk.delete()
    try {
        download { input ->
            partial.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= release.sizeBytes)
                    output.write(buffer, 0, count)
                }
            }
        }
        check(matches(partial) && partial.renameTo(apk))
        return apk
    } finally {
        partial.delete()
    }
}

internal fun Context.updateDirectory() = File(cacheDir, "updates")

@Suppress("DEPRECATION")
private fun Context.verifyInstaller(apk: File, release: OndaRelease): Boolean {
    val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
    val flags = if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = packageManager.getPackageInfo(packageName, flags)
    val update = packageManager.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
    fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        signingInfo?.apkContentsSigners.orEmpty().toSet() else signatures.orEmpty().toSet()
    return update.packageName == packageName &&
        update.versionName == release.versionName &&
        PackageInfoCompat.getLongVersionCode(update) == release.versionCode &&
        release.versionCode > PackageInfoCompat.getLongVersionCode(installed) &&
        installed.signers().isNotEmpty() && update.signers() == installed.signers()
}

// A cancelled HTTP read can take a moment to return after the app loses focus.
private val downloadLock = Mutex()

internal suspend fun Context.checkForUpdate(): OndaRelease? = downloadLock.withLock {
    withContext(Dispatchers.IO) { fetchUpdate() }
}

private suspend fun Context.fetchUpdate(): OndaRelease? {
    val manager = getSystemService(ConnectivityManager::class.java)
    val network = manager.activeNetwork ?: return null
    val capabilities = manager.getNetworkCapabilities(network) ?: return null
    if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
        !(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) return null
    val directory = updateDirectory()
    val release = network.readAsset("version.json") { input ->
        val bytes = ByteArray(8192)
        var size = 0
        while (size < bytes.size) {
            val count = input.read(bytes, size, bytes.size - size)
            if (count < 0) break
            size += count
        }
        require(size < bytes.size)
        parseRelease(String(bytes, 0, size, Charsets.UTF_8))
    }
    currentCoroutineContext().ensureActive()
    if (release.versionCode <= BuildConfig.VERSION_CODE) {
        File(directory, "Onda.apk").delete()
        return null
    }
    val job = currentCoroutineContext()
    val apk = verifiedDownload(directory, release, checkActive = {
        job.ensureActive()
    }) {
        check(manager.activeNetwork == network && !manager.isActiveNetworkMetered)
        network.readAsset("Onda.apk", it)
    }
    job.ensureActive()
    if (!verifyInstaller(apk, release)) {
        apk.delete()
        return null
    }
    return release
}
