package org.imdtv.iptvtv.data.source

/**
 * A playlist title as subtitle sites and TMDB name films: without its tags ("EN - ", "|EN| ", stacked "4K-NF - " / "4K TOP - "),
 * its "(2020)" year and anything after it (" HEVC"), and a last "(Original title)".
 */
fun subtitleQuery(name: String): String {
    // Each expression runs only on a name it could match: on a TV box they are slow, and the film categories read 140,000 names.
    var t = yearIn(name)?.let { name.substring(0, it).trimEnd() } ?: name
    while (mayHaveTag(t)) { val n = t.replace(TAGS, ""); if (n == t) break; t = n }
    if (t.trimEnd().endsWith(')')) t = t.replace(LAST_BRACKET, "")
    if (t.trimEnd().lastOrNull()?.let { it in "cdkprCDKPR5" } == true) t = t.replace(QUALITY, "")
    return t.trim()
}
private fun mayHaveTag(t: String): Boolean {
    val c = t.firstOrNull { !it.isWhitespace() } ?: return false
    return c == '|' || c == '[' || (c in 'A'..'Z' || c in '0'..'9' || c == '+') && t.any { it == '-' || it == ':' || it == '|' }
}
/** Where the "(2010)" or "[2010]" (1900-2099) in [name] starts, or null. */
fun yearIn(name: String): Int? {
    for (i in 0..name.length - 6) {
        if ((name[i] == '(' || name[i] == '[') && (name[i + 5] == ')' || name[i + 5] == ']') &&
            (name.startsWith("19", i + 1) || name.startsWith("20", i + 1)) && name[i + 3] in '0'..'9' && name[i + 4] in '0'..'9') return i
    }
    return null
}
// The separator needs a space after it, so "WALL-E" keeps its dash.
private val TAGS = Regex("^\\s*(\\|[^|]{1,6}\\||\\[[^]]{1,6}]|([A-Z0-9+]{2,4}[\\s-]+)*[A-Z0-9+]{2,4}\\s*[-:|]\\s+)\\s*")
private val LAST_BRACKET = Regex("\\s*\\([^()]*\\)\\s*$")
private val QUALITY = Regex("(\\s+(HEVC|H\\.?265|x265|4K|UHD|HDR|FHD|HD|SD|\\d{3,4}p))+\\s*$", RegexOption.IGNORE_CASE)
