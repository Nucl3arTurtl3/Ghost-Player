package org.imdtv.iptvtv.data.source

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Per-stream HTTP headers carried on the link, Kodi style: `url|User-Agent=…&Referer=…` (values percent-encoded).
 * M3U `#EXTVLCOPT:http-user-agent=` / `http-referrer=` lines are stored this way too, so no extra column is needed.
 */
fun splitStreamHeaders(url: String): Pair<String, Map<String, String>> {
    val bar = url.indexOf('|')
    if (bar < 0) return url to emptyMap()
    val headers = url.substring(bar + 1).split('&').mapNotNull { kv ->
        val (k, v) = kv.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        val name = when (k.trim().lowercase()) { "user-agent" -> "User-Agent"; "referer", "referrer" -> "Referer"; else -> k.trim() }
        name to runCatching { URLDecoder.decode(v.replace("+", "%2B"), "UTF-8") }.getOrDefault(v)
    }.toMap()
    return url.substring(0, bar) to headers
}

fun withStreamHeaders(url: String, headers: Map<String, String>): String =
    if (headers.isEmpty()) url
    else url + "|" + headers.entries.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8").replace("+", "%20") }

/** Kept among a saved link's headers: what #KODIPROP manifest_type says the stream is, "mpd" or "hls". Never sent to the server. */
const val MANIFEST_TYPE = "x-manifest-type"

/** [line], a playlist's link, with [more] added to the headers it has of its own, which win. */
fun addStreamHeaders(line: String, more: Map<String, String>): String {
    if ('|' !in line) return withStreamHeaders(line, more)
    val missing = more - splitStreamHeaders(line).second.keys
    return if (missing.isEmpty()) line else line + "&" + withStreamHeaders("", missing).drop(1)
}

/** What to request for a saved link: the login filled in, link headers (Kodi/EXTVLCOPT) over the playlist's user agent. */
data class StreamRequest(val url: String, val headers: Map<String, String>, /** The playlist's VPN, empty = none. */ val vpnId: String = "", /** See [MANIFEST_TYPE]; null = not said. */ val manifestType: String? = null)

fun streamRequest(savedUrl: String, userAgent: String?, login: org.imdtv.iptvtv.data.security.Login?, vpnId: String): StreamRequest {
    val (address, all) = splitStreamHeaders(savedUrl)
    val headers = all - MANIFEST_TYPE
    val agent = headers["User-Agent"] ?: userAgent
    return StreamRequest(org.imdtv.iptvtv.data.security.withLogin(address, login),
        if (agent == null) headers else headers + ("User-Agent" to agent), vpnId, all[MANIFEST_TYPE])
}
