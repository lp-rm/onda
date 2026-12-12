package com.ondalive.app

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

internal class XtreamSource(val playlistUrl: URI, val playlistId: String, val name: String)

internal fun xtreamSource(server: String, username: String, password: String): XtreamSource {
    val address = server.trim()
    val url = webUri(
        when {
            "://" in address -> address
            address.startsWith("//") -> "https:$address"
            else -> "https://$address"
        },
    ) ?: throw PlaylistException("Enter a valid HTTP or HTTPS server address.")
    if (url.rawUserInfo != null || url.rawQuery != null || url.rawFragment != null) {
        throw PlaylistException("Enter the server address without login details, a query, or a fragment.")
    }
    if (url.port != -1 && url.port !in 1..65535) throw PlaylistException("Enter a valid server port.")

    val user = username.trim()
    if (user.isEmpty() || password.isEmpty()) throw PlaylistException("Enter your username and password.")
    val scheme = url.scheme.lowercase(Locale.ROOT)
    val host = url.host.lowercase(Locale.ROOT)
    val authority = if (':' in host && !host.startsWith('[')) "[$host]" else host
    val defaultPort = if (scheme == "https") 443 else 80
    val port = if (url.port == -1 || url.port == defaultPort) "" else ":${url.port}"
    var path = url.normalize().rawPath.trimEnd('/')
    val endpoint = path.substringAfterLast('/').lowercase(Locale.ROOT)
    if (endpoint in setOf("get.php", "player_api.php", "panel_api.php", "xmltv.php")) {
        path = path.substringBeforeLast('/')
    }

    val base = "$scheme://$authority$port$path"
    val encodedUser = encodeCredential(user)
    val encodedPassword = encodeCredential(password)
    val playlistUrl = URI("$base/get.php?username=$encodedUser&password=$encodedPassword&type=m3u_plus&output=ts")
    return XtreamSource(playlistUrl, libraryId("xtream\n$base\n$encodedUser"), host)
}

internal fun isXtreamLiveStream(source: URI, stream: URI): Boolean {
    val basePath = source.rawPath.substringBeforeLast('/')
    val routedPath = stream.rawPath.orEmpty().removePrefix("$basePath/").trimStart('/')
    val category = routedPath.substringBefore('/').lowercase(Locale.ROOT)
    return (category != "movie" && category != "series") || routedPath.count { it == '/' } < 3
}

private fun encodeCredential(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
