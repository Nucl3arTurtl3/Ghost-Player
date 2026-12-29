package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.model.Kind

/**
 * A provider with a bad moment answers with an empty or cut-short list. Taking it as the truth removed the missing titles
 * with their favourites, lists and progress for good. So a list under half of what is here removes nothing, until it has stayed
 * short for [PATIENCE_MS] or the user accepts it. (The idea is Nyx Player's.)
 */
class ListGuard(private val accept: Boolean, private val now: () -> Long,
                /** When the list was first this short; null = it wasn't. */
                private val since: suspend (Kind) -> Long?, private val setSince: suspend (Kind, Long?) -> Unit) {
    /** True when what is missing from the new list must stay. */
    suspend fun keeps(kind: Kind, had: Int, got: Int): Boolean {
        val first = since(kind)
        if (had < FEW || got * 2 >= had) { if (first != null) setSince(kind, null); return false }
        if (accept || first != null && now() - first >= PATIENCE_MS) { setSince(kind, null); return false }
        if (first == null) setSince(kind, now())
        return true
    }

    companion object {
        const val PATIENCE_MS = 3 * 24 * 3_600_000L
        /** Smaller lists change a lot on their own. */
        const val FEW = 40
    }
}

/** A title or channel as far as finding it again goes. */
data class ListItem(val remoteId: String, val name: String, val year: Int?, val category: String?)

/**
 * Providers renumber: the same title comes back with another number. Gives the new number per row id of [old] for the titles
 * that surely are the same: one of that name on each side (in its category, else anywhere) and no other year. When in doubt a
 * title isn't matched. Titles that kept their number are left alone, also renamed ones, unless so many numbers now carry
 * another name that the whole list was numbered anew.
 */
fun renumbered(old: Map<Long, ListItem>, new: List<ListItem>): Map<Long, String> {
    fun name(s: String) = s.trim().lowercase()
    val at = new.associateBy { it.remoteId }
    val had = old.values.mapTo(HashSet()) { it.remoteId }
    val same = old.values.count { it.remoteId in at }
    val renamed = old.values.count { o -> at[o.remoteId]?.let { name(it.name) != name(o.name) } == true }
    val anew = renamed >= 20 && renamed * 10 > same * 3
    fun moved(o: ListItem): Boolean { val n = at[o.remoteId] ?: return true; return anew && name(n.name) != name(o.name) }
    val lost = old.filterValues(::moved).toMutableMap()
    if (lost.isEmpty()) return emptyMap()
    val byNumber = if (anew) old.values.associateBy { it.remoteId } else emptyMap()
    val found = new.filterTo(LinkedHashSet()) { n -> n.remoteId !in had || byNumber[n.remoteId]?.let { name(it.name) != name(n.name) } == true }
    val out = HashMap<Long, String>()
    fun match(key: (ListItem) -> Any?) {
        val a = lost.entries.groupBy { key(it.value) }; val b = found.groupBy(key)
        for ((k, l) in a) {
            val o = l.singleOrNull() ?: continue
            val n = (if (k == null) null else b[k]?.singleOrNull()) ?: continue
            if (o.value.year != null && n.year != null && o.value.year != n.year) continue
            out[o.key] = n.remoteId; found -= n
        }
        lost -= out.keys
    }
    match { i -> name(i.name).takeIf { it.isNotEmpty() }?.let { Triple(it, i.year, i.category) } }
    match { i -> name(i.name).takeIf { it.isNotEmpty() }?.let { it to i.category } }
    match { i -> name(i.name).takeIf { it.isNotEmpty() } }
    return out
}
