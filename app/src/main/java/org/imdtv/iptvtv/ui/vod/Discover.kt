package org.imdtv.iptvtv.ui.vod

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.AppContainer
import org.imdtv.iptvtv.data.addons.TmdbRefused
import org.imdtv.iptvtv.data.addons.TmdbWish
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.settings.tmdbInUse

/** Discover: a few questions, then five titles from the playlists in use that fit. Kept while the app runs, so Back from a title finds the five again. */
class Discover(private val c: AppContainer, private val scope: CoroutineScope, private val seen: () -> Set<Pair<Kind, Long>>,
               /** Check Movies, or playing it, found that it doesn't play or has no picture. */ private val broken: (VodItem) -> Boolean = { false },
               private val random: kotlin.random.Random = kotlin.random.Random.Default, private val year: Int = java.time.Year.now().value) {
    /** TMDB knows how long things are; the playlist hardly does, so without it that isn't asked. */
    var questions by mutableStateOf(Question.entries.toList()); private set
    var step by mutableIntStateOf(0); private set
    var answers by mutableStateOf(Answers()); private set
    /** Null = still being asked. */
    var five by mutableStateOf<List<VodItem>?>(null); private set
    var looking by mutableStateOf(false); private set
    /** No TMDB key, or it was refused: say how to get better picks. */
    var noKey by mutableStateOf(false); private set
    /** Some were shown for these answers, and that was all. */
    var over by mutableStateOf(false); private set
    var focus: Pair<Kind, Long>? = null
    /** Came to this question by Back: what was answered is where the remote starts. */
    var returned = false; private set

    private val shown = HashSet<String>() // since the app opened: Discover never says the same twice while there is something else
    private val pool = LinkedHashMap<String, VodItem>() // by title
    private var page = 1
    private var ownDone = false
    private var job: Job? = null

    /** From the first question. */
    fun open() {
        job?.cancel(); returned = false; step = 0; five = null; looking = false; over = false
        scope.launch { noKey = c.settings.settings.first().tmdbInUse.isBlank(); questions = Question.entries.filter { it != Question.TIME || !noKey } }
    }

    fun answer(a: Answers) {
        returned = false
        answers = if (a.kind != answers.kind) a.copy(mood = a.mood.takeIf { it.genres(a.kind) != null } ?: Mood.SURPRISE, time = a.time.takeIf { it.label(a.kind) != null } ?: Span.ANY) else a
        if (step < questions.lastIndex) step++ else { pool.clear(); page = 1; ownDone = false; over = false; next() }
    }

    /** Back: false = there is nothing before this. */
    fun back(): Boolean {
        returned = true
        if (five != null || looking) { job?.cancel(); looking = false; five = null; step = questions.lastIndex; return true }
        if (step == 0) return false
        step--; return true
    }

    /** Five others. */
    fun next() {
        job?.cancel(); looking = true; focus = null
        job = scope.launch {
            val a = if (Question.TIME in questions) answers else answers.copy(time = Span.ANY)
            val l = pick(a)
            over = l.isEmpty() && five != null; five = l; looking = false
            shown += l.map { titleOf(it.kind, it.name) }
        }
    }

    private suspend fun pick(a: Answers): List<VodItem> {
        val ids = seen().filter { it.first == a.kind }.map { it.second }
        // Watched in 4K is watched: its other copies aren't offered either.
        val done = ids.chunked(500).flatMap { l -> if (a.kind == Kind.SERIES) c.db.seriesDao().byIds(l).map { it.name } else c.db.movieDao().byIds(l).map { it.name } }.mapTo(HashSet()) { titleOf(a.kind, it) }
        fun add(l: List<VodItem>) = l.forEach { i -> titleOf(i.kind, i.name).let { if (it !in done && !broken(i)) pool.putIfAbsent(it, i) } }
        fun fresh() = pool.filterKeys { it !in shown }.values
        val key = c.settings.settings.first().tmdbInUse
        if (key.isNotBlank()) try {
            val g = a.mood.genres(a.kind) ?: MoodGenres(emptyList())
            val w = TmdbWish(g.of, g.not, a.time.range(a.kind), a.age.years(year)).let { if (a.mood == Mood.SURPRISE) it.copy(score = 7.0, votes = 300) else it }
            val until = page + PAGES
            while (fresh().size < POOL && page < until) {
                val l = c.tmdbClient.suggest(key, a.kind == Kind.SERIES, w, page, org.imdtv.iptvtv.ui.namesLocale.language)
                if (l.isEmpty()) break
                page++; add(c.titleFinder.findAny(l))
            }
        } catch (e: TmdbRefused) { if (e.status == org.imdtv.iptvtv.data.addons.TmdbStatus.REFUSED) noKey = true
        } catch (e: java.io.IOException) { // no internet: the playlist's own words will do
        } catch (e: kotlinx.serialization.SerializationException) { }
        if (fresh().size < FIVE && !ownDone) { ownDone = true; add(own(a)) }
        // All seen before: start over with them, but not within one set of answers.
        if (fresh().isEmpty() && five == null) shown -= pool.keys
        return fresh().take(POOL).shuffled(random).take(FIVE)
    }

    private suspend fun own(a: Answers): List<VodItem> = withContext(Dispatchers.Default) {
        val of = c.providerRepository.activeProviderId.first()?.let { c.providerRepository.inUse(it, a.kind) } ?: return@withContext emptyList()
        val series = a.kind == Kind.SERIES
        val ids = ownPicks(if (series) c.db.seriesDao().picks(of) else c.db.movieDao().picks(of), a, year).take(200)
        val items = (if (series) c.db.seriesDao().byIds(ids).map { it.item() } else c.db.movieDao().byIds(ids).map { it.item() }).associateBy { it.id }
        ids.mapNotNull { items[it] }
    }

    companion object { const val FIVE = 5; private const val POOL = 25; private const val PAGES = 12 }
}
