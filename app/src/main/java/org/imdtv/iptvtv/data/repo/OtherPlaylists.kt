package org.imdtv.iptvtv.data.repo

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.imdtv.iptvtv.data.catalogue.cleaned
import org.imdtv.iptvtv.data.catalogue.parseStripList
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.model.Kind

/** The id of a playlist's Favourites among its [OtherPlaylist] categories: no real category has one below 0. */
fun favouritesId(providerId: Long) = -providerId

/** The live rail's key of a category an [OtherPlaylist] lists. */
fun railKeyOf(categoryId: Long) = if (categoryId < 0) RailEntry.Favourites.key else "c$categoryId"

/** A playlist other than the active one with its visible, non-empty categories of one kind: a section of the rails. */
data class OtherPlaylist(val provider: ProviderEntity, val categories: List<Pair<CategoryEntity, Int>>)

/**
 * The other playlists for the category rails, in name order. A playlist switched off ("Use this playlist") or with [kind] switched off (0.5.1 per-playlist
 * switches) or with nothing to show is left out; hidden categories stay hidden. [favourites]: the title of each one's own Favourites,
 * listed first (live, Favourites per Playlist on); null = not listed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun otherPlaylists(db: AppDatabase, activeId: Flow<Long?>, kind: Flow<Kind>, order: Flow<String> = kotlinx.coroutines.flow.flowOf(""),
                   favourites: Flow<String?> = flowOf(null)): Flow<List<OtherPlaylist>> =
    combine(
        activeId, kind,
        // Only what the sections show: the provider row also changes on every sync (lastSync).
        db.providerDao().observeAll().distinctUntilChanged { a, b -> a.map(::sectionKey) == b.map(::sectionKey) }, order,
    ) { active, k, providers, o -> k to providers.inPlaylistOrder(o).filter { it.id != active && it.enabled && it.loads(k) } }
        .flatMapLatest { (k, list) ->
            if (list.isEmpty()) flowOf(emptyList())
            else combine(list.map { p -> section(db, p, k, favourites) }) { s -> s.filter { it.categories.isNotEmpty() } }
        }

private fun sectionKey(p: ProviderEntity) = listOf(p.id, p.name, p.contentOff, p.categoryStrip, p.enabled)

@OptIn(ExperimentalCoroutinesApi::class)
private fun section(db: AppDatabase, p: ProviderEntity, k: Kind, favourites: Flow<String?>): Flow<OtherPlaylist> {
    val counts = when (k) {
        Kind.LIVE -> db.channelDao().observeCounts(p.id)
        Kind.MOVIE -> db.movieDao().observeCounts(p.id)
        Kind.SERIES -> db.seriesDao().observeCounts(p.id)
    }
    val strip = parseStripList(p.categoryStrip)
    val favs = favourites.flatMapLatest { title ->
        if (title == null) flowOf(emptyList())
        else db.channelDao().observeFavourites(p.id, own = true).map { l -> listOf(CategoryEntity(favouritesId(p.id), p.id, k, "", title) to l.size) }
    }
    return combine(db.categoryDao().observeVisible(p.id, k), counts.map { n -> n.associate { it.categoryId to it.n } }, favs) { cats, n, fav ->
        OtherPlaylist(p, fav.filter { it.second > 0 } + cats.map { it.cleaned(strip) to (n[it.id] ?: 0) }.filter { it.second > 0 })
    }
}

/** #176: [order] (Settings › Playlists › hold OK: ids, comma-separated) first; the rest keep their order (by name). */
fun List<ProviderEntity>.inPlaylistOrder(order: String): List<ProviderEntity> {
    if (order.isEmpty()) return this
    val ids = order.split(',').mapNotNull { it.toLongOrNull() }
    return sortedBy { p -> ids.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } }
}
