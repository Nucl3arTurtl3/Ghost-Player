package tv.ghostcable.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.data.addons.TmdbRefused
import org.imdtv.iptvtv.data.addons.TmdbStatus
import org.imdtv.iptvtv.data.addons.TmdbWish
import org.imdtv.iptvtv.data.addons.tmdbKey
import org.imdtv.iptvtv.data.db.PickRow
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.Movie
import org.imdtv.iptvtv.data.model.Series
import org.imdtv.iptvtv.ui.vod.*

/** A film or TV show picked from the playlist. */
data class Pick(val kind: Kind, val id: String, val name: String, val poster: String?, val year: Int?)

/** Help Me Choose, as on Android: a few questions, then five titles from the playlist that fit. Kept while the app runs, so Back from a title finds the five again. */
class Choose(private val app: App, private val scope: CoroutineScope, private val random: kotlin.random.Random = kotlin.random.Random.Default) {
    var on by mutableStateOf(false); private set
    var questions by mutableStateOf(Question.entries.toList()); private set
    var step by mutableStateOf(0); private set
    var answers by mutableStateOf(Answers()); private set
    /** Null = still being asked. */
    var five by mutableStateOf<List<Pick>?>(null); private set
    var looking by mutableStateOf(false); private set
    var noKey by mutableStateOf(false); private set
    /** Some were shown for these answers, and that was all. */
    var over by mutableStateOf(false); private set

    private val shown = HashSet<String>() // since the app opened: never the same twice while there is something else
    private val pool = LinkedHashMap<String, Pick>() // by title
    private var page = 1
    private var ownDone = false
    private var job: Job? = null

    /** TMDB knows how long things are; the playlist hardly does, so without it that isn't asked. */
    fun open() { job?.cancel(); on = true; step = 0; five = null; looking = false; over = false; noKey = app.tmdb.key.isEmpty(); questions = Question.entries.filter { it != Question.TIME || !noKey } }
    fun close() { job?.cancel(); on = false; looking = false }
    fun answer(a: Answers) {
        answers = if (a.kind != answers.kind) a.copy(mood = a.mood.takeIf { it.genres(a.kind) != null } ?: Mood.SURPRISE, time = a.time.takeIf { it.label(a.kind) != null } ?: Span.ANY) else a
        if (step < questions.lastIndex) step++ else { pool.clear(); page = 1; ownDone = false; over = false; next() }
    }
    fun back() { if (five != null || looking) { job?.cancel(); looking = false; five = null; step = questions.lastIndex } else if (step == 0) close() else step-- }

    /** Five others. */
    fun next() {
        job?.cancel(); looking = true
        job = scope.launch {
            val l = pick(if (Question.TIME in questions) answers else answers.copy(time = Span.ANY))
            if (l.isEmpty() && five != null) over = true else { five = l; shown += l.map(::key) }
            looking = false
        }
    }
    private fun key(p: Pick) = titleOf(p.kind, p.name)

    private suspend fun pick(a: Answers): List<Pick> {
        val c = app.catalogue ?: return emptyList(); val series = a.kind == Kind.SERIES; val seen = app.watched(a.kind)
        fun add(l: List<Pick>) = l.forEach { if (it.id !in seen) pool.putIfAbsent(key(it), it) }
        fun fresh() = pool.entries.filter { it.key !in shown }.map { it.value }
        val g = a.mood.genres(a.kind)
        if (g != null && !noKey) try {
            val have = withContext(Dispatchers.Default) { HashMap<String, Pick>().also { m -> all(c, a.kind).forEach { p -> tmdbKey(series, p.name, p.year)?.let { m.putIfAbsent(it, p) } } } }
            val year = java.time.Year.now().value
            val w = TmdbWish(g.of, g.not, a.time.range(a.kind), a.age.years(year), votes = if (a.age == Age.NEW) 40 else 100)
            val until = page + PAGES
            while (fresh().size < POOL && page < until) {
                val l = app.tmdb.client.suggest(app.tmdb.key, series, w, page, java.util.Locale.getDefault().language); if (l.isEmpty()) break
                page++; add(l.mapNotNull { t -> t.firstNotNullOfOrNull { have[it.key] ?: have[it.key.substringBeforeLast('|') + "|"] } })
            }
        } catch (e: TmdbRefused) { if (e.status == TmdbStatus.REFUSED) noKey = true
        } catch (e: java.io.IOException) { // no internet: the playlist's own words will do
        } catch (e: kotlinx.serialization.SerializationException) { }
        if (fresh().size < FIVE && !ownDone) { ownDone = true; add(withContext(Dispatchers.Default) { own(c, a, java.time.Year.now().value) }) }
        // All seen before: start over with them, but not within one set of answers.
        if (fresh().isEmpty() && five == null) shown -= pool.keys
        return fresh().take(POOL).shuffled(random).take(FIVE)
    }

    companion object { const val FIVE = 5; private const val POOL = 25; private const val PAGES = 12
        private fun of(m: Movie) = Pick(Kind.MOVIE, m.remoteId, m.name, m.poster, m.year)
        private fun of(s: Series) = Pick(Kind.SERIES, s.remoteId, s.name, s.poster, s.year)
        fun all(c: Catalogue, kind: Kind): List<Pick> = if (kind == Kind.SERIES) c.series.map(::of) else c.movies.map(::of)
        /** By what the playlist itself says of its titles. */
        fun own(c: Catalogue, a: Answers, year: Int): List<Pick> {
            val names = (if (a.kind == Kind.SERIES) c.seriesCategories else c.movieCategories).associate { it.remoteId to it.name }
            fun row(i: Int, name: String, y: Int?, rating: Double?, category: String?) = PickRow(i.toLong(), name, y, rating, null, names[category].orEmpty(), null)
            val rows = if (a.kind == Kind.SERIES) c.series.mapIndexed { i, s -> row(i, s.name, s.year, s.rating, s.categoryRemoteId) } else c.movies.mapIndexed { i, m -> row(i, m.name, m.year, m.rating, m.categoryRemoteId) }
            return ownPicks(rows, a, year).take(200).map { i -> if (a.kind == Kind.SERIES) of(c.series[i.toInt()]) else of(c.movies[i.toInt()]) }
        }
    }
}
