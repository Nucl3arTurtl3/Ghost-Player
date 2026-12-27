package org.imdtv.iptvtv.data.epg

import java.util.Locale

/**
 * One guide file of epgshare01, for Settings › TV guide › Free guides by country. The idea, the size limit and the networks' names follow
 * VesperTV (GPL-3.0, see NOTICE). [code]: "UK1", "BR2", "BEIN1"; [bytes]: its size as downloaded, when the site says.
 */
data class FreeGuide(val code: String, val url: String, val bytes: Long?) {
    /** ISO code of a country's guide; null = a network's. */
    val country: String? = COUNTRY.matchEntire(code)?.groupValues?.get(1)?.let { if (it == "UK") "GB" else it }

    /** "United Kingdom", "Brazil 2", "beIN". */
    fun name(locale: Locale): String {
        val part = code.takeLastWhile(Char::isDigit).toIntOrNull() ?: 1
        val key = code.trimEnd { it.isDigit() }
        val base = country?.let { Locale("", it).getDisplayCountry(locale) } ?: NETWORKS[key]
            ?: key.split('_', ' ').filter { it.isNotEmpty() }.joinToString(" ") { w -> if (w.length <= 3) w else w.lowercase().replaceFirstChar(Char::uppercase) }
        return if (part > 1) "$base $part" else base
    }

    companion object {
        private val COUNTRY = Regex("""([A-Z]{2})\d*""")
        private val ROW = Regex("""href="(epg_ripper_([^"/]+?)\.xml\.gz)"[^>]*>[^<]*</a>\s*(?:\d{2}-[A-Za-z]{3}-\d{4} \d{2}:\d{2})?\s*(\d+)?""")
        /** The site's "all sources" guide is ~200 MB: too much for a TV box. */
        private const val MAX_BYTES = 60L * 1024 * 1024
        private val NETWORKS = mapOf("ALJAZEERA" to "Al Jazeera", "AMCCHANNELS" to "AMC Channels", "ASIANTELEVISION" to "Asian Television", "BEIN" to "beIN",
            "DELUXEMUSIC" to "Deluxe Music", "DIRECTVSPORTS" to "DirecTV Sports", "DISTROTV" to "DistroTV", "DRAFTKINGS" to "DraftKings", "FANDUEL" to "FanDuel",
            "MUSICBOX" to "Music Box", "RAKUTEN" to "Rakuten TV", "RALLY_TV" to "Rally TV", "SPORTKLUB" to "Sport Klub", "SSPORTPLUS" to "S Sport Plus",
            "TBNPLUS" to "TBN+", "THESPORTPLUS" to "The Sport Plus", "US_LOCALS" to "US Local Channels", "US_SPORTS" to "US Sports", "WHALETVPLUS" to "Whale TV+")

        /** The files of the site's list; not the whole-world one, nor the made-up placeholder guides. */
        fun parse(html: String): List<FreeGuide> = ROW.findAll(html).mapNotNull { m ->
            val (file, code, size) = m.destructured
            FreeGuide(code, EPGSHARE_BASE + file, size.toLongOrNull()).takeUnless { code.startsWith("ALL_SOURCES") || code.startsWith("DUMMY") || (it.bytes ?: 0) > MAX_BYTES }
        }.distinctBy { it.code }.toList()
    }
}
