package org.imdtv.iptvtv.data.search

import java.text.Normalizer
import java.util.Locale

/** NFKC (small-letter tags ᴴᴰ ³⁸⁴⁰ᴾ become HD 3840P) then lower case. Accents stay: `tele` doesn't find `Télé`. */
fun foldForSearch(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

private val SPACES = Regex("\\s+")

/** Folded words of the query; empty for a blank query (which searches nothing). */
fun queryWords(q: String): List<String> = foldForSearch(q).split(SPACES).filter { it.isNotEmpty() }

/** Every word appears somewhere in [folded], in any order. */
fun matchesAll(folded: String, words: List<String>): Boolean = words.all { it in folded }

data class Hit<T>(val item: T, val folded: String, val number: Int? = null)

/** Names starting with the first word first, then by folded name, then by number (none last). */
fun <T> rank(hits: List<Hit<T>>, words: List<String>): List<T> {
    val first = words.firstOrNull().orEmpty()
    return hits.sortedWith(compareBy<Hit<T>>({ !it.folded.startsWith(first) }, { it.folded }, { it.number ?: Int.MAX_VALUE }))
        .map { it.item }
}

/**
 * For the search boxes: as people type a name, not as it is written. Accents and punctuation go, "&" is "and", so `pokemon` finds
 * `Pokémon` and `oceans eleven` finds `Ocean's Eleven`. Words are left apart by one space. (Recording rules and SportsHub keep [foldForSearch].)
 */
fun looseForSearch(s: String): String {
    val t = foldForSearch(s)
    val plain = if (t.all { it.code < 128 }) t else Normalizer.normalize(t, Normalizer.Form.NFD).filterNot { it in '\u0300'..'\u036f' }.let { Normalizer.normalize(it, Normalizer.Form.NFC) }
    val out = StringBuilder(plain.length)
    fun gap() { if (out.isNotEmpty() && out.last() != ' ') out.append(' ') }
    for (c in plain) when {
        c == '\'' || c == '\u2019' || c == '\u2018' || c == '`' || c == '\u00b4' -> Unit
        c == '&' -> { gap(); out.append("and ") }
        c == '\u00df' -> out.append("ss"); c == '\u00e6' -> out.append("ae"); c == '\u0153' -> out.append("oe")
        c == '\u00f8' -> out.append('o'); c == '\u0142' -> out.append('l'); c == '\u0111' -> out.append('d'); c == '\u0131' -> out.append('i')
        // "+" is part of a name: Canal+. The other signs of a letter (vowels in Hindi, Thai…) stay with it.
        c.isLetterOrDigit() || c == '+' || c.isSurrogate() || c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.COMBINING_SPACING_MARK -> out.append(c)
        else -> gap()
    }
    return out.trimEnd().toString()
}

/** The query's words for [matchesLoose]; one written with a sign in it is one word: `spider-man` → spiderman. */
fun looseWords(q: String): List<String> = q.split(SPACES).map { looseForSearch(it).replace(" ", "") }.filter { it.isNotEmpty() }

/** Every word is in [text] (by [looseForSearch]), or is some of its words run together: `spiderman` in `spider man 2`, `mash` in `m a s h`. */
fun matchesLoose(text: String, words: List<String>): Boolean = words.all { w -> w in text || runTogether(text, w) }

private fun runTogether(text: String, w: String): Boolean {
    var at = 0
    while (at < text.length) {
        if (runsFrom(text, at, w)) return true
        at = text.indexOf(' ', at).let { if (it < 0) return false else it + 1 }
    }
    return false
}

/** [w] from [at] on, gaps skipped. A short one must end where a word does: `ab` is not the start of `a boy`. */
private fun runsFrom(text: String, at: Int, w: String): Boolean {
    var i = at; var n = 0
    while (n < w.length) {
        if (i >= text.length) return false
        if (text[i] == ' ') { i++; continue }
        if (text[i] != w[n]) return false
        i++; n++
    }
    return w.length >= 4 || i == text.length || text[i] == ' '
}

/** As [rank], for [looseForSearch] names: those starting with the first word first, run together or not. */
fun <T> rankLoose(hits: List<Hit<T>>, words: List<String>): List<T> {
    val first = words.firstOrNull().orEmpty()
    return hits.sortedWith(compareBy<Hit<T>>({ !(it.folded.startsWith(first) || runsFrom(it.folded, 0, first)) }, { it.folded }, { it.number ?: Int.MAX_VALUE })).map { it.item }
}

/** LIKE patterns for titles that could hold [word] (by [looseWords]) with other letters or signs in it: accents, then hyphens, apostrophes and spaces. */
fun loosePatterns(word: String): List<String> = listOfNotNull(
    word.map { if (it in "aeiouycnsz") '_' else it }.joinToString("").takeIf { p -> p.any { it != '_' } }?.let { "%$it%" },
    word.takeIf { it.length >= 5 }?.toList()?.joinToString("%", "%", "%"),
)
