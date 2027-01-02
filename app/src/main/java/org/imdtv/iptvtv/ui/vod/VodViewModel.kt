package org.imdtv.iptvtv.ui.vod

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.imdtv.iptvtv.data.settings.tmdbInUse
import org.imdtv.iptvtv.data.repo.inPlaylistOrder
import org.imdtv.iptvtv.data.db.login
import org.imdtv.iptvtv.R

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import org.imdtv.iptvtv.data.addons.SkipKind
import org.imdtv.iptvtv.data.addons.SkipPart
import org.imdtv.iptvtv.data.addons.TitleExtras
import org.imdtv.iptvtv.data.downloads.DownloadEntity
import org.imdtv.iptvtv.data.parental.parentalLocked
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.MutableStateFlow
import org.imdtv.iptvtv.data.catalogue.cleaned
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.plus
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.FavouriteEntity
import org.imdtv.iptvtv.data.db.MovieEntity
import org.imdtv.iptvtv.data.db.ProgressEntity
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.imdtv.iptvtv.data.db.SeriesEntity
import org.imdtv.iptvtv.data.model.Episode
import org.imdtv.iptvtv.data.source.FileInfo
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.source.PlaylistSource
import org.imdtv.iptvtv.ui.live.RailCategory

/** A movie or a series, as shown on posters and in the hero. */
data class VodItem(
    val id: Long, val kind: Kind, val remoteId: String, val name: String, val poster: String?,
    val year: Int?, val rating: Double?, val categoryId: Long?, val streamUrl: String?,
    /** Its playlist: Continue watching and Favourites show every playlist's. */
    val providerId: Long,
)

private val TITLE_TAG = Regex("^[\\[(|]?[A-Z0-9+]{2,5}[\\])|]?\\s*[-|:]\\s+")
private val TITLE_YEAR = Regex("[(\\[]((?:19|20)\\d{2})[)\\]]")

/** The first of each title: the same film from two playlists or categories ("EN - GoodFellas (1990)", "GoodFellas") shows once. Two years known and different = two films. */
internal fun oncePerTitle(items: List<VodItem>): List<VodItem> {
    val seen = HashMap<String, MutableList<Int?>>()
    return items.filter { i ->
        val title = org.imdtv.iptvtv.data.search.foldForSearch(i.name.replace(TITLE_TAG, "").replace(TITLE_YEAR, " ")).trim()
        val year = TITLE_YEAR.find(i.name)?.groupValues?.get(1)?.toInt() ?: i.year
        val years = seen.getOrPut(title) { ArrayList() }
        (title.isEmpty() || years.none { it == null || year == null || it == year }).also { if (it) years += year }
    }
}

/** Movies and series have their own tables, so ids repeat across the two kinds: key per-item caches by both. */
val VodItem.detailKey get() = kind to id

/** One of the user's own lists and what's in it. */
data class TitleList(val id: Long, val name: String, val items: List<VodItem>)
/** The rows that are the user's own: what they were watching, new episodes, Watchlist, named lists, downloads. */
private data class Own(val cont: List<VodItem>, val new: List<VodItem>, val later: List<VodItem>, val lists: List<TitleList>, val saved: List<VodItem>)
data class ActorPage(val person: org.imdtv.iptvtv.data.addons.Person, val films: List<VodItem>, val series: List<VodItem>)

/** Fetched on demand from the provider (Xtream get_vod_info / get_series_info). */
data class VodDetail(
    val backdrop: String?, val plot: String?, val genre: String?, val director: String?, val cast: String?,
    val durationSecs: Int?, val episodes: List<Episode> = emptyList(), val height: Int? = null, val tmdbId: Long? = null,
    /** The trailer's YouTube number, from the provider. */ val trailer: String? = null,
    /** What its file is made of, from the provider. */ val file: FileInfo? = null,
    /** Put together from the downloads, with the provider out of reach: asked for again next time. */ val offline: Boolean = false,
)

fun MovieEntity.item() = VodItem(id, Kind.MOVIE, remoteId, VodTitles.shown(name), poster, year, rating, categoryId, streamUrl, providerId)
fun SeriesEntity.item() = VodItem(id, Kind.SERIES, remoteId, VodTitles.shown(name), poster, year, rating, categoryId, null, providerId)

/** Settings › Movies & Series › Remove Title Prefixes; set by SettingsRepository.settings as it emits. */
object VodTitles {
    @Volatile var tidy = false
    // "TOP - ", "NF | ", "[EN] ", "|UK| ", and two-letter "UK: " only: a longer word before a colon is often the title ("TRON: Legacy", "CSI: Miami").
    private val TAG = Regex("^(?:[\\[(|]?[A-Z0-9+]{2,5}[\\])|]?\\s*[-|]\\s+|[A-Z]{2}:\\s*|[\\[(|][A-Z0-9+]{2,5}[\\])|]\\s*)")
    fun shown(name: String) = if (tidy) strip(name) else name
    /** At most two tags ("TOP - NF - Film"); the name as it was if nothing would be left. */
    fun strip(name: String) = name.replaceFirst(TAG, "").replaceFirst(TAG, "").ifBlank { name }
}

/** In-category matches: null for a blank query (normal view), else [search] of the scope (kind, category or null = all) after a 300 ms pause. */
@OptIn(kotlinx.coroutines.FlowPreview::class, ExperimentalCoroutinesApi::class)
fun vodMatches(query: kotlinx.coroutines.flow.Flow<String>, scope: kotlinx.coroutines.flow.Flow<Pair<Kind, Long?>>,
               version: kotlinx.coroutines.flow.Flow<Long> = flowOf(0L),
               search: suspend (Kind, Long?, String) -> List<VodItem>): kotlinx.coroutines.flow.Flow<List<VodItem>?> =
    combine(query, scope) { q, s -> q to s }
        .debounce { (q, _) -> if (org.imdtv.iptvtv.data.search.looseWords(q).isEmpty()) 0L else 300L }
        .distinctUntilChanged()
        .combine(version) { qs, _ -> qs } // a catalogue write re-runs the same query
        .mapLatest { (q, s) -> if (org.imdtv.iptvtv.data.search.looseWords(q).isEmpty()) null else search(s.first, s.second, q) }

/** A new kind or category starts with an empty search bar. */
suspend fun clearQueryOnScopeChange(scope: kotlinx.coroutines.flow.Flow<Pair<Kind, Long?>>, query: MutableStateFlow<String>) =
    scope.distinctUntilChanged().drop(1).collect { query.value = "" }

/** How far the latest play of [item] got (0–1), for a poster bar; null if never played or watched. [rows] newest first. */
fun progressFraction(item: VodItem, rows: List<ProgressEntity>): Float? =
    rows.firstOrNull { it.kind == item.kind && it.itemId == item.id }?.takeIf { !it.completed && it.durationMs > 0 }
        ?.let { (it.positionMs.toFloat() / it.durationMs).coerceIn(0f, 1f) }

/** The playlist Movies or Series shows: [active] if it has the kind ([filled]: the playlists that do), else the first that does; while none has any, the first that loads it. */
internal fun vodPlaylist(active: ProviderEntity?, ordered: List<ProviderEntity>, k: Kind, filled: List<Long>): ProviderEntity? {
    val loading = (listOfNotNull(active) + ordered.filter { it.enabled }).filter { it.loads(k) }
    return loading.firstOrNull { it.id in filled } ?: loading.firstOrNull() ?: active
}

@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
class VodViewModel(private val app: Application) : AndroidViewModel(app) {
    private val c = (app as IptvApp).container
    val player get() = c.playerManager

    val kind = MutableStateFlow(Kind.MOVIE)
    /** The playlist in use; one with this tab's kind switched off, or none of it, gives way to the first that has it (#251: Live and films from two playlists). */
    private val provider: StateFlow<ProviderEntity?> = combine(c.providerRepository.activeProviderId,
        kind.flatMapLatest { k -> (if (k == Kind.MOVIE) c.db.providerDao().observeWithMovies() else c.db.providerDao().observeWithSeries()).distinctUntilChanged().map { k to it } }, c.db.providerDao().observeAll(), c.settings.settings.map { it.playlistOrder }.distinctUntilChanged()) { id, (k, filled), all, order -> vodPlaylist(all.find { it.id == id }, all.inPlaylistOrder(order), k, filled)
    }.distinctUntilChanged() // an edit applies at once
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // One source per provider row: Xtream checks credentials once per instance; an edited row gets a new one.
    private var source: Pair<ProviderEntity, PlaylistSource>? = null
    private fun source(p: ProviderEntity) = source?.takeIf { it.first == p }?.second
        ?: c.sourceFor(p).also { source = p to it }

    /** The playlist in use: the rail's section header for its categories. */
    val activeProvider: StateFlow<ProviderEntity?> get() = provider
    // Rows key on the id only: the provider row also changes on every sync and name clean-up edit.
    private val providerId = provider.filterNotNull().map { it.id }.distinctUntilChanged()

    private val categoryStrip = provider.map { org.imdtv.iptvtv.data.catalogue.parseStripList(it?.categoryStrip.orEmpty()) }.distinctUntilChanged()

    /** The playlist is updating and hasn't finished this tab's kind yet (it is loaded, and kinds sync in order). */
    val updating: StateFlow<Boolean> = combine(provider, c.providerRepository.syncing, kind) { p, s, k ->
        p != null && p.loads(k) && (s[p.id]?.let { it.ordinal <= k.ordinal } ?: false)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Every progress row of the playlists in use (movies and episodes; small), newest first. Item ids are unique across playlists. */
    val progress: StateFlow<List<ProgressEntity>> = providerId.flatMapLatest { c.db.progressDao().observeShown(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Movies left part-way, and series with an episode in progress or one watched in the last 30 days (the next is due). */
    val continueWatching: StateFlow<List<VodItem>> = combine(progress, kind) { rows, k -> rows to k }
        .mapLatest { (rows, k) -> continueItems(k, rows) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Celestial Q's Home: one kind's Continue watching, whichever tab was last open. */
    fun continueWatchingOf(k: Kind): kotlinx.coroutines.flow.Flow<List<VodItem>> = progress.mapLatest { continueItems(k, it) }

    private suspend fun continueItems(k: Kind, rows: List<ProgressEntity>): List<VodItem> {
        val recent = System.currentTimeMillis() - 30L * 24 * 3600_000
        return items(k, rows.filter { it.kind == k }.distinctBy { it.itemId } // newest row per movie/series
            .filter { !it.completed || (k == Kind.SERIES && it.updatedAt > recent) }.map { it.itemId }).let(::oncePerTitle)
    }

    private val saved = providerId.flatMapLatest { c.db.watchlistDao().observe(it) }
    /** Titles put by for later, last added first: one kind's, whichever tab is open. */
    fun watchlistOf(k: Kind): kotlinx.coroutines.flow.Flow<List<VodItem>> = saved.mapLatest { l -> items(k, l.filter { it.kind == k }.map { it.itemId }) }
    /** Films and series together, last added first (Home's row). */
    val watchlistAll: kotlinx.coroutines.flow.Flow<List<VodItem>> = saved.mapLatest { l ->
        val by = Kind.entries.filter { it != Kind.LIVE }.flatMap { k -> items(k, l.filter { it.kind == k }.map { it.itemId }) }.associateBy { it.detailKey }
        l.mapNotNull { by[it.kind to it.itemId] }
    }
    val watchlist: StateFlow<List<VodItem>> = kind.flatMapLatest { watchlistOf(it) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** Followed series with an episode that came since their page was last opened, latest first. */
    private val newChecks = providerId.flatMapLatest { c.db.watchlistDao().observeNew(it) }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val newEpisodes: StateFlow<List<VodItem>> = newChecks.mapLatest { l -> items(Kind.SERIES, l.map { it.seriesId }) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** The rows whose titles change while they show; null = an ordinary category. */
    fun ownList(categoryId: Long): StateFlow<List<VodItem>>? = when (categoryId) { CONTINUE_ID -> continueWatching; FAVOURITES_ID -> favourites; UNWATCHED_ID -> unwatchedFavourites; TRAKT_ID -> traktShown; WATCHLIST_ID -> watchlist; NEW_EPISODES_ID -> newEpisodes; DOWNLOADS_ID -> downloaded
        else -> if (categoryId <= LIST_BASE) listShown.getOrPut(LIST_BASE - categoryId) { combine(lists, kind) { l, k -> l.find { it.id == LIST_BASE - categoryId }?.items.orEmpty().filter { it.kind == k } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, lists.value.find { it.id == LIST_BASE - categoryId }?.items.orEmpty().filter { it.kind == kind.value }) } else null }
    private val listShown = HashMap<Long, StateFlow<List<VodItem>>>()

    /** The user's own named lists, oldest first, each with its films and series, last added first. */
    val lists: StateFlow<List<TitleList>> = combine(c.db.titleListDao().observe(), providerId.flatMapLatest { c.db.titleListDao().observeItems(it) }) { l, i -> l to i }.mapLatest { (l, rows) ->
        val by = Kind.entries.filter { it != Kind.LIVE }.flatMap { k -> items(k, rows.filter { it.kind == k }.map { it.itemId }.distinct()) }.associateBy { it.detailKey }
        val of = rows.groupBy { it.listId }
        l.map { e -> TitleList(e.id, e.name, of[e.id].orEmpty().mapNotNull { by[it.kind to it.itemId] }) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setListed(list: Long, item: VodItem, on: Boolean) { viewModelScope.launch {
        if (on) c.db.titleListDao().add(listOf(org.imdtv.iptvtv.data.db.TitleListItemEntity(list, item.providerId, item.kind, item.id, System.currentTimeMillis())))
        else c.db.titleListDao().remove(list, item.providerId, item.kind, item.id)
    } }
    /** A new list with [item] in it; a name already used adds it to that list. */
    fun newList(name: String, item: VodItem) { viewModelScope.launch {
        val n = name.trim().take(org.imdtv.iptvtv.data.db.LIST_NAME_MAX).ifEmpty { return@launch }
        c.db.titleListDao().add(listOf(org.imdtv.iptvtv.data.db.TitleListItemEntity(c.db.titleListDao().named(n), item.providerId, item.kind, item.id, System.currentTimeMillis())))
    } }
    fun renameList(id: Long, name: String) { viewModelScope.launch {
        val n = name.trim().take(org.imdtv.iptvtv.data.db.LIST_NAME_MAX)
        if (n.isNotEmpty() && lists.value.none { it.id != id && it.name.equals(n, ignoreCase = true) }) c.db.titleListDao().rename(id, n)
    } }
    fun deleteList(id: Long) { viewModelScope.launch { c.db.titleListDao().delete(id) } }

    // --- Downloads ---
    val downloads: StateFlow<List<DownloadEntity>> = c.downloads.list.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val downloadsHolding: StateFlow<Boolean> get() = c.downloads.holding
    private val downloadedKeys = downloads.map { l -> l.map { it.kind to it.itemId }.distinct() }.distinctUntilChanged() // not at every percent
    /** The titles with something saved, films and series together. */
    val downloadedAll: StateFlow<List<VodItem>> = downloadedKeys.mapLatest { l ->
        val by = Kind.entries.filter { it != Kind.LIVE }.flatMap { k -> items(k, l.filter { it.first == k }.map { it.second }) }.associateBy { it.detailKey }
        l.mapNotNull { by[it] }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val downloaded: StateFlow<List<VodItem>> = combine(downloadedAll, kind) { l, k -> l.filter { it.kind == k } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Saves [item], or [episodes] of it. */
    fun download(item: VodItem, episodes: List<Episode> = emptyList()) { viewModelScope.launch {
        val now = System.currentTimeMillis()
        c.downloads.add(if (item.kind == Kind.MOVIE) listOf(DownloadEntity(providerId = item.providerId, kind = item.kind, itemId = item.id, episode = "", name = item.name, poster = item.poster, url = item.streamUrl.orEmpty(), addedAt = now))
        else episodes.mapIndexed { n, e -> DownloadEntity(providerId = item.providerId, kind = item.kind, itemId = item.id, episode = e.remoteId, name = item.name, season = e.season, number = e.number,
            episodeTitle = e.title, poster = item.poster, url = e.streamUrl, addedAt = now - n) }) // the first episode shows first
    } }
    fun pauseDownload(id: Long) { c.background.launch { c.downloads.pause(id) } }
    fun resumeDownload(id: Long) { c.background.launch { c.downloads.resume(id) } }
    fun deleteDownload(id: Long) { c.background.launch { c.downloads.delete(id) } }
    fun setDownloadWifiOnly(on: Boolean) = c.setDownloadWifiOnly(on)
    val downloadWifiOnly: StateFlow<Boolean> = c.settings.settings.map { it.downloadWifiOnly }.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Plays a finished download from where it was left; [started] gets the title for the player. */
    fun playDownload(d: DownloadEntity, started: (String) -> Unit) { viewModelScope.launch {
        val title = if (d.season != null) app.getString(R.string.vod_episode_title, d.name, d.season, d.number) else d.name
        val item = items(d.kind, listOf(d.itemId)).firstOrNull()
        if (item != null) {
            val row = progress.value.find { it.kind == d.kind && it.itemId == d.itemId && it.episode == d.episode }
            if (d.kind == Kind.SERIES) loadDetail(item) // the episode after it
            play(d.url, item, d.episode, org.imdtv.iptvtv.player.resumeAt(row)); started(title)
            return@launch
        }
        // Its playlist or title is gone, and with it what says whether it was locked.
        val s = c.settings.settings.first()
        if (!c.parental.allow(s.parentalOn && s.parentalPin != null, "d${d.id}", Long.MAX_VALUE, ask = true)) return@launch
        val file = d.location?.takeIf { withContext(Dispatchers.IO) { org.imdtv.iptvtv.data.downloads.SavedFiles(app).exists(it) } } ?: return@launch android.widget.Toast.makeText(app, R.string.dl_missing, android.widget.Toast.LENGTH_LONG).show()
        playing = null; learn?.cancel(); introJob?.cancel(); skipParts.value = null
        player.play(file, null, null, vod = true)
        started(title)
    } }

    // --- Trailer, cast and actors ---
    /** A child's profile is in use: no way out to YouTube. */
    val kidsInUse: StateFlow<Boolean> = c.profiles.list.map { l -> l.any { it.active && it.kids } }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val extras = MutableStateFlow<Map<Pair<Kind, Long>, TitleExtras>>(emptyMap())
    private val language get() = org.imdtv.iptvtv.ui.namesLocale.language

    fun loadExtras(item: VodItem) {
        if (extras.value.containsKey(item.detailKey)) return
        viewModelScope.launch {
            val key = c.settings.settings.first().tmdbInUse
            if (key.isBlank()) return@launch
            fetchDetail(item) // it may bring the TMDB number
            c.tmdb.extras(key, item.kind == Kind.SERIES, item.name, item.year, details.value[item.detailKey]?.tmdbId, language)?.let { extras.value += item.detailKey to it }
        }
    }

    val actorPages = HashMap<Long, ActorPage>()
    /** Discover's questions and its five. What was watched, or started, isn't offered. */
    val discover by lazy { Discover(c, viewModelScope, { progress.value.mapTo(HashSet()) { it.kind to it.itemId } }, { i -> learnedHeights.value[org.imdtv.iptvtv.ui.heightKey(i)]?.let { it <= 0 } == true }) }
    /** The title opened from an actor's page, and the download last highlighted: Back lands on them. */
    val actorFocus = HashMap<Long, Pair<Kind, Long>>()
    var downloadFocus: Long? = null

    /** Who [id] is and their films and series in the playlists in use; null = TMDB can't say. */
    suspend fun actor(id: Long): ActorPage? {
        val p = c.tmdb.person(c.settings.settings.first().tmdbInUse, id, language) ?: return null
        suspend fun here(k: Kind, keys: List<String>): List<VodItem> {
            if (keys.isEmpty()) return emptyList()
            val ids = withContext(Dispatchers.Default) { inUse(k).let { l -> trendingIds(if (k == Kind.MOVIE) c.db.movieDao().titles(l) else c.db.seriesDao().titles(l), keys, k == Kind.SERIES) } }
            return items(k, ids)
        }
        return ActorPage(p, here(Kind.MOVIE, p.films), here(Kind.SERIES, p.series))
    }

    /** Automatic library and Trending: genre id → item ids, and the trending ids, for this tab's kind (worked out off the main thread). */
    private data class Auto(val kind: Kind? = null, val genres: Map<Int, List<Long>> = emptyMap(), val trending: List<Long> = emptyList())
    /** The index only once it is for this tab's kind: just after a tab switch it can still be the other tab's. */
    private fun autoFor(k: Kind) = auto.value.takeIf { it.kind == k } ?: Auto()
    private val autoSeen = java.util.concurrent.ConcurrentHashMap<Triple<Long?, Kind, List<Boolean>>, Auto>()
    private val auto: StateFlow<Auto> = combine(providerId, kind, c.settings.settings.map { listOf(it.vodAutoLibrary, it.vodAutoLibraryAll, it.vodTrending, it.tmdbInUse.isNotBlank()) }.distinctUntilChanged(),
        c.autoLibrary.version.lessAndLess(), c.autoLibrary.trending) { p, k, s, _, tr -> Triple(p, k, s) to tr }
        .transformLatest { (pks, tr) -> val (p, k, s) = pks; val (library, all, trending, hasKey) = s
            if (!hasKey || !(library || trending)) { emit(Auto()); return@transformLatest }
            // Building the index takes seconds on a slow box: the tab's last one shows at once, the fresh one follows.
            autoSeen[pks]?.let { emit(it) }
            emit(withContext(LibraryWork) {
                val ids = c.providerRepository.inUse(p, k) // Trending always looks in every playlist in use
                val series = k == Kind.SERIES
                val t0 = android.os.SystemClock.elapsedRealtime()
                val rows = if (series) c.db.seriesDao().titles(ids) else c.db.movieDao().titles(ids)
                val t1 = android.os.SystemClock.elapsedRealtime()
                val known = if (library) c.db.tmdbTitleDao().all().associateBy { it.key } else emptyMap()
                val t2 = android.os.SystemClock.elapsedRealtime()
                val live = Iterable { rows.asSequence().onEach { ensureActive() }.iterator() } // left for the other tab: stops at once, that one waits for this thread
                val genres = if (library) genreIndex(if (all) live else live.filter { it.providerId == p }, known, series) else emptyMap()
                Auto(k, genres, if (trending) trendingIds(live, tr[k].orEmpty(), series) else emptyList()).also {
                    autoSeen[pks] = it
                    android.util.Log.i("IptvTmdb", "$k categories from ${rows.size} titles and ${known.size} of TMDB: read ${t1 - t0} + ${t2 - t1} ms, worked out ${android.os.SystemClock.elapsedRealtime() - t2} ms")
                }
            })
        }.stateIn(viewModelScope, SharingStarted.Eagerly, Auto())

    // Fills the TMDB cache in the background (does nothing without a key, or with both switches off, or while a run goes).
    init { viewModelScope.launch { val s = c.settings.settings.first(); c.autoLibrary.start(c.background + LibraryWork, s.tmdbInUse, s.vodAutoLibrary, s.vodTrending) } }

    val favourites: StateFlow<List<VodItem>> = combine(providerId, kind) { p, k -> p to k }
        .flatMapLatest { (p, k) -> c.settings.settings.map { it.favouritesPerPlaylist }.distinctUntilChanged().flatMapLatest { own -> if (own) c.db.favouriteDao().observe(p, k) else c.db.favouriteDao().observeShown(p, k) } }
        .mapLatest { favs -> items(kind.value, favs.map(FavouriteEntity::itemId)) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val details = MutableStateFlow<Map<Pair<Kind, Long>, VodDetail>>(emptyMap())
    private val askedEpisodes = HashSet<Long>()
    /** #273: Favourites still to watch; a finished series comes back when it has an episode not watched. */
    val unwatchedFavourites: StateFlow<List<VodItem>> = combine(c.settings.settings.map { it.vodUnwatchedFavs }.distinctUntilChanged(), favourites, progress, details) { on, favs, rows, d ->
        if (!on) return@combine emptyList()
        val seen = rows.filter { it.completed }.groupBy({ it.kind to it.itemId }, { it.episode })
        val (todo, done) = favs.partition { f -> unwatched(f.kind, seen[f.detailKey].orEmpty().toSet(), d[f.detailKey]?.episodes?.map { it.remoteId }) }
        // A series that looks finished: ask once whether it has new episodes. shortcut: the first 20, so a long list doesn't flood the provider.
        done.filter { it.kind == Kind.SERIES && it.detailKey !in d }.take(20).filter { askedEpisodes.add(it.id) }.forEach(::loadDetail)
        todo
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Trakt › the watchlist's titles the playlists have, both kinds; looked for again when the catalogue changes. */
    private val traktWatchlist: StateFlow<List<VodItem>> = combine(providerId, c.trakt.watchlist, c.search.version.debounce(2_000).onStart { emit(0) }) { _, l, _ -> l } // an update writes many times
        .mapLatest { if (it.isEmpty()) emptyList() else c.titleFinder.find(it) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val traktShown: StateFlow<List<VodItem>> = combine(traktWatchlist, kind) { l, k -> l.filter { it.kind == k } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val categories: StateFlow<List<RailCategory>> = combine(providerId, kind) { p, k -> p to k }
        .flatMapLatest { (p, k) ->
            val counts = if (k == Kind.MOVIE) c.db.movieDao().observeCounts(p) else c.db.seriesDao().observeCounts(p)
            combine(c.db.categoryDao().observeVisible(p, k), counts, categoryStrip, combine(continueWatching, newEpisodes, watchlist, lists, downloaded) { a, b, w, l, d -> Own(a, b, w, l, d) }, c.settings.settings.map { it.vodRecentlyAdded }.distinctUntilChanged()) { cats, n, strip, (cont, new, later, named, saved), recent ->
                val byId = n.associate { it.categoryId to it.n }
                val shown = cats.map { RailCategory(it.cleaned(strip), byId[it.id] ?: 0) }.filter { it.count > 0 }
                // Continue watching is a category too, so every theme's rows, rails and lists show it first.
                listOfNotNull(cont.takeIf { it.isNotEmpty() }?.let { RailCategory(CategoryEntity(CONTINUE_ID, p, k, "", app.getString(R.string.vod_continue_watching)), it.size) },
                    new.takeIf { it.isNotEmpty() && k == Kind.SERIES }?.let { RailCategory(CategoryEntity(NEW_EPISODES_ID, p, k, "", app.getString(R.string.newep_row)), it.size) },
                    later.takeIf { it.isNotEmpty() }?.let { RailCategory(CategoryEntity(WATCHLIST_ID, p, k, "", app.getString(R.string.watchlist_title)), it.size) },
                    ) + named.mapNotNull { l -> l.items.count { it.kind == k }.takeIf { it > 0 }?.let { RailCategory(CategoryEntity(LIST_BASE - l.id, p, k, "", l.name), it) } } + listOfNotNull(
                    saved.takeIf { it.isNotEmpty() }?.let { RailCategory(CategoryEntity(DOWNLOADS_ID, p, k, "", app.getString(R.string.dl_title)), it.size) },
                    // #201: the newest titles of every shown category.
                    shown.takeIf { recent && it.isNotEmpty() }?.let { l -> RailCategory(CategoryEntity(RECENT_ID, p, k, "", app.getString(R.string.vod_recently_added)), minOf(l.sumOf { it.count }, GRID_LIMIT)) }) + shown
            }.let { base -> combine(base, auto, c.autoLibrary.genreNames, unwatchedFavourites, traktWatchlist) { l, a0, names, unseen, wanted -> val a = a0.takeIf { it.kind == k } ?: Auto()
                // Trending, then the genres A–Z, after Continue watching and Recently added.
                val extra = listOfNotNull(unseen.filter { it.kind == k }.takeIf { it.isNotEmpty() }?.let { RailCategory(CategoryEntity(UNWATCHED_ID, p, k, "", app.getString(R.string.vod_unwatched_favs)), it.size) },
                    wanted.count { it.kind == k }.takeIf { it > 0 }?.let { RailCategory(CategoryEntity(TRAKT_ID, p, k, "", app.getString(R.string.vod_trakt_watchlist)), it) },
                    a.trending.takeIf { it.isNotEmpty() }?.let { RailCategory(CategoryEntity(TRENDING_ID, p, k, "", app.getString(R.string.vod_trending)), it.size) }) +
                    a.genres.mapNotNull { (g, ids) -> names[k]?.get(g)?.let { n -> RailCategory(CategoryEntity(GENRE_BASE - g, p, k, "", n), ids.size) } }.sortedBy { it.category.name }
                val at = l.indexOfFirst { it.category.id >= 0 }.let { if (it < 0) l.size else it }
                l.take(at) + extra + l.drop(at)
            } }.let { base -> combine(base, favourites, c.settings.settings.map { it.continueFirst }.distinctUntilChanged()) { l, all, contFirst ->
                // Favourites tops the list, as in Live, also with All as One List on (Reddit, 29 Dec); #247: Continue watching above it.
                val favs = all.filter { it.kind == k }.takeIf { it.isNotEmpty() }?.let { RailCategory(CategoryEntity(FAVOURITES_ID, p, k, "", app.getString(R.string.vod_favourites_row)), it.size) }
                val at = if (contFirst && l.firstOrNull()?.category?.id == CONTINUE_ID) 1 else 0
                l.take(at) + listOfNotNull(favs) + l.drop(at)
            } }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val settings: StateFlow<org.imdtv.iptvtv.data.settings.AppSettings> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, org.imdtv.iptvtv.data.settings.AppSettings())

    /** What the title pages' buttons say: a page opened from Home or a notification needn't be of the kind of the tab last open. */
    val savedKeys: StateFlow<Set<Pair<Kind, Long>>> = saved.map { l -> l.mapTo(HashSet()) { it.kind to it.itemId } as Set<Pair<Kind, Long>> }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    val favouriteKeys: StateFlow<Set<Pair<Kind, Long>>> = providerId.flatMapLatest { p -> combine(c.db.favouriteDao().observeShown(p, Kind.MOVIE), c.db.favouriteDao().observeShown(p, Kind.SERIES)) { m, s ->
        (m + s).mapTo(HashSet()) { it.kind to it.itemId } as Set<Pair<Kind, Long>> } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** Category shown as a full poster grid (picked from the rail); null = home rows. */
    val gridCategory = MutableStateFlow<CategoryEntity?>(null)

    /** The rail's sections for the other playlists (this tab's kind on), and which are opened (this session only). */
    val otherPlaylists: StateFlow<List<org.imdtv.iptvtv.data.repo.OtherPlaylist>> =
        org.imdtv.iptvtv.data.repo.otherPlaylists(c.db, provider.map { it?.id }.distinctUntilChanged(), kind, c.settings.settings.map { it.playlistOrder }.distinctUntilChanged())
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList()) // only while a rail shows: counts re-run on every sync write
    val expandedPlaylists = MutableStateFlow<Set<Long>>(emptySet())
    private var pendingGrid: CategoryEntity? = null

    /** Opens [cat]'s grid once its playlist (being switched to) has loaded its categories. */
    fun openAfterSwitch(cat: CategoryEntity) { pendingGrid = cat; gridCategory.value = null; focused.value = null }

    private val noLive = c.db.providerDao().observeNoLive().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private var serverGrid: Long? = null // the media-server grid openOther opened, kept when the rail's categories change
    /**
     * OK on another playlist's category. A media server's grid (or that of a playlist without live channels, #251) opens right here: switching to it made it the active
     * playlist, which emptied Live TV and moved the open-source guide sync onto it (Reddit / Thomson report, 0.7.0).
     * True = the caller switches to that playlist (IPTV playlists, as before).
     */
    fun openOther(cat: CategoryEntity): Boolean {
        if (otherPlaylists.value.find { it.provider.id == cat.providerId }?.provider?.let { it.type.mediaServer || it.id in noLive.value } != true) {
            openAfterSwitch(cat); return true
        }
        serverGrid = cat.id; gridCategory.value = cat; focused.value = null
        return false
    }
    /** #134: All shows one grid (Settings › Movies & Series › All as one list). */
    val allOneList: StateFlow<Boolean> = c.settings.settings.map { it.vodAllOneList }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** [grid] with the category it is of: just after another one is picked it is still the last one's. */
    val gridOf: StateFlow<Pair<Long?, List<VodItem>>> = combine(gridCategory, allOneList, categories) { cat, one, cats -> Triple(cat, one, cats) }
        .flatMapLatest { (cat, one, cats) -> (cat?.id?.let(::ownList) ?: kotlinx.coroutines.flow.flow {
            // The first screens at once, then all of it: a media server's library is one category, and stopped at 600 (Discord, 24 Dec).
            for (limit in listOf(GRID_LIMIT, GRID_MAX)) {
                val l = cat?.let { inCategory(it.id, limit) } ?: if (one) inCategories(cats.map { it.category.id }.filter { it >= 0 }, limit) else emptyList()
                emit(l)
                if (l.size < limit && !onePoster()) break // one poster a film: fewer than asked for needn't be all
            }
        }).map { cat?.id to it } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null to emptyList())
    val grid: StateFlow<List<VodItem>> = gridOf.map { it.second }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The in-category search bar's text; [matches] null = no query, show the normal rows/grid. */
    val query = MutableStateFlow("")
    private val searchScope = combine(kind, gridCategory) { k, g -> k to g?.id }
    val matches: StateFlow<List<VodItem>?> = vodMatches(query, searchScope, c.search.version) { k, cat, q ->
        val p = provider.value ?: return@vodMatches emptyList()
        // All searches every playlist in use (this one's matches first); a category, only its own playlist.
        oncePerFilmFound(if (cat == null) inUse(k).flatMap { c.search.inCategory(it, k, null, q) }
        else c.search.inCategory(gridCategory.value?.takeIf { it.id == cat }?.providerId ?: p.id, k, cat.takeIf { it >= 0 }, q))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private suspend fun inUse(k: Kind): List<Long> = provider.value?.id?.let { c.providerRepository.inUse(it, k) } ?: emptyList()

    /** Media servers' own part-watched titles into Continue watching (each at most every 5 min). */
    fun refreshResume() { c.background.launch { c.trakt.sync() }; viewModelScope.launch { inUse(kind.value).forEach { c.providerRepository.importResume(it) } } }

    fun warmSearch() { viewModelScope.launch { inUse(kind.value).forEach { c.search.warm(it, emptyList(), listOf(kind.value)) } } }

    val focused = MutableStateFlow<VodItem?>(null)
    /** #55: the title opened from the rows/grid, so Back lands on it (the screen is rebuilt after the detail page). */
    data class Reopen(val kind: Kind, val gridId: Long?, val row: Any?, val index: Int, val listIndex: Int, val listOffset: Int)
    var reopen: Reopen? = null
    /** Add-ons › TMDB: scores by [detailKey], looked up when a detail page opens. */
    val tmdb = MutableStateFlow<Map<Pair<Kind, Long>, Double>>(emptyMap())

    /** Add-ons › TMDB: a series' episodes by (series, season), then number. */
    val tmdbEpisodes = MutableStateFlow<Map<Pair<Long, Int>, Map<Int, org.imdtv.iptvtv.data.addons.TmdbEpisode>>>(emptyMap())

    fun loadTmdbSeason(item: VodItem, season: Int) {
        if (tmdbEpisodes.value[item.id to season].orEmpty().isNotEmpty()) return
        viewModelScope.launch {
            val s = c.settings.settings.first()
            if (!s.tmdbOn) return@launch
            val eps = c.tmdb.season(s.tmdbInUse, item.name, item.year, season, language)
            tmdbEpisodes.value += (item.id to season) to eps
        }
    }

    /** #280: the title's own logo, with Title Logos on. */
    val tmdbDetails = MutableStateFlow<Map<Pair<Kind, Long>, org.imdtv.iptvtv.data.addons.TmdbDetails>>(emptyMap())
    fun loadTmdbDetails(item: VodItem) {
        if (tmdbDetails.value.containsKey(item.detailKey)) return
        viewModelScope.launch {
            val s = c.settings.settings.first()
            if (!s.tmdbOn || !s.tmdbDetails) return@launch
            c.tmdb.details(s.tmdbInUse, item.kind == Kind.SERIES, item.name, item.year, language)?.let { tmdbDetails.value += item.detailKey to it }
        }
    }

    /** TMDB's recommendations the playlists have, by the title they're for; looked up with its details. */
    val similar = MutableStateFlow<Map<Pair<Kind, Long>, List<VodItem>>>(emptyMap())
    fun loadSimilar(item: VodItem) {
        if (similar.value.containsKey(item.detailKey)) return
        viewModelScope.launch {
            val s = c.settings.settings.first()
            if (!s.tmdbOn || s.tmdbInUse.isBlank()) return@launch
            val found = c.titleFinder.find(c.tmdb.recommended(s.tmdbInUse, item.kind == Kind.SERIES, item.name, item.year)).filter { it.detailKey != item.detailKey }
            similar.value += item.detailKey to found
        }
    }

    /** The titles like one open over its page, and the one opened last from there: Back from it finds the list as it was. */
    val similarAt = MutableStateFlow<Map<Pair<Kind, Long>, Int>>(emptyMap())

    fun loadTmdb(item: VodItem) {
        if (tmdb.value.containsKey(item.detailKey)) return
        viewModelScope.launch {
            val s = c.settings.settings.first()
            if (!s.tmdbOn) return@launch
            c.tmdb.score(s.tmdbInUse, item.kind == Kind.SERIES, item.name, item.year)?.let { tmdb.value += item.detailKey to it }
        }
    }

    init {
        viewModelScope.launch { clearQueryOnScopeChange(searchScope, query) }
        // Leave a grid whose category vanished or belongs to a previously active provider.
        viewModelScope.launch {
            categories.collect { list ->
                pendingGrid?.let { p -> list.find { it.category.id == p.id }?.let { gridCategory.value = it.category; pendingGrid = null } }
                // shortcut: a media server's grid (openOther) stays open even if that server is removed meanwhile; check otherPlaylists if that bites.
                gridCategory.value?.let { g -> if (g.id != serverGrid && list.none { it.category.id == g.id }) gridCategory.value = null }
            }
        }
    }

    fun setKind(k: Kind) {
        if (kind.value == k) return
        kind.value = k
        gridCategory.value = null
        focused.value = null
    }

    suspend fun inCategory(categoryId: Long, limit: Int = ROW_LIMIT): List<VodItem> {
        ownList(categoryId)?.let { return it.value.take(limit) }
        if (categoryId == TRENDING_ID) return items(kind.value, autoFor(kind.value).trending.take(limit))
        if (categoryId in (LIST_BASE + 1)..GENRE_BASE) return items(kind.value, autoFor(kind.value).genres[(GENRE_BASE - categoryId).toInt()].orEmpty().take(limit))
        if (categoryId == RECENT_ID) return inCategories(categories.value.map { it.category.id }.filter { it >= 0 }, minOf(limit, GRID_LIMIT), "ADDED")
        val sort = c.settings.settings.first().vodSort.name // Settings › Movies & Series › Sort by
        val k = kind.value
        return withContext(Dispatchers.Default) {
            if (k == Kind.MOVIE) { val one = onePoster(); c.db.movieDao().inCategory(categoryId, if (one) limit * 3 else limit, sort).let { if (one) oncePerFilm(it) else it }.take(limit).map { it.item() } }
            else c.db.seriesDao().inCategory(categoryId, limit, sort).map { it.item() }
        }
    }

    // shortcut: All as one list covers this playlist only (the rows view adds the other playlists in use); widen if asked.
    private suspend fun inCategories(ids: List<Long>, limit: Int = GRID_LIMIT, sort: String? = null): List<VodItem> {
        if (ids.isEmpty()) return emptyList()
        val by = sort ?: c.settings.settings.first().vodSort.name
        val k = kind.value
        return withContext(Dispatchers.Default) {
            if (k == Kind.MOVIE) c.db.movieDao().inCategories(ids, limit, by).let { if (onePoster()) oncePerFilm(it) else it }.map { it.item() }
            else c.db.seriesDao().inCategories(ids, limit, by).map { it.item() }
        }
    }

    /** Settings › One Poster per Film: only with the question which copy to play, or the others couldn't be reached. */
    private suspend fun onePoster() = c.settings.settings.first().let { it.onePoster && it.askQuality }
    private suspend fun oncePerFilm(l: List<org.imdtv.iptvtv.data.db.MovieEntity>): List<org.imdtv.iptvtv.data.db.MovieEntity> {
        if (l.size < 2) return l
        val cats = l.map { it.providerId }.distinct().flatMap { c.db.categoryDao().byRemoteIds(it, Kind.MOVIE) }.associateBy { it.id }
        // Per playlist: the question looks in the film's own one.
        val show = HashMap<Long, Long>(); val byId = l.associateBy { it.id }
        l.groupBy { it.providerId }.values.forEach { own -> show += onePosterEach(own.map { VersionRow(it.id, it.name, it.year, it.categoryId) },
            { id -> cats[id]?.let { it.locked || it.parentalLock } == true }) { id -> cats[id]?.name } }
        return if (show.size == l.size) l else l.mapNotNull { show[it.id]?.let(byId::get) }
    }
    private suspend fun oncePerFilmFound(l: List<VodItem>): List<VodItem> = if (l.size < 2 || l[0].kind != Kind.MOVIE || !onePoster()) l else withContext(Dispatchers.Default) {
        val rows = l.map { it.id }.chunked(500).flatMap { c.db.movieDao().byIds(it) }.associateBy { it.id }
        oncePerFilm(l.mapNotNull { rows[it.id] }).map { it.item() }
    }

    private suspend fun items(k: Kind, ids: List<Long>): List<VodItem> = withContext(Dispatchers.Default) {
        if (ids.isEmpty()) return@withContext emptyList()
        val byId = if (k == Kind.MOVIE) c.db.movieDao().byIds(ids).associate { it.id to it.item() }
        else c.db.seriesDao().byIds(ids).associate { it.id to it.item() }
        ids.mapNotNull { byId[it] }
    }

    /** Loads plot/backdrop/episodes once per item; failures are logged and leave the hero without them. */
    fun loadDetail(item: VodItem) { viewModelScope.launch { fetchDetail(item) } }

    private suspend fun fetchDetail(item: VodItem) {
        if (details.value[item.detailKey]?.let { !it.offline && !isOld(item, it) } == true) return
        val p = providerOf(item) ?: return
        // M3U has no movie details, and asking would download and hold the whole playlist; Stalker has no detail call.
        if (item.kind == Kind.MOVIE && p.type != ProviderType.XTREAM && !p.type.mediaServer) return
        runCatching {
            if (item.kind == Kind.MOVIE) source(p).movieDetail(item.remoteId).let {
                VodDetail(it.backdrop, it.plot, it.genre, it.director, it.cast, it.durationSecs, height = it.height, tmdbId = it.tmdbId, trailer = it.trailer, file = it.file)
            } else source(p).seriesDetail(item.remoteId).let {
                VodDetail(it.backdrop, it.plot, it.genre, null, null, null, it.episodes, tmdbId = it.tmdbId, trailer = it.trailer)
            }
        }.onSuccess { d -> details.value = details.value + (item.detailKey to d)
                // For its poster's mark; what was measured while playing stays.
                d.height?.takeIf { item.kind == Kind.MOVIE && org.imdtv.iptvtv.ui.heightKey(item) !in learnedHeights.value }?.let { learnHeight(item, it) }
                if (item.kind == Kind.SERIES) c.trakt.opened(item.id, item.providerId, item.name, item.year, d.episodes) }
            .onFailure { e ->
                Log.w("IptvVod", "Detail failed for ${item.name}", e)
                // Without the internet: the episodes that were saved can still be watched from the page.
                val saved = if (item.kind == Kind.SERIES && !details.value.containsKey(item.detailKey)) c.downloads.ofTitle(item.providerId, item.kind, item.id) else emptyList()
                if (saved.isNotEmpty()) details.value += item.detailKey to VodDetail(null, null, null, null, null, null, saved.map {
                    Episode(it.episode, it.season ?: 1, it.number ?: 0, it.episodeTitle.orEmpty(), null, null, null, it.url) }, offline = true)
            }
    }

    /** File Info: [info] of the title it is open for; [reading]: more may come from the file itself. */
    data class FileShown(val info: FileInfo?, val reading: Boolean)
    val file = MutableStateFlow<FileShown?>(null)
    private var fileJob: kotlinx.coroutines.Job? = null
    /** For the row above Play, by link. */
    val stats = MutableStateFlow<Map<String, FileInfo>>(emptyMap())
    private var statsJob: kotlinx.coroutines.Job? = null

    /** What files said of themselves, kept: each is read once. By a code of the link, as an M3U's own links hold its login. */
    private val files by lazy { app.getSharedPreferences("vod_files", android.content.Context.MODE_PRIVATE) }
    private fun code(url: String) = java.util.UUID.nameUUIDFromBytes(url.toByteArray()).toString()
    private suspend fun kept(url: String): FileInfo? = withContext(Dispatchers.IO) { files.getString(code(url), null)?.let { runCatching { c.json.decodeFromString(FileInfo.serializer(), it) }.getOrNull() } }
    private suspend fun keep(url: String, f: FileInfo) = withContext(Dispatchers.IO) {
        val e = files.edit(); if (files.all.size >= 1000) e.clear()
        e.putString(code(url), c.json.encodeToString(FileInfo.serializer(), f)).apply()
    }

    /** What the provider says of [item] or its [ep]isode. */
    private fun said(item: VodItem, ep: Episode?): FileInfo {
        val d = details.value[item.detailKey]
        val f = if (ep != null) ep.file ?: FileInfo() else d?.file ?: FileInfo(height = d?.height)
        return f.copy(seconds = f.seconds ?: (if (ep != null) ep.durationSecs else d?.durationSecs)?.takeIf { it > 0 })
    }
    private fun readable(p: ProviderEntity?, url: String) = p != null && p.type != ProviderType.STREMIO && org.imdtv.iptvtv.data.source.splitStreamHeaders(url).first.startsWith("http")
    private suspend fun read(p: ProviderEntity, item: VodItem, ep: Episode?, url: String): FileInfo? = try {
        org.imdtv.iptvtv.player.readFile(getApplication(), c.httpFor(p), org.imdtv.iptvtv.data.source.streamRequest(url, p.userAgent, p.login(), p.vpnId))
            .let { f -> f.copy(bytes = f.bytes ?: 0) } // 0 = the server doesn't say: not asked again
            .also { f -> keep(url, f); if (ep == null) f.height?.let { learnHeight(item, it) } }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) { null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Log.i("IptvVod", "File info: ${e.javaClass.simpleName}"); null }

    fun closeFile() { fileJob?.cancel(); file.value = null }
    /** What the provider says first; the file is opened only when that isn't enough. */
    fun loadFile(item: VodItem, ep: Episode?) {
        fileJob?.cancel(); statsJob?.cancel(); file.value = null
        val url = ep?.streamUrl ?: item.streamUrl
        fileJob = viewModelScope.launch {
            if (ep == null) fetchDetail(item)
            val before = url?.let { kept(it) }; val known = said(item, ep).or(before); val p = providerOf(item)
            // What was learned while it played, and most providers, leave its size out.
            val can = url != null && readable(p, url) && (!known.enough || known.bytes == null)
            file.value = FileShown(known, can)
            if (!can) return@launch
            // A recording under way has the playlist's connection: it goes first.
            val recording = c.recordings.running.value.values.count { it.providerId == item.providerId }
            val got = if (recording > 0 && recording >= (p!!.maxConnections?.takeIf { it > 0 } ?: 1)) null else read(p!!, item, ep, url!!)
            val all = said(item, ep).or(got).or(before)
            file.value = FileShown(all, false); stats.value += url!! to all
        }
    }

    /** The row above Play. The file is only opened by itself when the login has streams to spare: Play must never find it in use. */
    fun loadStats(item: VodItem, ep: Episode?) {
        statsJob?.cancel()
        val url = ep?.streamUrl ?: item.streamUrl ?: return
        statsJob = viewModelScope.launch {
            val p = providerOf(item) ?: return@launch
            if (ep == null && (p.type == ProviderType.XTREAM || p.type.mediaServer)) kotlinx.coroutines.withTimeoutOrNull(10_000) { details.first { item.detailKey in it } }
            val known = said(item, ep).or(kept(url))
            stats.value += url to known
            if (known.enough && known.bytes != null || !readable(p, url)) return@launch
            kotlinx.coroutines.delay(700) // not for every title passed on the way
            if (!c.streamFree(p, player.playingUrl.value != null, sure = true)) return@launch
            read(p, item, ep, url)?.let { stats.value += url to said(item, ep).or(it) }
        }
    }
    fun stopStats() { statsJob?.cancel() }

    /** The same title in the playlist's other qualities, by [detailKey]; the item itself is one of them. */
    val versions = MutableStateFlow<Map<Pair<Kind, Long>, List<VodVersion>>>(emptyMap())
    private var versionsJob: Pair<VodItem, kotlinx.coroutines.Job>? = null

    /** Finds [item]'s other versions when its page opens, and loads what the pop-up needs of them, so it's ready by the time Play is pressed. */
    fun loadVersions(item: VodItem) {
        versionsJob?.let { (i, job) -> if (i.id == item.id && i.kind == item.kind && job.isActive) return; job.cancel() }
        versionsJob = item to viewModelScope.launch {
            if (!c.settings.settings.first().askQuality) return@launch
            // Looked up at every opening: a playlist update may have brought or taken versions.
            val found = findVersions(item).also { versions.value = versions.value + (item.detailKey to it) }
            if (found.size > 1) found.filter { it.item.id != item.id && (item.kind == Kind.SERIES || it.quality.res == null) }.forEach { v -> launch { fetchDetail(v.item) } }
        }
    }

    private suspend fun findVersions(item: VodItem): List<VodVersion> = withContext(Dispatchers.Default) {
        val p = providerOf(item)?.takeIf { it.type != ProviderType.STREMIO } ?: return@withContext emptyList() // Stremio has Choose source
        val movies = item.kind == Kind.MOVIE
        // The name as the playlist has it: Remove Title Prefixes takes "4K - " off the one shown.
        val open = (if (movies) c.db.movieDao().byIds(listOf(item.id)).firstOrNull()?.let { VersionRow(it.id, it.name, it.year, it.categoryId) }
            else c.db.seriesDao().byIds(listOf(item.id)).firstOrNull()?.let { VersionRow(it.id, it.name, it.year, it.categoryId) }) ?: return@withContext emptyList()
        val run = searchRun(open.name).ifEmpty { return@withContext emptyList() }
        val cats = c.db.categoryDao().byRemoteIds(item.providerId, item.kind).associateBy { it.id }
        val rows = (if (movies) c.db.movieDao().containing(item.providerId, run) else c.db.seriesDao().containing(item.providerId, run))
            .filter { r -> r.categoryId == open.categoryId || cats[r.categoryId]?.let { it.hidden || it.blocked || it.locked || it.parentalLock } != true }
        val kept = versionsOf(open, rows) { id -> cats[id]?.name }
        val ids = kept.map { it.first.id }
        val items = (if (movies) c.db.movieDao().byIds(ids).map { it.item() } else c.db.seriesDao().byIds(ids).map { it.item() }).associateBy { it.id }
        kept.mapNotNull { (r, n) -> items[r.id]?.let { VodVersion(it, n.quality, n.language) } }
    }

    private class Saved(val item: VodItem, val episode: String, val file: String)
    /** [item] or [episode] of it, and the same in its other qualities, as each playlist row has it. */
    private fun everyVersion(item: VodItem, season: Int?, number: Int?, episode: String): List<Pair<VodItem, String>> =
        (listOf(item) + versions.value[item.detailKey].orEmpty().map { it.item }).distinctBy { it.id }.mapNotNull { v -> when {
            item.kind == Kind.MOVIE -> v to ""
            v.id == item.id -> v to episode
            else -> details.value[v.detailKey]?.episodes?.find { it.season == season && it.number == number }?.let { v to it.remoteId }
        } }
    /** The download of [item] or [episode], whichever quality it was saved in. */
    fun savedVersion(item: VodItem, episode: Episode?): DownloadEntity? = everyVersion(item, episode?.season, episode?.number, episode?.remoteId.orEmpty()).firstNotNullOfOrNull { (v, e) ->
        downloads.value.find { it.kind == v.kind && it.itemId == v.id && it.episode == e } }
    private suspend fun savedCopy(item: VodItem, episode: String): Saved? {
        val ep = details.value[item.detailKey]?.episodes?.find { it.remoteId == episode }
        return everyVersion(item, ep?.season, ep?.number, episode).firstNotNullOfOrNull { (v, e) -> c.downloads.fileOf(v.providerId, v.kind, v.id, e)?.let { Saved(v, e, it) } }
    }
    /** Saves the quality picked. */
    fun downloadChoice(choice: VersionChoice) = download(choice.item, details.value[choice.item.detailKey]?.episodes.orEmpty().filter { choice.item.kind == Kind.SERIES && it.remoteId == choice.episode })

    /** What to ask before playing [item] (or its [episode]); waits a moment for versions still loading. Under two = just play. */
    suspend fun choicesFor(item: VodItem, episode: org.imdtv.iptvtv.data.model.Episode?, forDownload: Boolean = false): List<VersionChoice> = withContext(Dispatchers.Main.immediate) { // its caller goes on to the player
        if (!c.settings.settings.first().askQuality || !forDownload && savedCopy(item, episode?.remoteId.orEmpty()) != null) return@withContext emptyList()
        kotlinx.coroutines.withTimeoutOrNull(8_000) {
            versionsJob?.takeIf { it.first.id == item.id && it.first.kind == item.kind }?.second?.join()
            // A series' other versions need their episodes: ask once more for a list that failed to load.
            if (item.kind == Kind.SERIES) kotlinx.coroutines.coroutineScope {
                versions.value[item.detailKey].orEmpty().filter { !details.value.containsKey(it.item.detailKey) }.forEach { v -> launch { fetchDetail(v.item) } }
            }
        }
        versionChoices(item, episode, versions.value[item.detailKey].orEmpty(), { details.value[it.detailKey] }, { details.value[it.detailKey]?.height ?: learnedHeight(it) })
    }

    /** The item's own playlist (another one's, from Continue watching or Favourites). */
    private suspend fun providerOf(item: VodItem): ProviderEntity? =
        provider.value?.takeIf { it.id == item.providerId } ?: c.db.providerDao().get(item.providerId)

    /** Its episodes were read before the new one came. */
    private fun isOld(item: VodItem, d: VodDetail) = item.kind == Kind.SERIES && newChecks.value.find { it.seriesId == item.id }
        ?.let { n -> d.episodes.none { org.imdtv.iptvtv.data.db.episodeCode(it.season, it.number) >= n.newest } } == true
    /** A series' page is open and shows [d]: what's on it is no longer new. */
    fun opened(item: VodItem, d: VodDetail?) {
        if (item.kind == Kind.SERIES && d != null && !d.offline && !isOld(item, d)) viewModelScope.launch { c.newEpisodes.seen(item.id, d.episodes) }
    }
    /** Before a series goes in Watchlist or Favourites: only what comes from now on is new. */
    private suspend fun follow(item: VodItem) {
        if (item.kind == Kind.SERIES && !c.db.watchlistDao().follows(item.id)) c.newEpisodes.followed(item.id, details.value[item.detailKey]?.episodes.orEmpty())
    }
    fun toggleWatchlist(item: VodItem) {
        viewModelScope.launch {
            if (c.db.watchlistDao().of(0).any { it.kind == item.kind && it.itemId == item.id }) c.db.watchlistDao().remove(item.providerId, item.kind, item.id)
            else { follow(item); c.db.watchlistDao().add(listOf(org.imdtv.iptvtv.data.db.WatchlistEntity(item.providerId, item.kind, item.id, System.currentTimeMillis()))) }
        }
    }

    fun toggleFavourite(item: VodItem) {
        viewModelScope.launch {
            if (item.kind to item.id in favouriteKeys.value) c.db.favouriteDao().remove(item.providerId, item.kind, item.id)
            else { follow(item); c.db.favouriteDao().add(FavouriteEntity(item.providerId, item.kind, item.id, System.currentTimeMillis())) }
        }
    }

    /** This movie's progress row, or one of this series' episodes ([episode] = its remoteId). */
    fun progressOf(item: VodItem, episode: String = ""): ProgressEntity? =
        progress.value.find { it.kind == item.kind && it.itemId == item.id && it.episode == episode }

    /** Takes [item] out of Continue watching: forgets where it (a series: every episode of it) was left; a media server is told too, or it came back from there. */
    // shortcut: a box synced with this one that also played it brings it back; carry removals in the sync if people report it.
    fun removeFromContinue(item: VodItem) {
        val rows = progress.value.filter { it.kind == item.kind && it.itemId == item.id }
        viewModelScope.launch {
            c.db.progressDao().deleteForItems(item.providerId, item.kind, listOf(item.id))
            c.trakt.unwatched(rows) // else its next update marks them again, and the series is back
            rows.filter { !it.completed }.forEach { c.providerRepository.reportProgress(it.copy(positionMs = 0)) }
        }
    }

    /** Mark watched (Play then starts over) or unwatched (forgets the position too). */
    fun setWatched(item: VodItem, watched: Boolean, episode: String = "") {
        viewModelScope.launch {
            val row = ProgressEntity(item.providerId, item.kind, item.id, 0, progressOf(item, episode)?.durationMs ?: 0,
                System.currentTimeMillis(), completed = watched, episode = episode)
            if (watched) c.db.progressDao().upsert(row) else c.db.progressDao().delete(item.providerId, item.kind, item.id, episode)
            c.providerRepository.reportProgress(row) // unwatched: position 0, not completed = the server forgets it too
            if (watched) c.trakt.watched(row) else c.trakt.unwatched(listOf(row))
        }
    }

    // shortcut: learned heights live in a small prefs file, not Room; move them to the DB if the list grows large.
    private val heightPrefs = app.getSharedPreferences("vod_heights", android.content.Context.MODE_PRIVATE)
    /** Heights read from streams as they played (B1), so the detail page can show them next time. */
    val learnedHeights = MutableStateFlow<Map<String, Int>>(emptyMap())
    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { // a file read: off the main thread
            learnedHeights.value = heightPrefs.all.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap() + learnedHeights.value
        }
    }
    fun learnedHeight(item: VodItem): Int? = learnedHeights.value[org.imdtv.iptvtv.ui.heightKey(item)]?.takeIf { it > 0 }
    /** Hold OK on a movie category › Check Movies. Add-on titles are left out: they are looked up only when played. */
    fun checkFilms(cat: CategoryEntity) { viewModelScope.launch {
        val films = c.db.movieDao().observeByCategory(cat.id).first().filter { !it.streamUrl.isNullOrEmpty() && !it.streamUrl.startsWith(org.imdtv.iptvtv.data.source.STREMIO_PLAY) }.map { it.item() }
        val byId = films.associateBy { it.id }
        val known = learnedHeights.value.let { h -> films.filter { org.imdtv.iptvtv.ui.heightKey(it) in h }.mapTo(HashSet()) { it.id } }
        c.checkFilms.send(org.imdtv.iptvtv.player.FilmCheck(cat.name, films.map { f ->
            org.imdtv.iptvtv.data.db.ChannelEntity(id = f.id, providerId = f.providerId, categoryId = f.categoryId, remoteId = f.remoteId, name = f.name, logo = null, number = null, tvgId = null, streamUrl = f.streamUrl!!) }, known) { id, h -> byId[id]?.let { learnHeight(it, h) } })
    } }
    private fun learnHeight(item: VodItem, h: Int) = learnHeight(org.imdtv.iptvtv.ui.heightKey(item), h)
    private fun learnHeight(key: String, h: Int) {
        if (learnedHeights.value[key] != h) { heightPrefs.edit().putInt(key, h).apply(); learnedHeights.value = learnedHeights.value + (key to h) } }
    private var learn: kotlinx.coroutines.Job? = null
    private var started: Triple<String, VodItem, String>? = null
    /** The lower qualities of the film or episode playing from [url], best first. */
    suspend fun lowerThan(url: String): List<VersionChoice> {
        val (_, item, id) = started?.takeIf { it.first == url } ?: return emptyList()
        loadVersions(item)
        return choicesFor(item, details.value[item.detailKey]?.episodes?.find { it.remoteId == id }).let { all -> lowerChoices(all, url) }
    }
    /** #71: the link playing and its parts to skip (intro, recap, end credits). */
    val skipParts = MutableStateFlow<Pair<String, List<SkipPart>>?>(null)
    private var introJob: kotlinx.coroutines.Job? = null
    /** The episode started last: its link, series and remoteId. */
    private var playing: Triple<String, VodItem, String>? = null

    /** #71: the episode at [url] ended: starts the one after it and returns (series, episode); null = off, the last one, or not an episode. */
    /** [pressed]: the Next episode button, which works with Auto-play off too. */
    fun playNext(url: String, pressed: Boolean = false): Pair<VodItem, org.imdtv.iptvtv.data.model.Episode>? {
        if (!pressed && (!autoplayNext.value || url == stayedOn)) return null
        val (_, item, id) = playing?.takeIf { it.first == url } ?: return null
        val next = nextAfter(url) ?: return null
        if (!pressed && asksNext()) { c.watchProgress.save(); stillWatching.value = url; return null }
        alone.value = if (pressed) 0 else alone.value + 1
        stayedOn = null
        drawn = if (shuffling != null) next.season to next.number else null
        c.watchProgress.save() // the one that ended counts as watched before the player moves on
        play(next.streamUrl, item, next.remoteId)
        return item to next
    }

    /** Whether another episode starts by itself when the one at [url] ends. */
    fun goesOnAfter(url: String): Boolean = autoplayNext.value && url != stayedOn && !asksNext() && nextAfter(url) != null

    /** The episode after the one playing from [url]; null = the last one, or not an episode. */
    fun nextAfter(url: String?): org.imdtv.iptvtv.data.model.Episode? = playing?.takeIf { it.first == url }
        ?.let { if (shuffling != null) return shuffling else it }?.let { (_, item, id) -> org.imdtv.iptvtv.player.episodeAfter(details.value[item.detailKey]?.episodes.orEmpty(), id) }

    /** Shuffle: the episode that comes after the one playing; null = episodes play in their order. */
    private var shuffling: Episode? = null
    /** The episode Shuffle asked for (season and number: another quality has its own ids), until it starts. */
    private var drawn: Pair<Int, Int>? = null
    /** What Shuffle has played of the series, so it goes through all of them before one comes again. */
    private val shuffled = HashSet<Pair<Int, Int>>()

    /** A random episode of [item]; whatever plays next is random too. Null = there are none. */
    fun shuffle(item: VodItem): Episode? {
        shuffled.clear()
        val eps = details.value[item.detailKey]?.episodes.orEmpty()
        val last = progress.value.firstOrNull { it.kind == item.kind && it.itemId == item.id }?.episode // not the one just seen
        return randomEpisode(eps, eps.filter { it.remoteId == last }.mapTo(HashSet()) { it.season to it.number })?.also { drawn = it.season to it.number }
    }

    /** Still Watching?: the link of the episode that ended and waits for an answer. */
    val stillWatching = MutableStateFlow<String?>(null)
    /** Episodes that started by themselves since anything was pressed. */
    val alone = MutableStateFlow(0)
    private val stillAfter = c.settings.settings.map { it.stillWatching }.stateIn(viewModelScope, SharingStarted.Eagerly, org.imdtv.iptvtv.data.settings.AppSettings().stillWatching)
    /** This episode's end asks instead of starting the next. */
    fun asksNext(): Boolean = asksStill(alone.value, stillAfter.value)
    /** A button or a touch: somebody is watching. */
    fun someoneHere() { if (alone.value != 0) alone.value = 0 }

    /** Back on the Next episode button: this episode ends without starting the next. */
    fun stayOn(url: String) { stayedOn = url }
    private var stayedOn: String? = null

    val autoplayNext = c.settings.settings.map { it.autoplayNext }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** False: its category is locked and the PIN wasn't given. */
    private suspend fun unlocked(item: VodItem): Boolean {
        val cat = item.categoryId ?: return true
        val locked = c.settings.settings.first().let { s -> s.parentalOn && s.parentalLocked(c.db.categoryDao().get(cat)?.let { it.parentalLock || it.blocked } == true, null) }
        return c.parental.allow(locked, "v${item.kind}${item.id}", Long.MAX_VALUE, ask = true)
    }

    /** Add to Multi-Watch: a film or episode ([url]) as a tile, from where it was left. */
    fun tile(item: VodItem, title: String, url: String, episode: String = "") = org.imdtv.iptvtv.ui.live.vodTile(item, title, url, episode)
    /** #292: a film from its poster, from where it was left. */
    fun playExternally(film: VodItem) = film.streamUrl?.let { url ->
        play(url, film, startMs = org.imdtv.iptvtv.player.resumeAt(progress.value.find { it.kind == film.kind && it.itemId == film.id && it.episode == "" }), external = film.name) }

    /**
     * Plays [url] from [startMs]; for [item] (the movie, or the series [episode] belongs to: its remoteId) remembers
     * the picture height once known, and where it's left (see WatchProgress). [external]: the title, to open it in another
     * player app instead (its position isn't known afterwards, so nothing is remembered).
     */
    fun play(url: String, item: VodItem? = null, episode: String = "", startMs: Long = 0, external: String? = null) {
        statsJob?.cancel(); fileJob?.cancel() // the login may allow one stream
        viewModelScope.launch {
            val p = item?.let { providerOf(it) } ?: provider.value
            // Parental controls: a locked category's titles need the PIN. shortcut: no VOD age ratings (list APIs carry none), add them if a provider field proves reliable.
            if (item != null && !unlocked(item)) return@launch
            // Saved here: no internet needed. Another app can't open this one's files.
            val saved = if (item == null || external != null) null else savedCopy(item, episode)
            if (saved != null) return@launch startPlay(p, saved.file, saved.item, saved.episode, startMs, kotlinx.coroutines.withTimeoutOrNull(3_000) { onlineSubs(item, episode) }.orEmpty())
            val real = if (url.startsWith(org.imdtv.iptvtv.data.source.STREMIO_PLAY) && p != null) {
                runCatching { (source(p) as? org.imdtv.iptvtv.data.source.StremioSource)?.stream(url) }.getOrNull()
                    ?: return@launch run { android.widget.Toast.makeText(app, R.string.vod_stremio_no_stream, android.widget.Toast.LENGTH_LONG).show() }
            } else url
            if (external != null) {
                if (!p?.vpnId.isNullOrEmpty()) return@launch // another app wouldn't go through the VPN: the callers ask [usesVpn]
                val link = if (org.imdtv.iptvtv.data.source.isStalkerLink(real)) runCatching { c.stalkerLinks.resolve(real) }.getOrNull() else real
                val opened = link != null && org.imdtv.iptvtv.player.canOpenExternally(link) &&
                    org.imdtv.iptvtv.player.openExternally(app, org.imdtv.iptvtv.data.source.streamRequest(link, p?.userAgent, p?.login(), p?.vpnId.orEmpty()).let { r -> r.copy(url = c.backups.now(r.url)) }, external, startMs)
                if (!opened) android.widget.Toast.makeText(app, R.string.vod_external_none, android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            // #47: Plex keeps sidecar subtitles as separate streams; a failed lookup just plays without them.
            val subs = if (p?.type == org.imdtv.iptvtv.data.db.ProviderType.PLEX && item != null)
                runCatching { source(p).subtitles(episode.ifEmpty { item.remoteId }) }.getOrDefault(emptyList()) else emptyList()
            startPlay(p, real, item, episode, startMs, subs + onlineSubs(item, episode))
        }
    }

    /** [item]'s playlist goes through a VPN: only the app's own player does. */
    fun usesVpn(item: VodItem): Boolean = c.vpnOf(item.providerId).isNotEmpty()

    /** #133: a subtitle file from the user's OpenSubtitles/SubDL account; none when it's off or nothing matches. */
    private suspend fun onlineSubs(item: VodItem?, episode: String): List<org.imdtv.iptvtv.data.source.SideSubtitle> {
        item ?: return emptyList()
        val s = c.settings.settings.first()
        val src = runCatching { org.imdtv.iptvtv.data.source.OnlineSubs.valueOf(s.onlineSubs) }.getOrDefault(org.imdtv.iptvtv.data.source.OnlineSubs.OFF)
        if (src == org.imdtv.iptvtv.data.source.OnlineSubs.OFF) return emptyList()
        val ep = details.value[item.detailKey]?.episodes?.firstOrNull { it.remoteId == episode }
        return c.onlineSubtitles.find(src, s.onlineSubsKey, org.imdtv.iptvtv.data.source.subtitleQuery(item.name), item.year,
            ep?.season, ep?.number, s.subtitleLanguage ?: java.util.Locale.getDefault().language)
    }

    /** #41: (label, direct link) for each source the Stremio add-ons have for [url]; empty for other playlists or none. */
    suspend fun sourceChoices(url: String, item: VodItem): List<Pair<String, String>> {
        if (!url.startsWith(org.imdtv.iptvtv.data.source.STREMIO_PLAY)) return emptyList()
        val p = providerOf(item) ?: provider.value ?: return emptyList()
        return runCatching { (source(p) as? org.imdtv.iptvtv.data.source.StremioSource)?.streams(url) }.getOrNull().orEmpty()
    }

    val parentalOn: StateFlow<Boolean> = c.settings.settings.map { it.parentalOn }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** Empty = the provider's name again. */
    fun renameCategory(cat: CategoryEntity, name: String) { viewModelScope.launch { c.db.categoryDao().setCustomName(cat.id, name.trim().ifEmpty { null }) } }

    /** Hold OK on a category in the rail › Enable / Disable Parental Lock; unlocking takes the PIN. */
    fun setParentalLock(cat: CategoryEntity, on: Boolean) {
        viewModelScope.launch { if (on || c.parental.askPin()) c.db.categoryDao().setParentalLock(cat.id, on) }
    }

    private fun startPlay(p: ProviderEntity?, url: String, item: VodItem?, episode: String, startMs: Long,
                          subs: List<org.imdtv.iptvtv.data.source.SideSubtitle> = emptyList()) {
        player.play(url, p?.userAgent, p?.login(), vpn = p?.vpnId.orEmpty(), vod = true, startMs = startMs, subtitles = subs, trackKey = item?.let { org.imdtv.iptvtv.player.TrackKey(it.kind, it.id, it.providerId) },
            parallel = p?.type == org.imdtv.iptvtv.data.db.ProviderType.PLEX || p?.type == org.imdtv.iptvtv.data.db.ProviderType.JELLYFIN || p?.type == org.imdtv.iptvtv.data.db.ProviderType.EMBY)
        learn?.cancel()
        introJob?.cancel()
        skipParts.value = null
        if (p != null && item != null) introJob = viewModelScope.launch { findSkips(p, item, episode, url) }
        stayedOn = null
        val eps = if (item?.kind == Kind.SERIES) details.value[item.detailKey]?.episodes.orEmpty() else emptyList()
        val at = eps.firstOrNull { it.remoteId == episode }?.let { it.season to it.number }
        shuffling = if (at == null || at != drawn) null else {
            shuffled += at
            randomEpisode(eps, shuffled) ?: run { shuffled.clear(); shuffled += at; randomEpisode(eps, shuffled) }
        }
        drawn = null
        playing = item?.takeIf { it.kind == Kind.SERIES }?.let { Triple(url, it, episode) }
        started = item?.let { Triple(url, it, episode) }
        if (item == null) return
        p?.let { c.watchProgress.start(it.id, item.kind, item.id, episode, url) }
        learn = viewModelScope.launch {
            // Only while this stream is still the one playing: a live channel tuned after a failed start mustn't count.
            val h = player.formats.takeWhile { player.playingUrl.value == url }.firstOrNull { f -> f.height != null }?.height ?: return@launch
            learnHeight(item, h)
            if (item.kind == Kind.SERIES && episode.isNotEmpty()) learnHeight(org.imdtv.iptvtv.ui.episodeHeightKey(item, episode), h)
            val f = org.imdtv.iptvtv.player.fileInfoOf(player.player.currentTracks.groups.map { it.getTrackFormat(0) }, null)
            if (f.enough && !url.startsWith("/") && kept(url) == null) { keep(url, f); stats.value += url to (stats.value[url]?.or(f) ?: f) }
        }
    }

    /** The media server's own intro at once, then what TheIntroDB knows of the title. */
    private suspend fun findSkips(p: ProviderEntity, item: VodItem, episode: String, url: String) {
        val s = c.settings.settings.first()
        if (s.skipIntro == org.imdtv.iptvtv.data.addons.SkipMode.OFF) return
        val own = if (p.type.mediaServer && item.kind == Kind.SERIES && episode.isNotEmpty())
            runCatching { source(p).intro(episode) }.onFailure { Log.i("IptvVod", "No intro markers: $it") }.getOrNull()?.let { SkipPart(SkipKind.INTRO, it.first, it.last) } else null
        if (own != null) skipParts.value = url to listOf(own)
        // The length tells one cut of a title from another; it is known once the video has opened.
        val length = kotlinx.coroutines.withTimeoutOrNull(60_000) {
            while (true) { if (player.playingUrl.value == url) player.player.duration.takeIf { it > 0 }?.let { return@withTimeoutOrNull it }; kotlinx.coroutines.delay(500) }
            @Suppress("UNREACHABLE_CODE") null
        } ?: return
        fetchDetail(item)
        val d = details.value[item.detailKey]
        val ep = if (item.kind == Kind.SERIES) d?.episodes?.find { it.remoteId == episode } ?: return else null
        val id = d?.tmdbId ?: c.tmdb.id(s.tmdbInUse, item.kind == Kind.SERIES, item.name, item.year) ?: return
        val found = c.introDb.parts(id, ep?.season, ep?.number, length)
        if (found.isNotEmpty()) skipParts.value = url to (listOfNotNull(own) + found.filter { own == null || it.kind != SkipKind.INTRO })
    }

    companion object {
        const val ROW_LIMIT = 30
        const val GRID_LIMIT = 600
        /** shortcut: a grid holds its whole category in memory; page it from the database if libraries pass this. */
        const val GRID_MAX = 20_000
        /** The Continue watching pseudo-category (not a row in the category table). */
        const val CONTINUE_ID = -2L
        /** #201 Recently added pseudo-category. */
        const val RECENT_ID = -3L
        /** Trending (TMDB) pseudo-category. */
        const val TRENDING_ID = -4L
        const val WATCHLIST_ID = -5L
        const val NEW_EPISODES_ID = -6L
        const val DOWNLOADS_ID = -7L
        /** The user's own list n is the pseudo-category LIST_BASE - n: far below any genre's. */
        const val LIST_BASE = -1_000_000_000L
        /** #273: Unwatched Favourites pseudo-category. */
        const val UNWATCHED_ID = -8L
        /** Trakt watchlist pseudo-category. */
        const val TRAKT_ID = -9L
        /** Favourites pseudo-category. */
        const val FAVOURITES_ID = -10L
        /** Automatic library: genre g is the pseudo-category GENRE_BASE - g. */
        const val GENRE_BASE = -100L
    }
}

/** [alone] episodes started by themselves after the one somebody chose: with [after] watched in a row it is time to ask (0 = never). */
internal fun asksStill(alone: Int, after: Int): Boolean = after > 0 && alone + 1 >= after

/** One of [eps] at random, none of [not] while there is another. */
internal fun randomEpisode(eps: List<Episode>, not: Set<Pair<Int, Int>>, random: kotlin.random.Random = kotlin.random.Random): Episode? =
    eps.filter { (it.season to it.number) !in not }.randomOrNull(random)

/** #273: whether a favourite is still to watch: a film not finished, a series with nothing finished or, once its [episodes] are known, one of them not finished. */
internal fun unwatched(kind: Kind, finished: Set<String>, episodes: List<String>?): Boolean =
    finished.isEmpty() || kind == Kind.SERIES && episodes != null && episodes.any { it !in finished }
