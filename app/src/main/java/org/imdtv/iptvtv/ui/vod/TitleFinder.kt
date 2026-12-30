package org.imdtv.iptvtv.ui.vod

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.AppContainer
import org.imdtv.iptvtv.data.addons.TmdbRef
import org.imdtv.iptvtv.data.model.Kind

/** The playlists' own films and series for titles TMDB names (an actor's, or ones like another). */
class TitleFinder(private val c: AppContainer) {
    private class Index(val of: List<Any>, val ids: Map<String, Long>)
    // Kept while memory allows: naming every title of a big library takes seconds on a slow box.
    private val kept = java.util.concurrent.ConcurrentHashMap<Kind, java.lang.ref.SoftReference<Index>>()

    private suspend fun index(kind: Kind): Map<String, Long> {
        val playlists = c.providerRepository.activeProviderId.first()?.let { c.providerRepository.inUse(it, kind) } ?: return emptyMap()
        val of = listOf(playlists, c.search.version.value)
        kept[kind]?.get()?.takeIf { it.of == of }?.let { return it.ids }
        val series = kind == Kind.SERIES
        return titleIndex(if (series) c.db.seriesDao().titles(playlists) else c.db.movieDao().titles(playlists), series).also { kept[kind] = java.lang.ref.SoftReference(Index(of, it)) }
    }

    /** Those of [refs] the playlists have, in that order. */
    suspend fun find(refs: List<TmdbRef>): List<VodItem> = byKey(refs).let { m -> refs.mapNotNull { m[it.key] }.distinctBy { it.detailKey } }

    /** Each title once, by the first of its names the playlists have. */
    suspend fun findAny(titles: List<List<TmdbRef>>): List<VodItem> = byKey(titles.flatten()).let { m -> titles.mapNotNull { t -> t.firstNotNullOfOrNull { m[it.key] } }.distinctBy { it.detailKey } }

    private suspend fun byKey(refs: List<TmdbRef>): Map<String, VodItem> = withContext(Dispatchers.Default) {
        refs.groupBy { if (it.series) Kind.SERIES else Kind.MOVIE }.flatMap { (k, l) ->
            val index = index(k)
            val ids = l.mapNotNull { r -> index.idOf(r.key)?.let { r.key to it } }
            val items = ids.map { it.second }.distinct().chunked(500).flatMap { if (k == Kind.MOVIE) c.db.movieDao().byIds(it).map { m -> m.item() } else c.db.seriesDao().byIds(it).map { s -> s.item() } }.associateBy { it.id }
            ids.mapNotNull { (key, id) -> items[id]?.let { key to it } }
        }.toMap()
    }
}
