package org.imdtv.iptvtv.data.source

import org.imdtv.iptvtv.data.model.Kind

/** The address of the playlist the user's own saved links are in: its entries are kept with it (ProviderEntity.links), nothing is downloaded. */
const val MY_LINKS = "ghost:my-links"

/** One saved link. [url] carries its headers as any saved link does (see [withStreamHeaders]). */
data class MyLink(val name: String, val url: String)

object MyLinks {
    fun read(text: String): List<MyLink> = M3uParser.parse(text.byteInputStream()).entries.map { MyLink(it.name, it.url) }
    fun write(links: List<MyLink>, group: String): String = links.joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 group-title=\"${group.replace('"', '\'').replace(';', ',')}\",${line(it.name)}\n${it.url}" }
    /** [link] first in the list; the same address again only takes the new name. */
    fun with(links: List<MyLink>, link: MyLink): List<MyLink> = listOf(link) + links.filter { it.url != link.url }

    /** What was typed or pasted as a link that can be opened, else null. */
    fun make(typed: String, name: String, agent: String, referer: String): MyLink? {
        val t = typed.trim().let { if ("://" in it || !WEB.containsMatchIn(it)) it else "http://$it" }
        val url = t.takeIf { u -> LINK.matches(u.substringBefore('|')) && u.none { it == '\n' || it == '\r' } } ?: return null
        val headers = buildMap { agent.trim().takeIf { it.isNotEmpty() }?.let { put("User-Agent", it) }; referer.trim().takeIf { it.isNotEmpty() }?.let { put("Referer", it) } }
        return MyLink(line(name).ifEmpty { nameOf(url) }, addStreamHeaders(url, headers))
    }

    /** A film or episode (it can be paused and skipped through) rather than a channel. */
    fun isVideo(url: String): Boolean = M3uParser.classify(M3uEntry("", emptyMap(), splitStreamHeaders(url).first)) != Kind.LIVE

    /** A list of channels, not one of them: an m3u8 is a stream, a plain m3u or a panel's get.php isn't. */
    fun isPlaylist(url: String): Boolean = splitStreamHeaders(url).first.let { u -> u.substringBefore('?').lowercase().let { it.endsWith(".m3u") || it.endsWith("/get.php") } }

    private fun nameOf(url: String): String = url.substringBefore('|').substringBefore('?').substringBefore('#').substringAfter("://").trimEnd('/').let { p ->
        val last = p.substringAfterLast('/', "").substringBeforeLast('.')
        (if (last.length > 2 && !last.all(Char::isDigit) && last !in setOf("index", "playlist", "master")) runCatching { java.net.URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last) else p.substringBefore('/').substringAfterLast('@')).ifEmpty { "Link" }
    }.let(::line)
    private fun line(s: String) = s.replace('\n', ' ').replace('\r', ' ').trim()
    private val LINK = Regex("""^(https?|rtsp|rtmps?|rtp|udp|srt|mms|mmsh)://[^\s/][^\s]*$""", RegexOption.IGNORE_CASE)
    private val WEB = Regex("""^[\w-]+(\.[\w-]+)+(:\d+)?/\S*$""")
}
