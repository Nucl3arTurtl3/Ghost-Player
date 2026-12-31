package org.imdtv.iptvtv.ui.vod

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import org.imdtv.iptvtv.data.addons.TmdbTitleEntity
import org.imdtv.iptvtv.data.addons.tmdbKey
import org.imdtv.iptvtv.data.catalogue.detectCountry
import org.imdtv.iptvtv.data.catalogue.languageOf
import org.imdtv.iptvtv.data.catalogue.tvLanguage
import org.imdtv.iptvtv.data.db.TitleRow

/** The cached title for a library [key]; a key with no year ("MOVIE|alien|") takes the most popular of that name. */
private fun resolver(cache: Map<String, TmdbTitleEntity>): (String) -> TmdbTitleEntity? {
    val byName = HashMap<String, TmdbTitleEntity>()
    for (e in cache.values) { val n = e.key.substringBeforeLast('|'); if ((byName[n]?.popularity ?: -1.0) < e.popularity) byName[n] = e }
    return { k -> cache[k] ?: if (k.endsWith('|')) byName[k.dropLast(1)] else null }
}

/** Automatic library: genre id → item ids, most popular first, each title once (the first playlist's), at most [limit]. */
fun genreIndex(titles: Iterable<TitleRow>, cache: Map<String, TmdbTitleEntity>, series: Boolean, limit: Int = VodViewModel.GRID_LIMIT): Map<Int, List<Long>> {
    val find = resolver(cache)
    val seen = HashSet<String>()
    val out = HashMap<Int, MutableList<Pair<Double, Long>>>()
    for (r in titles) {
        val e = tmdbKey(series, r.name, r.year)?.let(find) ?: continue
        if (e.genres.isEmpty() || !seen.add(e.key)) continue
        for (g in e.genres.split(',')) g.toIntOrNull()?.let { out.getOrPut(it) { ArrayList() } += e.popularity to r.id }
    }
    return out.mapValues { (_, l) -> l.sortedByDescending { it.first }.take(limit).map { it.second } }
}

/** Trending: the library's ids for [trending] keys, in that order, each once; a library title with no year matches by name. */
fun trendingIds(titles: Iterable<TitleRow>, trending: List<String>, series: Boolean): List<Long> =
    titleIndex(titles, series).let { byKey -> trending.mapNotNull(byKey::idOf).distinct() }

/** The library's titles by [tmdbKey]: of several copies the one tagged as in [language] ("EN - "), else with no tag, else the first. */
internal fun titleIndex(titles: Iterable<TitleRow>, series: Boolean, language: String = tvLanguage()): Map<String, Long> {
    fun rank(r: TitleRow) = when (languageOf(detectCountry(r.name))) { language -> 0; "Other" -> 1; else -> 2 }
    val best = HashMap<String, Pair<Int, Long>>()
    for (r in titles) {
        val k = tmdbKey(series, r.name, r.year) ?: continue
        val had = best[k]
        if (had?.first == 0) continue
        val rank = rank(r)
        if (had == null || rank < had.first) best[k] = rank to r.id
    }
    return best.mapValues { it.value.second }
}
internal fun Map<String, Long>.idOf(key: String): Long? = this[key] ?: this[key.substringBeforeLast('|') + "|"]

/** The automatic categories of a big library are minutes of work on a TV box: below normal priority
 *  (4 is Android's background level), so a playing stream and the screen get the CPU first. Two threads: the categories and the TMDB run. */
internal val LibraryWork = java.util.concurrent.Executors.newFixedThreadPool(2) { Thread(it, "library-work").apply { priority = 4; isDaemon = true } }.asCoroutineDispatcher()

/** The value now, then the newest after 1 minute, 2, 4… up to half an hour: filling a big library takes hours, and each value works every title out again. */
internal fun <T> StateFlow<T>.lessAndLess(): Flow<T> = flow {
    var wait = 60_000L
    collect { emit(it); delay(wait); wait = minOf(wait * 2, 30 * 60_000L) }
}
