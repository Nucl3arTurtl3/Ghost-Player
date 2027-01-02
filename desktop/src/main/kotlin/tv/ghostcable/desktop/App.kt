package tv.ghostcable.desktop

import org.imdtv.iptvtv.data.settings.AppZone
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.imdtv.iptvtv.data.source.FileInfo
import org.imdtv.iptvtv.data.catalogue.Shown
import org.imdtv.iptvtv.data.model.Channel
import org.imdtv.iptvtv.data.model.Episode
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.Movie
import org.imdtv.iptvtv.data.model.MovieDetail
import org.imdtv.iptvtv.data.model.Series
import org.imdtv.iptvtv.data.model.SeriesDetail
import org.imdtv.iptvtv.ui.vod.VersionRow
import org.imdtv.iptvtv.ui.vod.searchRun
import org.imdtv.iptvtv.ui.vod.versionsOf
import java.io.File

enum class Page { LIVE, RADIO, GUIDE, SPORTS, MOVIES, SERIES, RECORDINGS, SETTINGS }

/** What's on the player: a channel, a film, an episode, a recording or a programme from a channel's [past]. */
data class Playing(val title: String, val channel: Channel? = null, val place: String? = null, val next: (() -> Unit)? = null, val past: Past? = null,
                   /** What follows, by name. */ val nextTitle: String? = null, /** The show an episode is of. */ val show: String? = null,
                   /** What sound, subtitles and quality are remembered by; the same for a show's every episode. */ val tracks: String? = null, val mark: String? = null,
                   /** For its skip times; null = none to look for. */ val named: Named? = null)
/** Catch-up: [programme] of [channel], asked for from [from] ms into it. */
data class Past(val channel: Channel, val programme: Programme, val from: Long)

/** One line of the quality pop-up. */
data class Choice(val label: String, val start: () -> Unit)
data class QualityAsk(val title: String, val poster: String?, val choices: List<Choice>)

const val FAVOURITES = "\u0001favourites"
const val ALL = "\u0001all"
const val CONTINUE = "\u0001continue"

/** The app's state. Everything here is read and written on the UI thread; slow work goes to IO. */
class App(private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main), dir: File = dataDir) : Synced {
    private val file = ConfigFile(File(dir, "config.json"))
    private val playlistsDir = File(dir, "playlists").apply { mkdirs() }
    override var config by mutableStateOf(file.read()); private set
    val player = Player(config.volume, config.hardware, night = config.night).also { it.keepPicture = config.keepPicture }

    var page by mutableStateOf(Page.LIVE)
    var library by mutableStateOf<Library?>(null); private set
    /** What the playlist shows: [whole] without what was hidden. */
    var catalogue by mutableStateOf<Catalogue?>(null); private set
    var whole by mutableStateOf<Catalogue?>(null); private set
    /** The editor of what Live TV shows is up. */
    var hiding by mutableStateOf(false)
    /** The File Info window: of which title, what is known, and whether the file itself is still being read. */
    class FileShown(val title: String, val info: FileInfo?, val reading: Boolean)
    var fileInfo by mutableStateOf<FileShown?>(null); private set
    private var fileJob: Job? = null
    /** What the provider says first; the file is opened only when that isn't enough. */
    fun showFile(title: String, said: FileInfo?, seconds: Int?, url: String?) {
        val known = (said ?: FileInfo()).let { it.copy(seconds = it.seconds ?: seconds?.takeIf { s -> s > 0 }) }; val lib = library
        val can = url != null && lib != null && !known.enough
        fileJob?.cancel(); fileInfo = FileShown(title, known, can)
        if (can) fileJob = scope.launch {
            // An account for one stream keeps it for what is playing or recording.
            val busy = (playing != null || casting || recorder.running.isNotEmpty()) && (lib!!.maxStreams() ?: 2) < 2
            val got = if (busy) null else try { player.read(lib!!.stream(url!!)) } catch (e: CancellationException) { throw e } catch (e: Exception) { log("File info: ${e.javaClass.simpleName}"); null }
            fileInfo = FileShown(title, known.or(got), false); if (url != null && got != null) stats[url] = known.or(got)
        }
    }
    /** The row above Play, by link. The file is only opened by itself when the login has streams to spare: Play must never find it in use. */
    val stats = androidx.compose.runtime.mutableStateMapOf<String, FileInfo>()
    private var statsJob: Job? = null
    private fun loadStats(m: Movie, d: org.imdtv.iptvtv.data.model.MovieDetail?) {
        val url = m.streamUrl ?: return; val lib = library ?: return
        val said = (d?.file ?: FileInfo(height = d?.height)).let { it.copy(seconds = it.seconds ?: d?.durationSecs?.takeIf { s -> s > 0 }) }.or(stats[url]); stats[url] = said
        statsJob?.cancel(); statsJob = scope.launch {
            if (said.enough && said.bytes != null) return@launch
            delay(700)
            val here = recorder.running.size + (if (playing != null) 1 else 0) + if (casting) 1 else 0
            if (minOf((limit ?: 0) - here, lib.freeStreams() ?: 0) < 2) return@launch
            val got = try { player.read(lib.stream(url)) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (got != null) stats[url] = said.or(got.copy(bytes = got.bytes ?: 0))
        }
    }
    fun closeFile() { fileJob?.cancel(); fileInfo = null }
    var guide by mutableStateOf<Guide?>(null); private set
    /** What's loading, for the screen; null = nothing. */
    var step by mutableStateOf<String?>(null); private set
    var guideLoading by mutableStateOf(false); private set
    var problem by mutableStateOf<String?>(null)
    /** Adding a playlist (null = not), or changing one. */
    var editing by mutableStateOf<Playlist?>(null)
    var adding by mutableStateOf(false)
    var newVersion by mutableStateOf<NewVersion?>(null); private set
    /** A short message at the bottom of the window; it goes by itself. */
    var notice by mutableStateOf<String?>(null); private set
    /** The window was closed while something records or is about to: asked first. */
    var closing by mutableStateOf(false)
    /** How many streams the playlist's login allows at once; null = unknown. */
    var limit: Int? = null; private set

    var playing by mutableStateOf<Playing?>(null); private set
    /** The player fills the window (else it's the small one on Live TV). */
    var theatre by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var ask by mutableStateOf<QualityAsk?>(null)

    var liveCategory by mutableStateOf(ALL)
    var radioCategory by mutableStateOf(ALL)
    /** The next episode's window was sent away for this one. */
    var noNext by mutableStateOf(false)
    /** When the sleep timer stops the player; null = off. */
    var sleepAt by mutableStateOf<Long?>(null); private set
    /** Channels being tried one by one, for their marks: how far, of how many. */
    var checking by mutableStateOf<Pair<Int, Int>?>(null); private set
    private var check: Job? = null
    private var fitted: Playing? = null
    var movieCategory by mutableStateOf(ALL)
    var seriesCategory by mutableStateOf(ALL)
    var movie by mutableStateOf<Movie?>(null); private set
    var movieDetail by mutableStateOf<MovieDetail?>(null); private set
    var show by mutableStateOf<Series?>(null); private set
    var showDetail by mutableStateOf<SeriesDetail?>(null); private set
    var detailProblem by mutableStateOf<String?>(null); private set

    private var loading: Job? = null
    private var guiding: Job? = null
    private var detailing: Job? = null

    val recorder = Recorder(scope, providerHttp, Net::client, { config.recordings }, { f -> set { it.copy(recordings = f(it.recordings)) } }, ::recordFolder, ::recordRequest, { d -> scope.launch { runCatching { drive.deleteSync(d.substringBefore('/')) }.onFailure { log("Google Drive: not deleted: $it") } } })
    val saved = SavedFiles(this)
    val sync = Sync(this, scope)
    /** A sign-in to Google that waits for its code; [signInGone] counts the times it was sent away. */
    var signIn by mutableStateOf<org.imdtv.iptvtv.data.addons.DeviceCode?>(null); var signInGone by mutableStateOf(0)
    override fun ui(f: () -> Unit) { scope.launch { f() } }
    val sports = SportsHub(this, scope, File(dir, "sports"))
    val tmdb = Tmdb(this)
    val skips = Skips(this, scope)
    val choose = Choose(this, scope)
    val multi = MultiWatch(this, scope)
    val caster = org.imdtv.iptvtv.cast.Caster(scope, Net::client, ::lan, File(dir, "cast")) { log(it) }
    val casting: Boolean get() = caster.now.value?.let { it.play != org.imdtv.iptvtv.cast.CastPlay.FAILED && it.play != org.imdtv.iptvtv.cast.CastPlay.ENDED } == true
    /** The list of Chromecasts is up. */
    var choosingCast by mutableStateOf(false)
    val remote = PhoneRemote(this)
    /** The VPN window of the playlist being added or changed is up. */
    var choosingVpn by mutableStateOf<VpnChoice?>(null)
    /** "Who's watching?" is up. */
    var who by mutableStateOf(config.asksWho()); private set

    init {
        AppZone.apply(config.timeZone)
        Net.dns = dnsChoice(config); Net.playlists(config.playlists.map { it.opened() })
        recorder.recover()
        scope.launch { while (true) { delay(500); skips.follow(); follow() } }
        scope.launch { saved.run() }; scope.launch { sync.run() }
        scope.launch { while (true) { remote.follow(); delay(5_000) } }
        scope.launch { while (true) { recorder.tick(); multi.makeRoom(); Awake.keep(recorder.running.isNotEmpty() || casting,  player.state == PlayState.PLAYING || multi.tiles.any { it.player.state == PlayState.PLAYING }); tidy(); delay(5_000) } }
        config.active?.let { id -> config.playlists.find { it.id == id } }?.let { open(it.opened()) }
        scope.launch { while (true) { delay(10_000); keepPlace() } }
        scope.launch { runCatching { newVersion = newerVersion() }.onFailure { log("Version check: $it") } }
    }

    override fun set(f: (Config) -> Config) { config = f(config); val c = config; scope.launch(Dispatchers.IO) { runCatching { file.write(c) }.onFailure { log("Settings not saved: $it") } } }

    // Profiles

    var pin by mutableStateOf<PinAsk?>(null)
    fun askWho() { stop(); closeDetail(); choose.close(); who = true }
    /** [p] is watching from now on; its PIN, if it has one, was asked for. */
    fun watching(p: Profile) { if (p.id != config.profile) { stop(); closeDetail(); choose.close(); sports.open(null); set { it.switchedTo(p.id) }; if (liveCategory == FAVOURITES) liveCategory = ALL }; who = false }

    fun timeZone(id: String) { AppZone.apply(id); set { it.copy(timeZone = id) } }

    private fun dnsChoice(c: Config) = org.imdtv.iptvtv.data.settings.DnsChoice.entries.find { it.name == c.dns } ?: org.imdtv.iptvtv.data.settings.DnsChoice.AUTO
    fun lookup(d: org.imdtv.iptvtv.data.settings.DnsChoice) { set { it.copy(dns = d.name) }; Net.dns = d }

    /** Twice a second, beside what plays: its remembered sound and subtitles, its quality mark, and the sleep timer. */
    private fun follow() {
        sleepAt?.let { if (System.currentTimeMillis() >= it) { sleepAt = null; stop(); say("The sleep timer stopped the player.") } }
        val on = playing ?: return
        if (player.state != PlayState.PLAYING) return
        if (fitted !== on && player.audio.isNotEmpty()) {
            fitted = on
            on.tracks?.let { config.tracks[it] }?.let { t ->
                player.audio.find { it.name == t.audio }?.let { if (it.id != player.audioNow) player.chooseAudio(it.id) }
                if (t.off) player.chooseSubtitle(-1) else player.subtitles.find { it.name == t.subtitle }?.let { player.chooseSubtitle(it.id) }
            }
        }
        val k = on.mark; if (k != null && checking == null && player.lines > 0) mark(k, markOf(player.lines))
    }
    private fun mark(key: String, m: String) { if (config.marks[key] != m) set { it.copy(marks = it.marks + (key to m)) } }
    fun markOf(c: Channel): String? = if (config.showMarks) config.marks[key("live", c.remoteId)] else null
    /** What was seen when it played, else what its name says. */
    fun markOf(m: Movie): String? = if (config.showMarks) config.marks[key("movie", m.remoteId)] ?: nameMark(m.name) else null
    fun markOf(s: Series): String? = if (config.showMarks) config.marks[key("series", s.remoteId)] else null

    fun chooseAudio(t: Track) { player.chooseAudio(t.id); remember { it.copy(audio = t.name) } }
    fun chooseSubtitle(t: Track?) { player.chooseSubtitle(t?.id ?: -1); remember { it.copy(subtitle = t?.name, off = t == null) } }
    private fun remember(f: (Tracks) -> Tracks) { val k = playing?.tracks ?: return
        set { c -> c.copy(tracks = (c.tracks + (k to f(c.tracks[k] ?: Tracks()))).let { m -> if (m.size > 500) m.entries.drop(m.size - 500).associate { it.toPair() } else m }) } }

    fun sleepIn(minutes: Int?) { sleepAt = minutes?.let { System.currentTimeMillis() + it * 60_000L }; say(if (minutes == null) "Sleep timer off" else "The player stops in $minutes minutes") }

    /** Opens [l] one after another without sound, and marks each by its picture. The playlist's streams are used one at a time. */
    fun checkChannels(l: List<Channel>) {
        val todo = l.filter { !isDivider(it) && it.drm == null && !isStation(it) }; if (todo.isEmpty()) return
        val lib = library ?: return
        if (config.recordings.any { it.state == RecState.RUNNING }) return say("Something is recording. Check the channels when it's done.")
        stopCheck(); stop(); checking = 0 to todo.size; loud = !player.muted; if (loud) player.mute()
        check = scope.launch {
            for ((i, c) in todo.withIndex()) {
                checking = i to todo.size; playing = Playing(c.name, channel = c)
                val f = player.frames; player.play(lib.stream(c.streamUrl), live = true)
                var waited = 0; while (waited < 12_000 && player.state != PlayState.FAILED && !(player.frames > f + 8 && player.lines > 0)) { delay(200); waited += 200 }
                val seen = player.frames > f + 8 && player.lines > 0
                // Channels often start on a black picture: looked at again a moment later.
                if (seen && player.isBlack()) delay(3_000)
                mark(key("live", c.remoteId), if (!seen) "OFF" else if (player.isBlack()) "BLACK" else markOf(player.lines))
            }
            stopCheck(); say("All channels checked")
        }
    }
    private var loud = false
    fun stopCheck() { if (checking == null) return; checking = null; check?.cancel(); check = null; player.stop(); playing = null; if (loud && player.muted) player.mute() }

    // Playlists

    /** Loads [p] and only then saves it, so a wrong login never replaces a working one. */
    fun add(p: Playlist) = open(p, save = true)
    fun choose(id: String) { config.playlists.find { it.id == id }?.let { open(it.opened()); set { c -> c.copy(active = id) } } }
    fun refresh() { library?.let { open(it.playlist, fresh = true) } }

    private fun open(p: Playlist, save: Boolean = false, fresh: Boolean = false) {
        loading?.cancel(); problem = null; stopCheck()
        Net.playlists(config.playlists.filter { it.id != p.id }.map { it.opened() } + p)
        val lib = Library(p, config.hls, playlistsDir)
        loading = scope.launch {
            step = "Opening ${p.name}…"
            try {
                val old = if (save || fresh) null else withContext(Dispatchers.IO) { lib.saved() }
                if (old != null) { show(lib, old, false); step = null }
                // The provider's list is asked again once a day.
                if (old == null || System.currentTimeMillis() - old.loadedAt > 24 * 3_600_000L) {
                    var new = lib.load { s -> scope.launch { if (step != null) step = s } }
                    // A cut-short answer mustn't empty the lists; pressing Refresh takes it as it is.
                    if (old != null && isCutShort(old, new)) { log("The new list is much shorter: the last one stays"); new = old }
                    if (save) set { c -> c.copy(playlists = c.playlists.filter { it.id != p.id } + p.saved(), active = p.id) }
                    adding = false; editing = null
                    show(lib, new, save || fresh)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                log("Playlist failed: ${e.javaClass.simpleName}")
                if (save || catalogue == null || fresh) problem = plainError(e)
                Net.playlists(config.playlists.map { it.opened() })
            } finally { step = null }
        }
    }

    private fun show(lib: Library, c: Catalogue, freshGuide: Boolean) {
        if (library?.playlist?.id != lib.playlist.id) { stop(); guide = null; liveCategory = ALL; radioCategory = ALL; movieCategory = ALL; seriesCategory = ALL; closeDetail() }
        library = lib; whole = c; Net.pictures = lib.playlist.vpn; sift(); limit = null
        scope.launch { val n = lib.maxStreams(); if (library === lib) limit = n }
        guiding?.cancel(); guiding = scope.launch {
            guideLoading = true
            try { guide = lib.guide(c, freshGuide) } catch (e: CancellationException) { throw e } catch (e: Exception) { log("Guide failed: $e") } finally { guideLoading = false }
        }
    }

    /** What was copied from the TV or phone: [gone] playlists are no longer there, [active] is the one in use there. What plays goes on. */
    override fun followedTo(c: Config, gone: Set<String>, active: Int?) {
        val was = library?.playlist; gone.forEach(::remove)
        set { now -> c.copy(playlists = c.playlists.filter { it.id !in gone }, places = now.places, active = now.active) }
        val use = config.playlists.find { it.id == was?.id } ?: active?.let(config.playlists::getOrNull) ?: config.playlists.firstOrNull() ?: return
        // Only what really changed is loaded again.
        if (was?.id != use.id || was != use.opened()) { adding = false; choose(use.id) } else { Net.playlists(config.playlists.map { it.opened() }); sift() }
    }

    // What Live TV shows

    private fun sift() { val c = whole ?: return; val now = visible(c, library?.playlist?.id.orEmpty(), config.hidden); catalogue = now; stations = stationsOf(now); if (now.liveCategories.none { it.remoteId == liveCategory } && !liveCategory.startsWith("\u0001")) liveCategory = ALL }
    fun isShown(category: String?) = key("cat", category.orEmpty()) !in config.hidden
    /** [category]'s channels hidden one by one. */
    fun shown(category: String?): Shown<String> = Shown(isShown(category), whole?.channels.orEmpty().filter { it.categoryRemoteId == category && key("live", it.remoteId) in config.hidden }.map { it.remoteId }.toSet())
    fun showCategories(ids: List<String?>, on: Boolean) { val k = ids.map { key("cat", it.orEmpty()) }.toSet(); set { it.copy(hidden = if (on) it.hidden - k else it.hidden + k) }; sift() }
    fun tap(c: Channel) = show(c.categoryRemoteId) { s, all -> s.tapped(c.remoteId, all) }
    fun showChannels(category: String?, on: Boolean) = show(category) { _, all -> Shown(true, if (on) emptySet() else all.toSet()) }
    private fun show(category: String?, f: (Shown<String>, List<String>) -> Shown<String>) {
        val all = whole?.channels.orEmpty().filter { it.categoryRemoteId == category }.map { it.remoteId }; val s = f(shown(category), all)
        set { c -> c.copy(hidden = c.hidden - key("cat", category.orEmpty()) - all.map { key("live", it) }.toSet() + s.hidden.map { key("live", it) }) }; sift()
    }

    fun remove(id: String) {
        config.playlists.find { it.id == id }?.let { Library(it.opened(), false, playlistsDir).forget() }
        fun <V> Map<String, V>.without() = filterKeys { !it.startsWith("$id/") }
        set { c -> c.copy(hidden = c.hidden.filterNot { it.startsWith("$id/") }.toSet(), marks = c.marks.without(), tracks = c.tracks.without(), multi = c.multi - id, playlists = c.playlists.filter { it.id != id }, active = c.active.takeIf { it != id }, favourites = c.favourites.filterNot { it.startsWith("$id/") }.toSet(),
            recordings = c.recordings.filterNot { it.playlist == id && it.state == RecState.PLANNED },
            places = c.places.without(), lastChannel = c.lastChannel - id, profiles = c.profiles.map { it.copy(own = it.own.without(id)) }) }
        if (library?.playlist?.id == id) { loading?.cancel(); guiding?.cancel(); stop(); library = null; catalogue = null; whole = null; guide = null; config.playlists.firstOrNull()?.let { choose(it.id) } }
    }

    private fun key(kind: String, id: String) = "${library?.playlist?.id}/$kind/$id"

    // Live TV

    /** The playlist's radio stations: by its own mark, or in a category that is plainly radio. */
    var stations by mutableStateOf<Set<String>>(emptySet()); private set
    private fun stationsOf(c: Catalogue): Set<String> {
        val cats = c.liveCategories.filter { org.imdtv.iptvtv.data.catalogue.RadioMarks.isCategory(it.name) }.map { it.remoteId }.toSet()
        return c.channels.filter { (it.radio || it.categoryRemoteId in cats) && !isDivider(it) }.map { it.remoteId }.toSet()
    }
    fun isStation(c: Channel) = c.remoteId in stations
    val radioOn: Channel? get() = playing?.channel?.takeIf(::isStation)
    fun stationsIn(category: String): List<Channel> = channelsIn(category).filter(::isStation)

    fun isFavourite(m: Movie) = key("movie", m.remoteId) in config.favourites
    fun isFavourite(s: Series) = key("series", s.remoteId) in config.favourites
    fun favourite(m: Movie) = flip(key("movie", m.remoteId))
    fun favourite(s: Series) = flip(key("series", s.remoteId))
    private fun flip(k: String) = set { it.copy(favourites = if (k in it.favourites) it.favourites - k else it.favourites + k) }
    /** Begun and not finished, the last watched first. */
    fun moviesBegun(): List<Movie> { val p = key("movie", ""); val at = config.places.filter { it.key.startsWith(p) && !seen(it.value) }
        return catalogue?.movies.orEmpty().filter { p + it.remoteId in at }.sortedByDescending { at.getValue(p + it.remoteId).seen } }
    fun showsBegun(): List<Series> { val p = key("episode", ""); val at = config.places.filter { it.key.startsWith(p) && it.value.show != null }.values.groupBy { it.show!! }.mapValues { (_, l) -> l.maxOf { it.seen } }
        return catalogue?.series.orEmpty().filter { it.remoteId in at }.sortedByDescending { at.getValue(it.remoteId) } }

    /** Begun or finished, for Help Me Choose. */
    fun watched(kind: Kind): Set<String> = if (kind == Kind.MOVIE) key("movie", "").let { p -> config.places.keys.filter { it.startsWith(p) }.map { it.removePrefix(p) }.toSet() }
        else key("episode", "").let { p -> config.places.filter { it.key.startsWith(p) }.mapNotNull { it.value.show }.toSet() }
    fun open(p: Pick) { if (p.kind == Kind.MOVIE) catalogue?.movies?.find { it.remoteId == p.id }?.let { page = Page.MOVIES; open(it) } else catalogue?.series?.find { it.remoteId == p.id }?.let { page = Page.SERIES; open(it) } }

    fun isFavourite(c: Channel) = key("live", c.remoteId) in config.favourites
    fun favourite(c: Channel) = flip(key("live", c.remoteId))
    fun channelsIn(category: String): List<Channel> = catalogue?.channels.orEmpty().let { l -> when (category) { ALL -> l; FAVOURITES -> l.filter(::isFavourite); else -> l.filter { it.categoryRemoteId == category } } }

    fun watch(c: Channel, asked: Boolean = false) {
        val station = isStation(c); val full = asked && !station; stopCheck()
        if (playing?.channel?.remoteId == c.remoteId && player.state != PlayState.FAILED) { theatre = theatre || full; return }
        val lib = library ?: return
        keepPlace(); playing = Playing(c.name, channel = c, tracks = key("live", c.remoteId), mark = key("live", c.remoteId).takeIf { !station }); if (full) theatre = true
        if (c.drm != null) { player.stop(); problem = "${c.name} is copy-protected, which the computer app can't play yet."; playing = null; return }
        set { it.copy(lastChannel = it.lastChannel + (lib.playlist.id to c.remoteId)) }
        player.play(lib.stream(c.streamUrl), live = true)
    }
    /** [p] from [c]'s past, or one still on from its start. */
    fun watchPast(c: Channel, p: Programme, from: Long = 0) {
        val lib = library ?: return; stopCheck()
        keepPlace(); val now = Playing("${p.title} · ${c.name}", past = Past(c, p, from)); playing = now; theatre = true; player.stop()
        scope.launch {
            // Servers cut the past to the minute.
            val start = p.start + from / 60_000 * 60_000
            val links = try { lib.past(c, start, p.stop) } catch (e: CancellationException) { throw e } catch (e: Exception) { log("Catch-up: $e"); emptyList() }
            if (playing !== now) return@launch
            if (links.isEmpty()) { stop(); say("${c.name} has no catch-up for this programme."); return@launch }
            player.play(lib.stream(links.first()), live = false, others = links.drop(1).map(lib::stream))
        }
    }
    /** The place and length to show: a past programme's own, as its stream doesn't know them. */
    val position: Long get() = playing?.past?.let { it.from / 60_000 * 60_000 + player.position } ?: player.position
    val length: Long get() = playing?.past?.let { it.programme.stop - it.programme.start } ?: player.length
    fun seek(ms: Long) {
        val past = playing?.past ?: return player.seek(ms)
        val to = ms.coerceIn(0, (minOf(past.programme.stop, System.currentTimeMillis()) - past.programme.start - 60_000).coerceAtLeast(0))
        // Asked for by the minute: ten seconds on or back would land on the same one.
        val by = to - position; watchPast(past.channel, past.programme, if (by in 0..59_999) position + 60_000 else if (by in -59_999..0) (position - 60_000).coerceAtLeast(0) else to)
    }
    /** What the arrows and buttons jump: the least a past programme can. */
    val jump: Long get() = if (playing?.past != null) 60_000 else 10_000

    // Recordings

    fun wrong(s: String) { problem = s }
    override fun say(text: String) { notice = text; scope.launch { delay(6_000); if (notice == text) notice = null } }
    fun recordFolder(): File = config.recordTo?.let(::File) ?: File(System.getProperty("user.home"), "Videos" + File.separator + "Ghost Cable TV")
    private fun recordRequest(r: Recording, link: String): org.imdtv.iptvtv.data.source.StreamRequest {
        val p = config.playlists.find { it.id == r.playlist }?.opened()
        return org.imdtv.iptvtv.data.source.streamRequest(link, null, p?.takeIf { it.type == PlaylistType.XTREAM }?.let { org.imdtv.iptvtv.data.security.Login(it.user, it.password) }, p?.vpn.orEmpty())
    }
    /** The planned or running recording of [c] over [start]–[stop]. */
    fun recording(c: Channel, start: Long, stop: Long): Recording? = config.recordings.find { r ->
        r.channelId == c.remoteId && r.playlist == library?.playlist?.id && (r.state == RecState.PLANNED || r.state == RecState.RUNNING) && !r.past && r.start < stop && r.stop > start + 5 * 60_000 }
    /** Records [title] on [c]: a minute early and 3 late, as channels run over. One that's over comes from catch-up. */
    fun record(c: Channel, title: String, start: Long, stop: Long, picture: String? = c.logo) {
        val lib = library ?: return; val now = System.currentTimeMillis()
        if (c.drm != null) return say("${c.name} is copy-protected and can't be recorded.")
        val r = Recording(Recorder.newId(), lib.playlist.id, c.remoteId, c.name, picture, title, start, stop, emptyList())
        if (stop <= now) { scope.launch {
            val links = try { lib.past(c, start, stop) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            if (links.isEmpty()) return@launch say("${c.name} has no catch-up for this programme.")
            set { it.copy(recordings = it.recordings + r.copy(links = links.map(Vault::lock), past = true)) }; recorder.tick(); say("Saving $title. It's under Recordings.")
        }; return }
        recording(c, start, stop)?.let { return say("Already set to record.") }
        set { it.copy(recordings = it.recordings + r.copy(start = maxOf(start - 60_000, now), stop = stop + 3 * 60_000, links = listOf(Vault.lock(c.streamUrl)))) }; recorder.tick()
        say(if (limit == 1) "$title will record. Your playlist allows one stream at a time, so don't watch another channel then." else if (start <= now) "Recording $title" else "$title will record. Keep the app open and the computer on.")
    }
    /** The record button on a channel: starts what's on now (2 hours without a guide), or stops it. */
    fun recordNow(c: Channel) {
        val now = System.currentTimeMillis()
        config.recordings.find { it.channelId == c.remoteId && it.playlist == library?.playlist?.id && it.state == RecState.RUNNING && !it.past }?.let { recorder.stop(it.id); return say("Recording saved") }
        val p = guide?.at(c, now); record(c, p?.title ?: c.name, now, p?.stop ?: (now + 2 * 3_600_000L))
    }
    fun isRecording(c: Channel) = config.recordings.any { it.channelId == c.remoteId && it.playlist == library?.playlist?.id && it.state == RecState.RUNNING && !it.past }
    fun play(r: Recording) {
        val from = r.source() ?: return say(if (r.drive != null) "It's in Google Drive. Connect that in Settings first." else "The file isn't there any more.")
        val k = "rec/${r.id}"; val at = config.places[k]?.takeIf { !seen(it) }?.at ?: 0
        keepPlace(); playing = Playing(r.title, place = k); theatre = true
        player.play(from, live = false, from = at) { keepPlace(ended = true) }
    }
    fun shrinkOld(days: Int) { set { it.copy(shrinkAfter = days, shrinkFrom = System.currentTimeMillis() + 86_400_000L) }; if (days > 0) scope.launch { Shrink.fetch(::ui) } }
    fun deleteOld(days: Int) = set { it.copy(deleteOldAfter = days, deleteOldFrom = System.currentTimeMillis() + 86_400_000L) }
    /** Old recordings go, but never the one being watched. */
    fun tidy() {
        if (config.leftovers.isNotEmpty()) { val still = config.leftovers.filter { File(it).let { f -> f.exists() && !f.delete() } }.toSet(); if (still != config.leftovers) set { it.copy(leftovers = still) } }
        if (config.deleteOldAfter == 0 || System.currentTimeMillis() < config.deleteOldFrom) return
        recorder.old(config.deleteOldAfter).filter { playing?.place != "rec/${it.id}" }.forEach { recorder.delete(it.id) }
    }
    /** True: nothing would be lost, so close. Else the question is up. */
    fun mayClose(): Boolean {
        val soon = System.currentTimeMillis() + 12 * 3_600_000L
        closing = casting || config.recordings.any { it.state == RecState.RUNNING || it.state == RecState.PLANNED && it.start < soon }
        return !closing
    }

    /** The channel [by] places away in the list on screen. */
    fun zap(by: Int) {
        val now = playing?.channel ?: return
        val l = (if (isStation(now)) stationsIn(radioCategory) else channelsIn(liveCategory).filter { !isDivider(it) && !isStation(it) }).ifEmpty { return }
        val i = l.indexOfFirst { it.remoteId == now.remoteId }
        watch(l[if (i < 0) 0 else (i + by).mod(l.size)])
    }

    // Movies and series

    fun open(m: Movie) {
        movie = m; movieDetail = null; detailProblem = null
        detailing?.cancel(); detailing = scope.launch { val d = detail { library!!.movie(m.remoteId) }; movieDetail = d; loadStats(m, d) }
    }
    fun open(s: Series) {
        show = s; showDetail = null; detailProblem = null
        detailing?.cancel(); detailing = scope.launch { showDetail = detail { library!!.series(s.remoteId) } }
    }
    private suspend fun <T> detail(f: suspend () -> T): T? = try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { log("Details failed: $e"); detailProblem = plainError(e); null }
    fun closeDetail() { closeFile(); statsJob?.cancel(); detailing?.cancel(); movie = null; show = null; movieDetail = null; showDetail = null; detailProblem = null }

    fun place(kind: Kind, id: String): Place? = config.places[key(if (kind == Kind.MOVIE) "movie" else "episode", id)]
    /** Watched to the end, or near it. */
    fun seen(p: Place?) = p != null && p.length > 0 && p.at > p.length * 95 / 100

    /** Asks which quality first when the playlist has this film in several. */
    fun start(m: Movie, resume: Boolean) {
        val key = key("movie", m.remoteId); val at = if (resume) config.places[key]?.at ?: 0 else 0
        fun go(v: Movie) { val url = v.streamUrl; if (url == null) detailProblem = "The playlist has no link for this movie." else run(Playing(v.name, place = key, tracks = key, mark = key("movie", v.remoteId),
            named = Named(false, m.name, m.year) { (movieDetail?.takeIf { movie?.remoteId == m.remoteId } ?: library?.movie(m.remoteId))?.tmdbId }), url, at) }
        if (!config.askQuality) return go(m)
        scope.launch {
            val c = catalogue ?: return@launch
            val versions = withContext(Dispatchers.Default) {
                val run = searchRun(m.name); val cats = c.movieCategories.associate { it.remoteId to it.name }
                val near = c.movies.filter { it.remoteId == m.remoteId || it.name.contains(run, true) }
                fun row(i: Int) = VersionRow(i.toLong(), near[i].name, near[i].year, i.toLong())
                val me = near.indexOfFirst { it.remoteId == m.remoteId }; if (me < 0) return@withContext emptyList()
                versionsOf(row(me), near.indices.map(::row)) { i -> i?.let { cats[near[it.toInt()].categoryRemoteId] } }.map { (r, n) -> near[r.id.toInt()] to choiceName(n) }
            }
            if (movie?.remoteId != m.remoteId) return@launch
            if (versions.size < 2) go(m) else ask = QualityAsk(m.name, m.poster, versions.map { (v, label) -> Choice(label) { ask = null; go(v) } })
        }
    }

    fun start(s: Series, all: List<Episode>, e: Episode, resume: Boolean) {
        val key = key("episode", e.remoteId); val at = if (resume) config.places[key]?.takeIf { !seen(it) }?.at ?: 0 else 0
        val following = all.getOrNull(all.indexOfFirst { it.remoteId == e.remoteId } + 1)
        val tmdbId = showDetail?.takeIf { show?.remoteId == s.remoteId }?.tmdbId
        run(Playing("${s.name} · S${e.season} E${e.number}", place = key, next = following?.let { n -> { start(s, all, n, true) } }, nextTitle = following?.let { "S${it.season} E${it.number} · ${it.title}" }, show = s.remoteId, tracks = key("series", s.remoteId), mark = key("series", s.remoteId),
            named = Named(true, s.name, s.year, e.season, e.number) { tmdbId }), e.streamUrl, at)
    }

    private fun run(p: Playing, url: String, at: Long) {
        statsJob?.cancel(); fileJob?.cancel()
        val lib = library ?: return; stopCheck()
        keepPlace(); playing = p; theatre = true; noNext = false
        player.play(lib.stream(url), live = false, from = at) { keepPlace(ended = true); if (!noNext) p.next?.invoke() }
    }

    /** Remembers where the film or episode is, for Resume. */
    fun keepPlace(ended: Boolean = false) {
        val k = playing?.place ?: return; val len = player.length
        if (len < 60_000 || (!ended && (player.position < 20_000 || player.state !in setOf(PlayState.PLAYING, PlayState.PAUSED)))) return
        val p = Place(if (ended) len else player.position, len, System.currentTimeMillis(), playing?.show)
        // The newest 500 are kept.
        set { c -> c.copy(places = (c.places + (k to p)).let { m -> if (m.size > 500) m.entries.sortedByDescending { it.value.seen }.take(500).associate { it.toPair() } else m }) }
    }

    fun stop() { multi.close(); if (checking != null) return stopCheck(); if (playing?.place?.startsWith("rec/") == false) sync.watched(); keepPlace(); player.stop(); playing = null; theatre = false; fullscreen = false }
    /** Leaves the big player: a channel plays on in the small one, a film stops. */
    fun leaveTheatre() { fullscreen = false; if (playing?.channel != null && (page == Page.LIVE || radioOn != null)) theatre = false else stop() }
    fun nightMode(on: Boolean) { set { it.copy(night = on) }; player.nightMode(on); multi.tiles.forEach { it.player.nightMode(on) } }
    fun volume(v: Int) { player.changeVolume(v); multi.level(player.volume); set { it.copy(volume = player.volume) } }

    fun close() { multi.close(); keepPlace(); if (playing?.place != null && sync.followed != null) runBlocking { withTimeoutOrNull(2_500) { sync.tell() } }; caster.stop(); remote.close(); recorder.close(); Awake.keep(false, false); runCatching { file.write(config) }; player.close() }
}

/** [c] without the live categories and channels in [hidden]. */
fun visible(c: Catalogue, playlist: String, hidden: Set<String>): Catalogue {
    val p = "$playlist/"; if (hidden.none { it.startsWith(p) }) return c
    val cats = hidden.filter { it.startsWith("${p}cat/") }.map { it.removePrefix("${p}cat/") }.toSet(); val one = hidden.filter { it.startsWith("${p}live/") }.map { it.removePrefix("${p}live/") }.toSet()
    return Catalogue(c.liveCategories.filter { it.remoteId !in cats }, c.channels.filter { it.categoryRemoteId.orEmpty() !in cats && it.remoteId !in one }, c.movieCategories, c.movies, c.seriesCategories, c.series, c.epgUrls, c.loadedAt)
}

/** Rows such as "#### SPORTS ####" that playlists use as headings. */
fun isDivider(c: Channel) = c.name.trimStart().startsWith('#')

private fun choiceName(n: org.imdtv.iptvtv.ui.vod.VersionName) = listOfNotNull(n.quality.label, n.language).joinToString(" · ").ifEmpty { "Other version" }

fun plainError(e: Throwable): String = when (e) {
    is org.imdtv.iptvtv.data.vpn.VpnException -> said(e)!!
    is java.net.UnknownHostException -> "Can't find that server. Check the address and your internet connection."
    is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException -> "The server isn't answering. Check the address and port, or try again later."
    is IllegalArgumentException -> if (e is kotlinx.serialization.SerializationException) "The server's answer wasn't understood. Check that the address is right." else "That address isn't a valid link."
    is javax.net.ssl.SSLException -> "A secure connection couldn't be made. If the address starts with https, try http."
    else -> e.message?.takeIf { it.length < 200 } ?: "Something went wrong (${e.javaClass.simpleName})."
}

fun markOf(lines: Int): String = when { lines >= 2000 -> "4K"; lines >= 1000 -> "FHD"; lines >= 700 -> "HD"; else -> "SD" }
private val NAME_4K = Regex("""(?i)(?<![a-z0-9])(4k|uhd|2160p)(?![a-z0-9])"""); private val NAME_FHD = Regex("""(?i)(?<![a-z0-9])(fhd|1080p)(?![a-z0-9])"""); private val NAME_HD = Regex("""(?i)(?<![a-z0-9])(hd|720p)(?![a-z0-9])""")
fun nameMark(name: String): String? = when { NAME_4K.containsMatchIn(name) -> "4K"; NAME_FHD.containsMatchIn(name) -> "FHD"; NAME_HD.containsMatchIn(name) -> "HD"; else -> null }

/** One of the lists lost more than half of what it had. Small ones may: that is someone tidying up. */
fun isCutShort(old: Catalogue, new: Catalogue): Boolean {
    fun lost(a: Int, b: Int) = a >= 50 && b < a / 2
    return lost(old.channels.size, new.channels.size) || lost(old.movies.size, new.movies.size) || lost(old.series.size, new.series.size)
}
