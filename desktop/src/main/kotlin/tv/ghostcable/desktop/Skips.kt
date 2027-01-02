package tv.ghostcable.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.addons.*
import org.imdtv.iptvtv.data.source.subtitleQuery
import org.imdtv.iptvtv.data.source.yearIn

/** What a film or episode is called elsewhere. [tmdb]: its TMDB number when the playlist has it. */
class Named(val series: Boolean, val name: String, val year: Int?, val season: Int? = null, val episode: Int? = null, val tmdb: suspend () -> Long?)

/** The build machines' pretend provider stands in for both services. */
private fun address(real: String, test: String): HttpUrl = System.getenv("GHOST_SELF_TEST_SERVER")?.let { "$it/$test/".toHttpUrl() } ?: real.toHttpUrl()

/** TMDB with the user's own key. */
class Tmdb(private val app: App) {
    val client = TmdbClient(http, address("https://api.themoviedb.org/", "tmdb"))
    private var opened: Pair<String, String>? = null // Windows is asked for it otherwise with every request
    val key: String get() { val saved = app.config.tmdbKey; return (opened?.takeIf { it.first == saved } ?: (saved to Vault.open(saved).trim()).also { opened = it }).second }
    private val ids = HashMap<String, Long?>()
    suspend fun id(series: Boolean, name: String, year: Int?): Long? {
        val k = tmdbKey(series, name, year) ?: return null
        if (key.isEmpty()) return null
        if (k !in ids) ids[k] = client.search(key, series, subtitleQuery(name), yearIn(name)?.let { name.substring(it + 1, it + 5).toInt() } ?: year).id
        return ids[k]
    }
}

/** Skip Intro: the parts of what plays that can be skipped. [follow] runs twice a second. */
class Skips(private val app: App, private val scope: CoroutineScope) {
    private val db = IntroDb(http, address("https://api.theintrodb.org/", "intro"))
    /** The one playing now. */
    var part by mutableStateOf<SkipPart?>(null); private set
    val mode: SkipMode get() = SkipMode.entries.find { it.name == app.config.skipIntro } ?: SkipMode.BUTTON
    private var of: Playing? = null
    private var asked = false
    private var parts = emptyList<SkipPart>()
    private val done = HashSet<SkipPart>() // once each: going back into one means it is wanted
    private var job: Job? = null

    fun follow() {
        val on = app.playing
        if (on !== of) { of = on; asked = false; parts = emptyList(); done.clear(); job?.cancel(); part = null }
        val named = on?.named
        if (named == null || mode == SkipMode.OFF) { part = null; return }
        val length = app.player.length
        // The length tells one cut of a title from another; it is known once the video has opened.
        if (!asked && length > 0 && app.player.state == PlayState.PLAYING) { asked = true
            job = scope.launch {
                val found = try { (named.tmdb() ?: app.tmdb.id(named.series, named.name, named.year))?.let { db.parts(it, named.season, named.episode, length) } }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { log("No skip times: ${e.javaClass.simpleName}"); null }
                if (of === on) parts = found.orEmpty()
            } }
        val at = partAt(parts, app.player.position)
        if (at != null && mode == SkipMode.AUTO && at.kind != SkipKind.CREDITS && done.add(at)) { app.seek(at.end); part = null
            app.say(words(if (at.kind == SkipKind.INTRO) R.string.skip_intro_done else R.string.skip_recap_done))
        } else part = at
    }
    /** False: nothing to skip. Credits at the very end lead to the next episode. */
    fun skip(): Boolean {
        val p = part ?: return false; val next = app.playing?.next; part = null
        if (p.endsFilm(app.player.length) && next != null) { app.keepPlace(ended = true); next() } else { done.add(p); app.seek(p.end) }
        return true
    }
}

fun nameOf(k: SkipKind) = when (k) { SkipKind.INTRO -> "Skip Intro"; SkipKind.RECAP -> words(R.string.skip_recap); SkipKind.CREDITS -> words(R.string.skip_credits) }
