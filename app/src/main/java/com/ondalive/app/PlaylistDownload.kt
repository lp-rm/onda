package com.ondalive.app

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.zip.ZipException
import javax.net.ssl.SSLException

internal suspend fun <T> readPlaylistResponse(
    source: URI,
    xtream: Boolean,
    connectTimeoutMillis: Int = 12_000,
    readTimeoutMillis: Int = 60_000,
    decode: (InputStream, URI) -> T,
): T {
    val context = currentCoroutineContext()
    var retry = false
    while (true) {
        var address = source
        var downloading = false
        try {
            repeat(6) {
                context.ensureActive()
                val connection = address.toURL().openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = connectTimeoutMillis
                    connection.readTimeout = readTimeoutMillis
                    connection.setRequestProperty("User-Agent", "Onda Live/1.0")
                    connection.setRequestProperty("Accept", "application/vnd.apple.mpegurl, application/x-mpegURL, */*")
                    if (retry) {
                        connection.setRequestProperty("Connection", "close")
                        connection.setRequestProperty("Accept-Encoding", "identity")
                    }

                    when (val status = connection.responseCode) {
                        301, 302, 303, 307, 308 -> {
                            address = connection.getHeaderField("Location")?.let { webUri(it, address) }
                                ?: throw PlaylistException("The playlist server sent an invalid redirect.")
                        }
                        401, 403 -> throw PlaylistException(
                            if (xtream) "The Xtream server denied access. Check your username and password."
                            else "The playlist server denied access. Check the URL and credentials.",
                        )
                        404 -> throw PlaylistException(
                            if (xtream) "The Xtream login endpoint wasn’t found. Check the server address."
                            else "The playlist wasn’t found. Check the URL and try again.",
                        )
                        in 200..299 -> {
                            downloading = true
                            return connection.inputStream.use { input ->
                                gzipOrPlainStream(input).use { decode(it, address) }
                            }
                        }
                        else -> throw PlaylistException("The playlist server returned an error ($status).")
                    }
                } finally {
                    connection.disconnect()
                }
            }
            throw PlaylistException("The playlist server redirected too many times.")
        } catch (failure: IOException) {
            if (retry || failure is SSLException || failure is UnknownHostException || failure is SocketTimeoutException) {
                throw PlaylistException(
                    when (failure) {
                        is UnknownHostException -> "Couldn’t find the playlist server. Check the server address."
                        is SSLException -> "Couldn’t make a secure connection to the playlist server."
                        is SocketTimeoutException -> if (downloading) {
                            "The playlist download stopped responding. Try again."
                        } else {
                            "The playlist server didn’t start the download in time. Try again."
                        }
                        is SocketException -> "The connection to the playlist server failed. Try again."
                        is EOFException, is ZipException -> "The playlist download was incomplete or damaged. Try again."
                        else -> "Couldn’t download the playlist. Check your connection and try again."
                    },
                )
            }
            retry = true
            delay(750)
        }
    }
}
