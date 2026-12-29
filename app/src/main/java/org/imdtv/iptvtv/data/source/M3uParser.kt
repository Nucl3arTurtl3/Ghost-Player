package org.imdtv.iptvtv.data.source

import org.imdtv.iptvtv.data.model.Kind
import java.io.InputStream

data class M3uEntry(val name: String, val attrs: Map<String, String>, val url: String, val drm: Drm? = null)

data class M3uParseResult(val entries: List<M3uEntry>, val skipped: Int)

object M3uParser {
    private val ATTR = Regex("""([\w-]+)="([^"]*)"""")
    private val SXXEYY = Regex("""(?i)\bS(?:eason\s*)?(\d{1,2})\s*E(\d{1,3})\b""")
    /** What the #EXTM3U line may say for every entry without its own. */
    private val HEADER_KEYS = setOf("catchup", "catchup-source", "catchup-days", "tvg-shift")
    private val VOD_EXT = setOf("mp4", "mkv", "avi", "mov", "m4v", "wmv", "flv", "webm", "mpg", "mpeg")

    /** Streams line by line; never holds more than the parsed entries in memory. */
    fun parse(input: InputStream): M3uParseResult {
        val entries = ArrayList<M3uEntry>()
        var skipped = 0
        val header = HashMap<String, String>() // #EXTM3U defaults
        var pending: Pair<String, Map<String, String>>? = null
        val headers = LinkedHashMap<String, String>() // #EXTVLCOPT http-user-agent / http-referrer of the pending entry
        // #KODIPROP lines may come before or after #EXTINF, so they last until the next URL line.
        var drmType: String? = null
        var drmKey: String? = null
        val propHeaders = LinkedHashMap<String, String>()
        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                val line = raw.removePrefix("﻿").trim()
                when {
                    line.isEmpty() -> Unit
                    line.startsWith("#EXTINF", ignoreCase = true) -> {
                        if (pending != null) skipped++
                        pending = parseExtinf(line)
                        headers.clear()
                        // Some playlists (iptv-org) put the headers in the #EXTINF line itself.
                        pending!!.second.let { a ->
                            (a["http-user-agent"] ?: a["user-agent"])?.let { headers["User-Agent"] = it }
                            (a["http-referrer"] ?: a["http-referer"])?.let { headers["Referer"] = it }
                        }
                    }
                    line.startsWith("#EXTM3U", ignoreCase = true) ->
                        ATTR.findAll(line).forEach { m -> m.groupValues[1].lowercase().takeIf { it in HEADER_KEYS }?.let { header[it] = m.groupValues[2] } }
                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                        val (k, v) = line.substring(11).split('=', limit = 2).let { it[0].trim().lowercase() to it.getOrElse(1) { "" }.trim() }
                        when (k) { "http-user-agent" -> headers["User-Agent"] = v; "http-referrer", "http-referer" -> headers["Referer"] = v; "http-origin" -> headers["Origin"] = v }
                    }
                    line.startsWith("#EXTHTTP:", ignoreCase = true) -> propHeaders += jsonHeaders(line.substring(9))
                    line.startsWith("#KODIPROP:", ignoreCase = true) -> {
                        val (k, v) = line.substring(10).split('=', limit = 2).let { it[0].trim().lowercase() to it.getOrElse(1) { "" }.trim() }
                        when (k) {
                            "inputstream.adaptive.license_type" -> drmType = v
                            "inputstream.adaptive.license_key" -> drmKey = v
                            // Kodi 21: keysystem|key-or-url|headers
                            "inputstream.adaptive.drm_legacy" -> v.split('|', limit = 2).let { drmType = it[0]; drmKey = it.getOrNull(1) }
                            "inputstream.adaptive.stream_headers" -> propHeaders += splitStreamHeaders("|$v").second
                            "inputstream.adaptive.manifest_type" -> v.lowercase().takeIf { it == "mpd" || it == "hls" }?.let { propHeaders[MANIFEST_TYPE] = it }
                            "mimetype" -> when (v.lowercase()) { "application/dash+xml" -> "mpd"; "application/x-mpegurl", "application/vnd.apple.mpegurl" -> "hls"; else -> null }?.let { propHeaders.putIfAbsent(MANIFEST_TYPE, it) }
                        }
                    }
                    line.startsWith("#") -> Unit // #EXTM3U, #EXTGRP …
                    else -> {
                        pending?.let { (name, attrs) ->
                            val drm = drmType?.takeIf { it.isNotBlank() }?.let { Drm(it, drmKey?.takeIf(String::isNotBlank)) }
                            entries += M3uEntry(name, if (header.isEmpty()) attrs else header + attrs, addStreamHeaders(line, propHeaders + headers), drm)
                            pending = null
                            headers.clear()
                        }
                        drmType = null; drmKey = null; propHeaders.clear()
                    }
                }
            }
        }
        if (pending != null) skipped++
        return M3uParseResult(entries, skipped)
    }

    /** `#EXTINF:-1 key="v, w" …,Display Name` — the name starts after the first comma outside quotes. */
    private fun parseExtinf(line: String): Pair<String, Map<String, String>> {
        var inQuote = false
        var split = -1
        for (i in line.indices) {
            when (line[i]) {
                '"' -> inQuote = !inQuote
                ',' -> if (!inQuote) { split = i; break }
            }
        }
        val header = if (split >= 0) line.substring(0, split) else line
        val name = if (split >= 0) line.substring(split + 1).trim() else ""
        val attrs = ATTR.findAll(header).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
        return name.ifEmpty { attrs["tvg-name"].orEmpty() } to attrs
    }

    /** `#EXTHTTP:{"cookie":"…","user-agent":"…"}`: what to send with the link. What belongs to the connection itself is left out. */
    private fun jsonHeaders(json: String): Map<String, String> = runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(json.trim()) as kotlinx.serialization.json.JsonObject
        o.keys.filter { it.trim().lowercase() !in OWN_HEADERS }.mapNotNull { k ->
            val v = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty().trim().takeIf { t -> t.isNotEmpty() && t.none { it == '\r' || it == '\n' } } ?: return@mapNotNull null
            when (k.trim().lowercase()) { "user-agent" -> "User-Agent"; "referer", "referrer" -> "Referer"; "cookie" -> "Cookie"; "origin" -> "Origin"; else -> k.trim() } to v
        }.toMap()
    }.getOrDefault(emptyMap())
    private val OWN_HEADERS = setOf("host", "connection", "content-length", "transfer-encoding", "range", "accept-encoding")

    /** The groups a channel is in: `group-title="Sports;HD"` is both, as in Kodi. */
    fun groups(e: M3uEntry): List<String> = e.attrs["group-title"].orEmpty().split(';').map(String::trim).filter(String::isNotEmpty).distinct()

    /** `tvg-shift` in hours ("+1", "-4.5") as minutes: its guide is another channel's, that much later. Null = none, or nonsense. */
    fun guideShift(e: M3uEntry): Int? = e.attrs["tvg-shift"]?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it != 0.0 && it in -24.0..24.0 }?.let { Math.round(it * 60).toInt() }

    /** (archiveDays, packed "type|template") from the catchup attributes; (null, null) when the entry has none. */
    fun catchUp(e: M3uEntry): Pair<Int?, String?> {
        val a = e.attrs
        val type = a["catchup"]?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
        val src = a["catchup-source"]?.trim()?.takeIf(String::isNotEmpty)
        val days = listOf("catchup-days", "tvg-rec", "timeshift").firstNotNullOfOrNull { a[it]?.trim()?.toIntOrNull()?.takeIf { d -> d > 0 } }
        val packed = if (type == null && src == null) null else "${type ?: "default"}|${src.orEmpty()}"
        return (days ?: if (packed != null) 7 else null) to packed
    }

    fun classify(e: M3uEntry): Kind {
        if (org.imdtv.iptvtv.data.catalogue.RadioMarks.isMarked(e.attrs["radio"])) return Kind.LIVE
        val path = e.url.substringBefore('|').substringBefore('?').substringBefore('#')
        val lower = path.lowercase()
        // #225: Stalker playlists turned into M3U link films as ".../movie.php?...&type=movie".
        val query = e.url.substringBefore('|').substringAfter('?', "").lowercase().split('&')
        return when {
            "type=series" in query -> Kind.SERIES // before the path: those playlists link episodes as movie.php?...&type=series too
            "/movie/" in lower || lower.endsWith("/movie.php") || "type=movie" in query || "type=vod" in query -> Kind.MOVIE
            "/series/" in lower || lower.endsWith("/series.php") -> Kind.SERIES
            lower.substringAfterLast('/').substringAfterLast('.', "") in VOD_EXT -> Kind.MOVIE
            else -> Kind.LIVE
        }
    }

    fun seasonEpisode(title: String): Pair<Int, Int>? =
        SXXEYY.find(title)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }

    /** Title text before the SxxEyy marker, e.g. "Harbour Lights" for "Harbour Lights S02E04". */
    fun seriesTitle(title: String): String? =
        SXXEYY.find(title)?.let { title.substring(0, it.range.first).trim().trimEnd('-', '|', ':', '.').trim() }
            ?.takeIf { it.isNotEmpty() }
}
