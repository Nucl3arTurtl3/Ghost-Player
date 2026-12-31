package org.imdtv.iptvtv.data.epg

import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/*
 * "Which guide channel is this channel": near matches for the channels [EpgMatcher] leaves without a guide.
 * Adapted from VesperTV (GPL-3.0, see NOTICE), lib/services/guide_matching.dart, December 2026.
 */

/** A guide channel with every name it goes by. */
data class GuideEntry(val sourceId: Long, val xmltvId: String, val names: List<String>) {
    val key get() = org.imdtv.iptvtv.data.db.ProgrammeEntity.key(sourceId, xmltvId)
    val label get() = names.firstOrNull() ?: xmltvId
}

/** [score] 0..1; 1 = the same name once tags, quality and spacing are ignored. */
data class GuideSuggestion(val entry: GuideEntry, val score: Double)

/** A name taken apart: its words, and the two-letter country of a tag ("US:", "[UK]", ".ca" on an id), if any. */
internal class GuideName(val words: List<String>, val region: String?) {
    val joined = words.joinToString("")
    val numbers = words.filterTo(HashSet()) { it[0].isDigit() }

    companion object {
        private val QUALITY = setOf("hd", "fhd", "uhd", "sd", "hdr", "hevc", "h265", "h264", "raw", "4k", "8k", "2160p", "1080p", "1080i", "720p", "50fps", "60fps",
            "hq", "lq", "fullhd", "backup", "vip")
        private val NUMBERS = mapOf("one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5")
        /** A short tag before ":", "|" or " - ", or in brackets; "ESPN 2 - Live" keeps its name. */
        private val TAG = Regex("""^\s*(?:[\[(|]\s*([^\s\])|:]{1,6})\s*[\])|]|([^\s:|\-\[\]()]{1,6})\s*(?::|\||\s-\s))\s*""")
        private val TAIL_TAG = Regex("""\s*[\[(]\s*([A-Za-z]{2,3})\s*[\])]\s*$""")
        private val LETTERS_DIGITS = Regex("""^([\p{L}]+)(\d+)$|^(\d+)([\p{L}]+)$""")
        private val CAMEL = Regex("""(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])""")
        private val MARKS = Regex("""[\p{M}]+""")
        private val SPLIT = Regex("""[^\p{L}\p{N}]+""")

        fun region(tag: String): String? = when (val t = tag.trim().lowercase()) {
            "uk", "gbr" -> "gb"; "usa" -> "us"; "can" -> "ca"
            else -> t.takeIf { it.length == 2 && it.all { c -> c in 'a'..'z' } }
        }

        fun of(name: String): GuideName {
            // Raised letters as plain ones, or a "ᴴᴰ" would stay in the name.
            var rest = Normalizer.normalize(name, Normalizer.Form.NFKC)
            var region: String? = null
            repeat(2) { // "AM | US: ESPN": the tag next to the name wins
                val m = TAG.find(rest)?.takeIf { it.range.last + 1 < rest.length } ?: return@repeat
                region = region(m.groupValues[1].ifEmpty { m.groupValues[2] }) ?: region
                rest = rest.substring(m.range.last + 1)
            }
            TAIL_TAG.find(rest)?.let { if (region == null) region = region(it.groupValues[1]); rest = rest.substring(0, it.range.first) }
            return GuideName(words(rest), region)
        }

        /** "BBCOne.uk", "ESPN.us": the part before the first dot; a two-letter last part is the country. */
        fun ofId(id: String): GuideName {
            val parts = id.split('.')
            return GuideName(words(parts.first().replace(CAMEL, " ")), if (parts.size > 1) region(parts.last()) else null)
        }

        private fun words(text: String): List<String> {
            val plain = Normalizer.normalize(text.replace("+", " plus ").replace("&", " and "), Normalizer.Form.NFD).replace(MARKS, "").lowercase()
            val out = ArrayList<String>()
            for (w in plain.split(SPLIT)) {
                if (w.isEmpty() || w in QUALITY) continue
                val m = LETTERS_DIGITS.find(w)
                if (m != null) out += m.groupValues.drop(1).filter { it.isNotEmpty() } else out += NUMBERS[w] ?: w
            }
            return out
        }
    }
}

/** Suggests guide channels for channel names; built once for a set of [entries]. Of equally good ones, those [live] (with programmes) come first. */
class GuideSuggester(private val entries: List<GuideEntry>, private val live: (GuideEntry) -> Boolean = { false }) {
    private val names: List<List<GuideName>> = entries.map { e ->
        val id = GuideName.ofId(e.xmltvId)
        (e.names.map(GuideName::of) + id).filter { it.words.isNotEmpty() }.map { GuideName(it.words, it.region ?: id.region) } // the id's country goes with every name
    }
    private val byJoined = HashMap<String, MutableList<Int>>()
    private val byWord = HashMap<String, MutableList<Int>>()
    private val byStart = HashMap<String, MutableList<Int>>()

    init {
        fun put(map: HashMap<String, MutableList<Int>>, k: String, i: Int) = map.getOrPut(k) { ArrayList(2) }.let { if (it.lastOrNull() != i) it += i }
        names.forEachIndexed { i, l -> l.forEach { n ->
            put(byJoined, n.joined, i)
            n.words.forEach { w -> put(byWord, w, i); if (w.length >= 5) put(byStart, w.substring(0, 4), i) }
        } }
    }

    /** The best [max] for [channel], best first, none below [least]. [country]: the channel's (ISO code), when its name doesn't say. */
    fun suggest(channel: String, country: String? = null, max: Int = 3, least: Double = 0.6): List<GuideSuggestion> {
        val name = GuideName.of(channel).let { GuideName(it.words, it.region ?: country?.lowercase()) }
        if (name.words.isEmpty()) return emptyList()
        val pool = LinkedHashSet<Int>()
        byJoined[name.joined]?.let(pool::addAll)
        // Its rarest words first: "sports" is in thousands of names and says little about which one this is.
        for (l in name.words.distinct().filterNot { it[0].isDigit() }.mapNotNull { byWord[it] }.sortedBy { it.size }) if (pool.isEmpty() || pool.size + l.size <= POOL) pool += l.take(POOL)
        if (pool.size < 5) name.words.filter { it.length >= 5 }.forEach { w -> byStart[w.substring(0, 4)]?.let { pool += it.take(POOL) } }
        return pool.map { i -> GuideSuggestion(entries[i], names[i].maxOfOrNull { score(name, it) } ?: 0.0) }.filter { it.score >= least }
            .sortedWith(compareByDescending<GuideSuggestion> { it.score }.thenByDescending { live(it.entry) }.thenBy { it.entry.names.firstOrNull()?.length ?: 0 }).take(max)
    }

    internal fun score(a: GuideName, b: GuideName): Double {
        var s = if (a.joined == b.joined) 1.0 else max(wordScore(a.words, b.words), likeness(a.joined, b.joined) * 0.95)
        if (a.numbers != b.numbers) s *= 0.4 // TSN 1 is never TSN 2
        if (a.region != null && b.region != null) s = if (a.region == b.region) min(1.0, s + 0.05) else s * 0.75
        return s
    }

    private fun weight(w: String) = if (w[0].isDigit()) 2.0 else 1 / ln(2.7 + (byWord[w]?.size ?: 0) / 20.0)

    /** How much of both names' words are shared, rare words counting more; one a letter or two off still counts, mostly. */
    private fun wordScore(a: List<String>, b: List<String>): Double {
        val left = b.toMutableList()
        var hit = 0.0
        for (w in a) {
            var at = left.indexOf(w); var near = 1.0
            if (at < 0 && !w[0].isDigit()) {
                near = 0.85
                at = left.indexOfFirst { u -> val len = max(w.length, u.length); len >= 5 && !u[0].isDigit() && (if (len >= 9) 2 else 1).let { distance(w, u, it) <= it } }
            }
            if (at >= 0) { hit += weight(w) * near * 2; left.removeAt(at) }
        }
        val all = a.sumOf(::weight) + b.sumOf(::weight)
        return if (all == 0.0) 0.0 else min(1.0, hit / all)
    }

    private fun likeness(a: String, b: String): Double {
        val len = max(a.length, b.length)
        if (len > 40) return 0.0
        val cap = (len * 0.4).toInt() // further apart is below any score worth offering
        val d = distance(a, b, cap)
        return if (d > cap) 0.0 else 1 - d / len.toDouble()
    }

    companion object {
        private const val POOL = 400

        /**
         * Sure enough to link without a look: a strong best match nothing else comes close to, or whose close ones are the very same
         * name and just one of them is [live] (has programmes).
         */
        fun isSure(s: List<GuideSuggestion>, live: (GuideEntry) -> Boolean): Boolean {
            val best = s.firstOrNull()?.takeIf { it.score >= 0.9 } ?: return false
            val close = s.filter { best.score - it.score < 0.1 }
            if (close.size == 1) return true
            fun key(e: GuideEntry) = e.names.firstOrNull()?.let { GuideName.of(it).joined }
            return close.all { key(it.entry) == key(best.entry) } && live(best.entry) && close.count { live(it.entry) } == 1
        }

        /** Letters to change, add or drop to turn [a] into [b]; more than [cap] = [cap] + 1. */
        internal fun distance(a: String, b: String, cap: Int): Int {
            if (kotlin.math.abs(a.length - b.length) > cap) return cap + 1
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1); cur[0] = i
                var least = i
                for (j in 1..b.length) {
                    cur[j] = min(min(cur[j - 1], prev[j]) + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                    least = min(least, cur[j])
                }
                if (least > cap) return cap + 1
                prev = cur
            }
            return prev[b.length]
        }
    }
}
