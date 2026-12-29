package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.db.ProgrammeEntity

/**
 * The guide's programmes already read from the database, kept in memory until the guide itself changes: another category,
 * another day or coming back to the guide shows them at once. Each guide channel holds one unbroken stretch of time,
 * which grows as more is asked for. An entry is used only while its guide's stamp is the same (a new import or a cleared
 * guide changes it), so old programmes can't outlive an update. The channels used longest ago go first when it is full.
 */
class GuideCache(private val maxRows: Int = (Runtime.getRuntime().maxMemory() / 8 / ROW_BYTES).toInt().coerceIn(5_000, 60_000)) {
    private class Entry(val stamp: Any, val from: Long, val to: Long, val rows: List<ProgrammeEntity>) { val size get() = rows.size + 1 }

    private val entries = LinkedHashMap<String, Entry>(64, .75f, true) // least recently used first
    private var size = 0

    @Synchronized fun clear() { entries.clear(); size = 0 }

    @Synchronized private fun find(keys: Collection<String>) = keys.mapNotNull { k -> entries[k]?.let { k to it } }.toMap()

    @Synchronized private fun store(new: Map<String, Entry>) {
        new.forEach { (k, e) -> size += e.size - (entries.put(k, e)?.size ?: 0) }
        val oldest = entries.entries.iterator()
        while (size > maxRows && oldest.hasNext()) { size -= oldest.next().value.size; oldest.remove() }
    }

    /**
     * At least the programmes overlapping [from, to) per guide channel of [stamps] (its key to its guide's stamp), in start order.
     * [read] fetches from the database what isn't here yet.
     */
    suspend fun window(stamps: Map<String, Any>, from: Long, to: Long,
                       read: suspend (keys: List<String>, from: Long, to: Long) -> List<ProgrammeEntity>): Map<String, List<ProgrammeEntity>> {
        val kept = find(stamps.keys).filter { (k, e) -> e.stamp == stamps[k] }
        val found = HashMap<String, List<ProgrammeEntity>>()
        val new = HashMap<String, Entry>()
        // What to read, for the channels that lack the same: the whole stretch, or only what comes after or before the kept one.
        val missing = LinkedHashMap<Pair<Long, Long>, MutableList<String>>()
        for (k in stamps.keys) {
            val e = kept[k]
            val need = when {
                e == null || from > e.to || to < e.from || from < e.from && to > e.to -> from to to
                from >= e.from && to <= e.to -> { found[k] = e.rows; continue }
                // Some hours more than asked for: moving through the guide doesn't read again at every step.
                to > e.to -> e.to to to + AHEAD
                else -> from - AHEAD to e.from
            }
            missing.getOrPut(need) { ArrayList() } += k
        }
        val whole = from to to
        val reads = if (missing.size <= MAX_READS) missing else mapOf(whole to missing.values.flatten())
        for ((range, keys) in reads) {
            val rows = read(keys, range.first, range.second).groupBy { it.epgChannelKey }
            for (k in keys) {
                val got = rows[k].orEmpty()
                val e = kept[k].takeIf { range != whole }
                val all = if (e == null) got else (e.rows + got).distinctBy { it.id }.sortedBy { it.start } // one across the seam is in both
                found[k] = all
                new[k] = Entry(stamps.getValue(k), minOf(range.first, e?.from ?: range.first), maxOf(range.second, e?.to ?: range.second), all)
            }
        }
        if (new.isNotEmpty()) store(new)
        return found
    }

    private companion object {
        const val ROW_BYTES = 800L // a programme with its description, about
        const val AHEAD = 3 * 3_600_000L
        const val MAX_READS = 4
    }
}
