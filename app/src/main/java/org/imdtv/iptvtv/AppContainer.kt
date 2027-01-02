package org.imdtv.iptvtv

import kotlinx.coroutines.flow.retryWhen
import org.imdtv.iptvtv.data.db.login
import android.content.Context
import kotlinx.coroutines.launch
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.imdtv.iptvtv.data.epg.EpgImporter
import org.imdtv.iptvtv.data.epg.EpgMatcher
import org.imdtv.iptvtv.data.epg.EpgShareSources
import org.imdtv.iptvtv.data.epg.XmltvParser
import org.imdtv.iptvtv.data.repo.CatalogueSync
import org.imdtv.iptvtv.data.catalogue.tvLanguage
import org.imdtv.iptvtv.data.catalogue.countriesOfLanguage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import org.imdtv.iptvtv.data.repo.ProviderRepository
import org.imdtv.iptvtv.data.logos.LogoRepository
import org.imdtv.iptvtv.data.logos.LogoPackRepository
import org.imdtv.iptvtv.data.settings.LogoKind
import org.imdtv.iptvtv.data.settings.SettingsRepository
import org.imdtv.iptvtv.data.source.M3uSource
import org.imdtv.iptvtv.data.source.PlaylistSource
import org.imdtv.iptvtv.data.source.XtreamSource
import org.imdtv.iptvtv.data.source.xtreamJson
import org.imdtv.iptvtv.player.PlayerManager
import java.util.concurrent.TimeUnit

/** Manual dependency wiring. */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    init { org.imdtv.iptvtv.data.repo.ChannelMerge.store = appContext.getSharedPreferences("merge_probe", Context.MODE_PRIVATE) }
    val db: AppDatabase by lazy { AppDatabase.create(appContext) }
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .dns(names.app)
            .build()
    }
    /** The setting as it is now, for the web clients' threads; a change goes for the next connection. */
    private val dnsChoice by lazy {
        val now = kotlinx.coroutines.flow.MutableStateFlow(kotlinx.coroutines.runBlocking { settings.settings.first().dnsChoice })
        background.launch { settings.settings.collect { s -> if (s.dnsChoice != now.value) { now.value = s.dnsChoice; names.forget(); http.connectionPool.evictAll() } } }
        now
    }
    val names: org.imdtv.iptvtv.data.net.Names by lazy { org.imdtv.iptvtv.data.net.Names({ dnsChoice.value }) }
    /** Reads the playlists the first time: from a request's thread, not the main one. */
    val backups: org.imdtv.iptvtv.data.net.Backups by lazy {
        org.imdtv.iptvtv.data.net.Backups().also { b ->
            kotlinx.coroutines.runBlocking { b.set(db.providerDao().all()) }
            background.launch { db.providerDao().observeAll().collect(b::set) }
        }
    }
    /** Playlists, guides, recordings and the stream probe: accepts a panel's self-signed certificate ([org.imdtv.iptvtv.data.net.LenientTls]). */
    val iptvHttp: OkHttpClient by lazy {
        http.newBuilder().sslSocketFactory(org.imdtv.iptvtv.data.net.LenientTls.socketFactory, org.imdtv.iptvtv.data.net.LenientTls.trustManager)
            .hostnameVerifier(org.imdtv.iptvtv.data.net.LenientTls.hostnames).dns(names.provider).addInterceptor { backups.intercept(it) }.build()
    }
    val vpns by lazy { org.imdtv.iptvtv.data.vpn.Vpns(appContext, iptvHttp, resolve = { host -> names.provider.lookup(host).let { all -> all.firstOrNull { it is java.net.Inet4Address } ?: all.first() } }) }
    val playerWeb by lazy { org.imdtv.iptvtv.player.PlayerWeb(iptvHttp, names) { backups } }
    /** For everything asked of [p]'s servers: through its VPN when it has one, else [iptvHttp]. */
    fun httpFor(p: ProviderEntity): OkHttpClient { if (p.id != 0L) backups.note(p); return vpns.client(p.vpnId) }
    val json: Json = xtreamJson()
    val onlineSubtitles by lazy { org.imdtv.iptvtv.data.source.OnlineSubtitles(http, appContext.cacheDir) }
    val tmdbClient by lazy { org.imdtv.iptvtv.data.addons.TmdbClient(http) }
    val tmdb by lazy { org.imdtv.iptvtv.data.addons.TmdbRatings(tmdbClient, db.tmdbDao(), titles = db.tmdbTitleDao()) }
    val trakt by lazy {
        org.imdtv.iptvtv.data.addons.Trakt(org.imdtv.iptvtv.data.addons.TraktClient(http, BuildConfig.TRAKT_CLIENT_ID), appContext.getSharedPreferences("trakt", Context.MODE_PRIVATE), java.io.File(appContext.filesDir, "trakt.json"),
            films = { providerRepository.activeProviderId.first()?.let { db.movieDao().titles(providerRepository.inUse(it, org.imdtv.iptvtv.data.model.Kind.MOVIE)) } ?: emptyList() },
            rows = { db.progressDao().everything() }, save = { db.progressDao().upsertAll(it) }, title = ::traktPlay)
    }
    /** Signs in with the user's own Google client, typed in the app: the app comes with none. */
    val tour by lazy { org.imdtv.iptvtv.ui.Tour(appContext) }
    val drive by lazy { org.imdtv.iptvtv.data.backup.GoogleDrive(http, appContext.getSharedPreferences("drive", Context.MODE_PRIVATE)) }
    /** What [row] is of, for Trakt: an episode's numbers come from its series' page, asked for again if it wasn't opened. */
    private suspend fun traktPlay(row: org.imdtv.iptvtv.data.db.ProgressEntity): org.imdtv.iptvtv.data.addons.TraktPlay? {
        if (row.kind == org.imdtv.iptvtv.data.model.Kind.MOVIE) return db.movieDao().byIds(listOf(row.itemId)).firstOrNull()?.let { org.imdtv.iptvtv.data.addons.TraktPlay(false, it.name, it.year, null, null, row.updatedAt) }
        val s = db.seriesDao().byIds(listOf(row.itemId)).firstOrNull() ?: return null
        val episodes = trakt.episodesOf(s.id) ?: runCatching { sourceFor(db.providerDao().get(row.providerId) ?: return null).seriesDetail(s.remoteId).episodes }.getOrNull()
        return episodes?.find { it.remoteId == row.episode }?.let { org.imdtv.iptvtv.data.addons.TraktPlay(true, s.name, s.year, it.season, it.number, row.updatedAt) }
    }
    val titleFinder by lazy { org.imdtv.iptvtv.ui.vod.TitleFinder(this) }
    val autoLibrary by lazy {
        org.imdtv.iptvtv.data.addons.AutoLibrary(tmdbClient, db.tmdbTitleDao(),
            rows = { k, ids -> if (k == org.imdtv.iptvtv.data.model.Kind.MOVIE) db.movieDao().titles(ids) else db.seriesDao().titles(ids) },
            inUse = { k -> providerRepository.activeProviderId.first()?.let { providerRepository.inUse(it, k) } ?: emptyList() },
            prefs = appContext.getSharedPreferences("auto_library", Context.MODE_PRIVATE))
    }
    val prefs: DataStore<Preferences> by lazy {
        Patient(PreferenceDataStoreFactory.create { appContext.preferencesDataStoreFile("settings") })
    }

    /** A fresh source per call: M3U caches its parse per instance, i.e. per sync. */
    fun sourceFor(p: ProviderEntity): PlaylistSource = when (p.type) {
        ProviderType.XTREAM -> XtreamSource(
            p.url, p.username.orEmpty(), p.password.orEmpty(), p.streamFormat, httpFor(p), json, p.userAgent,
        )
        ProviderType.M3U -> M3uSource(p.url, p.epgOverrideUrls, httpFor(p), p.userAgent, p.links.takeIf { p.url == org.imdtv.iptvtv.data.source.MY_LINKS })
        ProviderType.DISPATCHARR -> org.imdtv.iptvtv.data.source.DispatcharrSource(p.url, httpFor(p), p.userAgent)
        ProviderType.STALKER -> org.imdtv.iptvtv.data.source.StalkerSource(p.id, stalkerLinks.client(p), moviesOff = !p.loads(org.imdtv.iptvtv.data.model.Kind.MOVIE))
        ProviderType.PLEX -> org.imdtv.iptvtv.data.source.PlexSource(p.url, p.password.orEmpty(), plexClientId,
            p.skipLibraries.split(',').filter { it.isNotEmpty() }.toSet(), http, json)
        ProviderType.JELLYFIN, ProviderType.EMBY -> org.imdtv.iptvtv.data.source.JellyfinSource(p.url, p.password.orEmpty(), p.username.orEmpty(), jellyfinHeader,
            p.skipLibraries.split(',').filter { it.isNotEmpty() }.toSet(), http, json, emby = p.type == ProviderType.EMBY)
        ProviderType.SMB -> org.imdtv.iptvtv.data.source.parseShareAddress(p.url).let { a ->
            org.imdtv.iptvtv.data.source.SmbSource(org.imdtv.iptvtv.recording.SmbSettings(a?.first.orEmpty(), a?.second.orEmpty(), a?.third.orEmpty(), p.username.orEmpty(), p.password.orEmpty()),
                p.name, p.skipLibraries.split(',').filter { it.isNotEmpty() }.toSet())
        }
        ProviderType.STREMIO -> org.imdtv.iptvtv.data.source.StremioSource(p.password.orEmpty(), p.skipLibraries.split(',').filter { it.isNotEmpty() }.toSet(), stremioAuth, http, json)
    }

    /** Plex's X-Plex-Client-Identifier: this install's Android id (stable, needs no storage). */
    val plexClientId: String by lazy {
        android.provider.Settings.Secure.getString(appContext.contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "ghost-cable-tv"
    }
    val plexAuth by lazy { org.imdtv.iptvtv.data.source.PlexAuth(http, json, plexClientId, "Ghost Cable TV") }
    /** Jellyfin's Authorization header without the token; the same device id as Plex. */
    val jellyfinHeader by lazy { org.imdtv.iptvtv.data.source.jellyfinAuthHeader(android.os.Build.MODEL ?: "Android TV", plexClientId, org.imdtv.iptvtv.BuildConfig.VERSION_NAME) }
    val stremioAuth by lazy { org.imdtv.iptvtv.data.source.StremioAuth(http, json) }
    val jellyfinAuth by lazy { org.imdtv.iptvtv.data.source.JellyfinAuth(http, json, jellyfinHeader) }
    val embyAuth by lazy { org.imdtv.iptvtv.data.source.JellyfinAuth(http, json, jellyfinHeader, emby = true) }

    /** Portal sessions per playlist, shared by sync, playback and recording. */
    val stalkerLinks by lazy { org.imdtv.iptvtv.data.source.StalkerLinks(iptvHttp, ::httpFor) { db.providerDao().get(it) } }

    val catalogueSync: CatalogueSync by lazy {
        CatalogueSync(db, keepLanguage = { if (settings.settings.first().matchTvLanguage) tvLanguage() else null },
            mergeOptions = { with(settings.settings.first()) { org.imdtv.iptvtv.data.repo.MergeOptions(mergeChannels, mergeAcross, mergeBy == org.imdtv.iptvtv.data.settings.MergeBy.RESOLUTION) } })
    }
    val providerRepository: ProviderRepository by lazy {
        // Logo matching runs after the sync result is shown, and one step failing doesn't skip the others.
        ProviderRepository(db, catalogueSync, ::sourceFor, prefs, afterSync = { id ->
            background.launch {
                fun failed(what: String, e: Exception) = android.util.Log.w("AppContainer", "$what after sync failed: $e")
                try { logoPack.rematch(id) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; failed("pack rematch", e) }
                try { if (LogoKind.OPEN_SOURCE in settings.settings.first().logoOrder) logos.refreshBuiltin(id) } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e; failed("tv-logos match", e)
                }
                // A Dispatcharr playlist's channels (or key) may have changed: its server recordings are matched again.
                try { db.providerDao().get(id)?.takeIf { it.type == ProviderType.DISPATCHARR }?.let { recordings.server?.forgetChannels(id); recordings.server?.sync(it) } }
                catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; failed("Dispatcharr recordings", e) }
                try { newEpisodes.check(30 * 60_000L) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; failed("new episodes", e) }
                try { logos.pruneCustom() } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; failed("logo clean-up", e) }
            }
        })
    }
    /** App-lifetime work that must not hold up the caller (logo matching after a sync). */
    val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    /** tv-logos list, packs in `<providerId>/` and hand-picked logos in `custom/` share this folder. */
    private val logoDir by lazy { java.io.File(appContext.filesDir, "logos") }
    val logos: LogoRepository by lazy { LogoRepository(db, http, logoDir, tvCountry = { org.imdtv.iptvtv.data.catalogue.tvCountry() }, chosen = { settings.settings.first().logoCountries }) }
    val logoPack: LogoPackRepository by lazy { LogoPackRepository(db, logoDir) }
    val settings: SettingsRepository by lazy { SettingsRepository(prefs) }
    // After [settings]: started any earlier, it could run before that field is set (a crash at app start).
    init { background.launch { settings.settings.collect { org.imdtv.iptvtv.data.epg.guideWorkHigh = it.updateSpeed == org.imdtv.iptvtv.data.settings.UpdateSpeed.HIGH } } }
    val parental by lazy { org.imdtv.iptvtv.data.parental.ParentalGate(settings, kids = { profiles.kidsInUse() }) }
    val epgImporter: EpgImporter by lazy { EpgImporter(db, iptvHttp, XmltvParser(), wanted = { epgMatcher.wanted(it) }, httpFor = { p -> p?.let(::httpFor) ?: iptvHttp }) }
    val epgMatcher: EpgMatcher by lazy { EpgMatcher(db, settings = { settings.settings.first() }, ownUrls = { providerRepository.playlistGuideUrls(it) }) }
    /** The TV guide as read so far, for as long as the app runs. */
    val guideCache = org.imdtv.iptvtv.data.repo.GuideCache()
    val epgShare: EpgShareSources by lazy {
        // The TV language's countries (user, 2026-11-11): English → UK, US, CA, AU, IE, NZ (~22 MB), not every shown country (~32 MB).
        EpgShareSources(db, countries = { countriesOfLanguage(tvLanguage()) }) { url ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                org.imdtv.iptvtv.data.epg.retryNetwork(url) {
                    http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                        if (!r.isSuccessful) throw java.io.IOException("epgshare01: HTTP ${r.code}")
                        r.body!!.string()
                    }
                }
            }
        }
    }

    val newEpisodes by lazy { org.imdtv.iptvtv.data.series.NewEpisodes(db, settings.settings, ::sourceFor, notify = { org.imdtv.iptvtv.data.series.EpisodeNotice.post(appContext, it) }) }
    val profiles by lazy { org.imdtv.iptvtv.data.profile.Profiles(db.profileDao(), settings, alone = { sync.paused(it) }) }
    val introDb by lazy { org.imdtv.iptvtv.data.addons.IntroDb(http) }

    val backup: org.imdtv.iptvtv.data.backup.BackupRepository by lazy {
        org.imdtv.iptvtv.data.backup.BackupRepository(db, settings, providerRepository)
    }

    val sync: org.imdtv.iptvtv.data.sync.SyncManager by lazy {
        org.imdtv.iptvtv.data.sync.SyncManager(appContext, prefs, backup, afterMirror = { r ->
            // New playlists get matched by the guide import; the rest only when the matcher's inputs changed.
            if (r.added.isNotEmpty()) org.imdtv.iptvtv.work.EpgRefreshWorker.runNow(appContext)
            else if (r.guideChanged) db.providerDao().ids().forEach { epgMatcher.rematch(it) }
        }, background, mainInUse = { profiles.mainInUse() }, drive = { drive.takeIf { it.account.value != null } })
    }

    val updater: org.imdtv.iptvtv.data.update.Updater by lazy { org.imdtv.iptvtv.data.update.Updater(appContext, http, json, prefs) {
        // #195: a backup before each in-app update; null with no playlists (nothing to save).
        if (db.providerDao().all().isEmpty()) null
        else org.imdtv.iptvtv.data.backup.writeBackup(appContext, kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            org.imdtv.iptvtv.data.backup.encodeBackup(backup.create()) }, settings.settings.first().backupFolder)
    } }

    val search: org.imdtv.iptvtv.data.search.SearchRepository by lazy { org.imdtv.iptvtv.data.search.SearchRepository(db) }

    private val player = lazy {
        PlayerManager(appContext).also { p ->
            // Live pause files a killed app left behind.
            java.io.File(appContext.cacheDir, "timeshift").listFiles()?.let { old -> Thread { old.forEach { it.deleteRecursively() } }.start() }
            p.guard = { retry -> downloads.makeWay(); recordings.blocksWatching { main.post(retry) } }
            p.resolveLink = stalkerLinks::resolve
            p.vpns = vpns
            p.web = playerWeb
            p.memory = org.imdtv.iptvtv.player.TrackMemory(db.trackPickDao(), background)
            p.newMpv = { if (org.imdtv.iptvtv.player.LibMpv.available) org.imdtv.iptvtv.player.MpvPlayer(appContext) else null }
            p.drive = { drive }
            p.smbSettings = { smbSettings(kotlinx.coroutines.runBlocking { settings.settings.first() }) } // on the player's loader thread
        }
    }
    /** First access must be on the main thread. */
    val playerManager: PlayerManager by player
    val catchUpHistory by lazy { org.imdtv.iptvtv.data.repo.CatchUpHistory(java.io.File(context.filesDir, "catchup_left.json")) }
    /** First access on the main thread, like the player (first played movie or episode). */
    val watchProgress by lazy { org.imdtv.iptvtv.player.WatchProgress(playerManager, db.progressDao(), background) { providerRepository.reportProgress(it); trakt.watched(it) } }

    /** Catch-up links for [start]–[stop] on [ch], best first (empty = none). M3U uses the channel's catchup-source; Xtream (or an M3U
     *  marked xc) asks in the server's time zone (the TV's when it doesn't say), on the panel's own clock. Its archive is indexed by its
     *  own guide, so when that guide needs an offset (-60: an hour ahead, a UK provider 7 Dec), the programme is asked for at its time
     *  on that guide; otherwise catch-up played the hour before. */
    suspend fun catchUpLinks(prov: ProviderEntity, ch: org.imdtv.iptvtv.data.db.ChannelEntity, start: Long, stop: Long): List<String> {
        if (prov.type == org.imdtv.iptvtv.data.db.ProviderType.M3U) {
            val own = prov.catchUpOffsetMinutes * 60_000L
            org.imdtv.iptvtv.data.source.m3uCatchUpUrl(ch.streamUrl, ch.catchupSource, start + own, stop + own, System.currentTimeMillis())?.let { return listOf(it) }
            if (ch.catchupSource?.substringBefore('|') != "xc") return emptyList()
        }
        val zone = (sourceFor(prov) as? XtreamSource)?.serverTimeZone() ?: java.util.TimeZone.getDefault()
        val shift = (prov.catchUpOffsetMinutes - (db.epgDao().sources(prov.id).firstOrNull { it.origin == org.imdtv.iptvtv.data.db.ORIGIN_PLAYLIST }?.offsetMinutes ?: 0)) * 60_000L
        if (shift != 0L) android.util.Log.i("CatchUp", "on the panel's clock: ${shift / 60_000} min")
        return org.imdtv.iptvtv.data.source.catchUpUrls(ch.streamUrl, start + shift, stop + shift, zone)
    }

    /** #67: keeps the TV home screen's Play Next row up to date; started on first use. */
    val watchNext by lazy { org.imdtv.iptvtv.home.WatchNext(appContext, db, settings.settings, providerRepository.activeProviderId, ::vpnOf).also { it.start(background) } }

    /** Which playlists, and which servers, go through a VPN; null until read. */
    private class VpnUse(val byPlaylist: Map<Long, String>, val byHost: Map<String, String>, val active: String)
    private val vpnUse by lazy {
        kotlinx.coroutines.flow.combine(db.providerDao().observeAll(), providerRepository.activeProviderId) { all, active ->
            // One server with and without a VPN: with.
            VpnUse(all.associate { it.id to it.vpnId }, all.sortedBy { it.vpnId }.flatMap { p -> listOf(p.url, p.backupUrl).mapNotNull { u -> android.net.Uri.parse(u).host?.lowercase()?.let { it to p.vpnId } } }.toMap(), all.firstOrNull { it.id == active }?.vpnId.orEmpty())
        }.stateIn(background, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)
    }
    private fun vpnUse() = vpnUse.value ?: kotlinx.coroutines.runBlocking { vpnUse.first { it != null }!! }
    /** The VPN of playlist [id], empty = none. */
    fun vpnOf(id: Long): String = vpnUse().byPlaylist[id].orEmpty()
    /** The VPN a picture on [host] is fetched through: its playlist's; a server of no playlist (logos, posters) goes by the playlist in use. */
    fun vpnForPicture(host: String): String = vpnUse().let { it.byHost[host.lowercase()] ?: it.active }

    private val castUsed = lazy { org.imdtv.iptvtv.cast.Caster(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main), { vpns.client(it) }, { org.imdtv.iptvtv.data.support.lanAddress() }, appContext.cacheDir) { android.util.Log.i("IptvCast", it) } }
    /** Films and channels on a Chromecast. */
    val caster by castUsed
    val phoneRemote by lazy { org.imdtv.iptvtv.remote.PhoneRemote(appContext) { org.imdtv.iptvtv.data.support.lanAddress() } }
    /** Something plays on a Chromecast through this phone. */
    fun isCasting(): Boolean = castUsed.isInitialized() && caster.now.value?.play.let { it != null && it != org.imdtv.iptvtv.cast.CastPlay.ENDED && it != org.imdtv.iptvtv.cast.CastPlay.FAILED }

    /** The player is showing a provider stream (read from any thread; false before the player exists). */
    fun isWatching(): Boolean = isCasting() && caster.now.value?.item?.source is org.imdtv.iptvtv.cast.CastSource.Web || player.isInitialized() && playerManager.playingUrl.value?.let { !org.imdtv.iptvtv.recording.isRecordingLocation(it) } == true

    /** Anything plays, a saved file too. */
    fun isPlaying(): Boolean = tilesPlaying > 0 || isCasting() || player.isInitialized() && playerManager.playingUrl.value != null
    fun playingNow(): String? = if (player.isInitialized()) playerManager.playingUrl.value else null

    /** Saved files to Google Drive, and what a month does to them. */
    val tidy by lazy { org.imdtv.iptvtv.data.saved.Tidy(org.imdtv.iptvtv.data.saved.SavedPlaces(this, appContext), appContext.getSharedPreferences("saved_files", Context.MODE_PRIVATE), { settings.settings.first() }) }
    fun startTidy() { background.launch { runCatching { org.imdtv.iptvtv.work.TidyWorker.start(appContext, settings.settings.first()) }.onFailure { android.util.Log.e("IptvTidy", "not started", it) } } }
    /** A new choice for Google Drive or After a Month. */
    fun setTidy(f: (org.imdtv.iptvtv.data.settings.AppSettings) -> org.imdtv.iptvtv.data.settings.AppSettings) { background.launch {
        val before = settings.settings.first().whenOld
        settings.update(f)
        if (settings.settings.first().whenOld != before) tidy.chosen()
        startTidy()
    } }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Last known stream limit per playlist (Xtream max_connections), for the player guard. */
    private val limits = java.util.concurrent.ConcurrentHashMap<Long, Int>()
    @Volatile private var activeId: Long? = null

    val recordingScheduler: org.imdtv.iptvtv.recording.RecordingScheduler by lazy {
        org.imdtv.iptvtv.recording.RecordingScheduler(appContext, db.recordingDao(), startNow = { recordings.onStart(it) }) // through the gate, as the alarm would
    }

    val recordings: org.imdtv.iptvtv.recording.RecordingRepository by lazy {
        background.launch {
            db.providerDao().all().forEach { p -> p.maxConnections?.let { limits[p.id] = it } }
            providerRepository.activeProviderId.collect { activeId = it }
        }
        org.imdtv.iptvtv.recording.RecordingRepository(
            db, settings = { settings.settings.first() }, arm = recordingScheduler::arm, disarm = recordingScheduler::cancel,
            limitOf = ::refreshLimit, storedLimit = { limits[it] }, activeProviderId = { activeId },
            startService = { org.imdtv.iptvtv.recording.RecordingService.start(appContext, it) },
            stopService = { org.imdtv.iptvtv.recording.RecordingService.stop(appContext, it) },
            stopPlayer = { main.post { if (player.isInitialized()) playerManager.stop(); if (isCasting()) caster.stop() } },
            watching = ::isWatching, scope = background,
            server = org.imdtv.iptvtv.recording.ServerRecorder(db, { p ->
                p.password?.takeIf { it.isNotBlank() }?.let { org.imdtv.iptvtv.data.source.DispatcharrApi(p.url, it, httpFor(p), json) } }, appContext::getString),
        )
    }

    /** Films and episodes saved to watch without the internet. */
    val downloads: org.imdtv.iptvtv.data.downloads.Downloads by lazy {
        org.imdtv.iptvtv.data.downloads.Downloads(db, iptvHttp, start = { org.imdtv.iptvtv.work.DownloadWorker.start(appContext, settings.settings.first().downloadWifiOnly) },
            folder = { settings.settings.first().let { s ->
                org.imdtv.iptvtv.data.downloads.downloadStore(appContext, s.downloadTo, if (s.recordTo == org.imdtv.iptvtv.recording.RecStorage.USB) org.imdtv.iptvtv.recording.usbDirs(appContext).let { d -> d.firstOrNull { it.path == s.recordUsbPath } ?: d.firstOrNull() } else null)
            } },
            capture = org.imdtv.iptvtv.recording.StreamCapture(iptvHttp, vpns::client), files = org.imdtv.iptvtv.data.downloads.SavedFiles(appContext) { drive },
            link = { p, url ->
                val real = when {
                    url.startsWith(org.imdtv.iptvtv.data.source.STREMIO_PLAY) -> (sourceFor(p) as? org.imdtv.iptvtv.data.source.StremioSource)?.stream(url)
                    org.imdtv.iptvtv.data.source.isStalkerLink(url) -> stalkerLinks.resolve(url)
                    else -> url
                }
                real?.let { org.imdtv.iptvtv.data.source.streamRequest(it, p.userAgent, p.login(), p.vpnId) }
            },
            limit = { refreshLimit(it.id) ?: limits[it.id] },
            inUse = { p, starting -> recordings.running.value.values.count { it.providerId == p.id } + if (starting || isWatching() || tilesPlaying > 0) maxOf(1, tilesPlaying) else 0 })
    }
    /** Downloads' Only on Wi-Fi; what is waiting or running goes by it from now. */
    fun setDownloadWifiOnly(on: Boolean) { background.launch {
        settings.update { it.copy(downloadWifiOnly = on) }
        if (db.downloadDao().next() != null)
            org.imdtv.iptvtv.work.DownloadWorker.start(appContext, on, again = true)
    } }
    /** Settings asks for a check of a playlist's channels; the Live view model does it. */
    val checkAll = kotlinx.coroutines.channels.Channel<Long>(kotlinx.coroutines.channels.Channel.CONFLATED) // a channel: asked for before anyone listens, it waits
    /** Check Movies, asked for from a category. */
    val checkFilms = kotlinx.coroutines.channels.Channel<org.imdtv.iptvtv.player.FilmCheck>(kotlinx.coroutines.channels.Channel.CONFLATED)
    /** Multi-Watch's streams, each on its own player. */
    @Volatile var tilesPlaying = 0

    /** Series and keyword recordings (#219). */
    val recordRules: org.imdtv.iptvtv.recording.RecordRules by lazy {
        val guide = org.imdtv.iptvtv.data.repo.GuideRepository(db, org.imdtv.iptvtv.data.repo.GuideCache(0)) // in the background: nothing to keep
        suspend fun strip(providerId: Long) = settings.settings.first().let {
            org.imdtv.iptvtv.data.catalogue.channelStrip(db.providerDao().get(providerId)?.nameStrip, it.removeNameSymbols, it.capitaliseNames) }
        org.imdtv.iptvtv.recording.RecordRules(db, recordings, recordingOn = { settings.settings.first().recordingOn },
            airings = { r ->
                val cats = r.categories
                // The search takes the soonest first and checks whole words after, so a common word needs a high cap.
                search.guide(r.providerId, strip(r.providerId), r.text, System.currentTimeMillis(), cap = 5_000, blocked = true, keep = { id, cat ->
                    (r.anyChannel || id == r.channelId) && (cats.isEmpty() || cat in cats) })
            },
            programmes = { ch, from, to -> guide.programmes(listOf(ch), from, to)[ch.id].orEmpty() },
            nameOf = { ch -> ch.displayName(strip(ch.providerId)) })
    }

    private class Streams(val at: Long, val limit: Int?, val busy: Int?)
    private val streams = java.util.concurrent.ConcurrentHashMap<Long, Streams>()
    /** Whether [p]'s login can take one stream more than what this device has open. [watching]: the channel playing is its own. A limit that isn't known (M3U) doesn't say no.
     *  [sure]: only when one more would still be free after it, and the limit is known: for what nobody asked for, so Play never finds the login in use. */
    suspend fun streamFree(p: ProviderEntity, watching: Boolean, sure: Boolean = false): Boolean {
        if (tilesPlaying > 0) return false
        val here = recordings.running.value.values.count { it.providerId == p.id } + (if (db.downloadDao().next() != null) 1 else 0) + if (watching) 1 else 0
        val now = android.os.SystemClock.elapsedRealtime()
        val known = streams[p.id]?.takeIf { now - it.at < 10 * 60_000L } ?: run {
            val a = runCatching { (sourceFor(p) as? XtreamSource)?.account() }.getOrNull()
            Streams(now, a?.maxConnections?.takeIf { it > 0 } ?: p.maxConnections, a?.activeConnections).also { streams[p.id] = it }
        }
        val limit = known.limit ?: return !sure || p.type.mediaServer
        return limit >= maxOf(here, known.busy ?: 0) + if (sure) 2 else 1
    }

    /** Xtream: asks the provider for the login's stream limit and keeps it; falls back to the last known one. */
    private suspend fun refreshLimit(providerId: Long): Int? {
        val p = db.providerDao().get(providerId) ?: return null
        val source = sourceFor(p) as? XtreamSource ?: return null
        val fresh = source.maxConnections()
        if (fresh != null && fresh != p.maxConnections) db.providerDao().setMaxConnections(providerId, fresh)
        return (fresh ?: p.maxConnections)?.also { limits[providerId] = it }
    }

    /** Where Save to points now; null = USB chosen but no drive is plugged in. */
    fun recordingStore(s: org.imdtv.iptvtv.data.settings.AppSettings): org.imdtv.iptvtv.recording.RecordingStore? = when (s.recordTo) {
        org.imdtv.iptvtv.recording.RecStorage.INTERNAL -> org.imdtv.iptvtv.recording.FileStore(s.recordTo, org.imdtv.iptvtv.recording.internalDir(appContext))
        org.imdtv.iptvtv.recording.RecStorage.USB -> org.imdtv.iptvtv.recording.usbDirs(appContext)
            .let { dirs -> dirs.firstOrNull { it.path == s.recordUsbPath } ?: dirs.firstOrNull() }
            ?.let { org.imdtv.iptvtv.recording.FileStore(s.recordTo, it) }
        org.imdtv.iptvtv.recording.RecStorage.SMB -> org.imdtv.iptvtv.recording.SmbStore(smbSettings(s))
    }

    /** Removes a recording's file wherever it is (box, USB drive or network share). */
    suspend fun deleteRecordingFile(r: org.imdtv.iptvtv.recording.RecordingEntity) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val loc = r.location ?: return@withContext
        if (loc.startsWith("smb://")) org.imdtv.iptvtv.recording.SmbStore(smbSettings(settings.settings.first())).delete(loc)
        else if (loc.startsWith(org.imdtv.iptvtv.data.saved.DriveFile.PREFIX)) org.imdtv.iptvtv.data.downloads.SavedFiles(appContext) { drive }.delete(loc)
        else { java.io.File(loc).delete(); java.io.File(org.imdtv.iptvtv.recording.infoName(loc)).delete() }
    }

    fun smbSettings(s: org.imdtv.iptvtv.data.settings.AppSettings) =
        org.imdtv.iptvtv.recording.SmbSettings(s.smbServer.trim(), s.smbShare.trim(), s.smbFolder.trim(), s.smbUser.trim(), s.smbPassword)
}

/** At the very start the file can be there one moment and not the next, while it is made: read again rather than close the app. */
private class Patient(private val store: DataStore<Preferences>) : DataStore<Preferences> by store {
    override val data = store.data.retryWhen { e, n -> (e is java.io.IOException && n < 5).also { if (it) kotlinx.coroutines.delay(50 * (n + 1)) } }
}
