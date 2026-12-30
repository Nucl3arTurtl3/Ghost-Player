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
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.addons.TmdbRefused
import org.imdtv.iptvtv.data.addons.TmdbWish
import org.imdtv.iptvtv.data.addons.tmdbKey
import org.imdtv.iptvtv.data.db.PickRow
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.search.looseForSearch
import org.imdtv.iptvtv.data.settings.tmdbInUse
import org.imdtv.iptvtv.data.source.yearIn

/** TMDB's genres for a mood: any of [of], none of [not]. */
class MoodGenres(val of: List<Int>, val not: List<Int> = emptyList())

/** What you feel like. [movies] / [shows]: TMDB's genres (its shows have others); null = not asked for that kind.
 *  [words]: how a playlist's own category or genre says it, by [looseForSearch], each the start of a word. */
enum class Mood(val label: Int, val movies: MoodGenres?, val shows: MoodGenres?, words: String) {
    FUNNY(R.string.discover_funny, MoodGenres(listOf(35), listOf(27, 10752)), MoodGenres(listOf(35), listOf(10762)), "comed comic komod komed humor komik sitcom κωμωδ コメディ"),
    ACTION(R.string.discover_action, MoodGenres(listOf(28, 12), listOf(16)), MoodGenres(listOf(10759), listOf(16, 10762)), "action actie accion azione acao akcj aksiyon actiune aksion adventur abenteuer avontuur aventur avventur przygod macera aventyr δρασ アクション"),
    TENSE(R.string.discover_tense, MoodGenres(listOf(53, 9648, 80), listOf(10751)), MoodGenres(listOf(9648, 80), listOf(10762)), "thrill crime krimi krim polic poliz polis myster misteri suspen triller kryminal gerilim suc giallo θριλερ αστυνομ サスペンス"),
    SCARY(R.string.discover_scary, MoodGenres(listOf(27)), null, "horror horreur terror epouvant korku skrack groaz griezel τρομ ホラー"),
    ROMANCE(R.string.discover_romance, MoodGenres(listOf(10749), listOf(27)), null, "romanc romant romans romantik amour amor liebes love ask dashuri ρομαντ αισθημ ロマンス 恋愛"),
    FAMILY(R.string.discover_family, MoodGenres(listOf(10751, 16), listOf(27, 53)), MoodGenres(listOf(10762, 10751, 16), listOf(80)), "famil familj kids kinder child enfant jeunesse infantil infantis bambin animat animac animaz zeichentrick cartoon dzieci cocuk aile barn copii femij disney pixar οικογεν παιδικ ファミリー キッズ"),
    FANTASY(R.string.discover_fantasy, MoodGenres(listOf(878, 14)), MoodGenres(listOf(10765)), "sci scifi science ciencia fantas fantaz fantezi fantascienza ficcion ficcao bilim superhero marvel φαντασ sf ファンタジー"),
    TRUE(R.string.discover_true, MoodGenres(listOf(99, 36), listOf(878, 14)), MoodGenres(listOf(99)), "docu doku belgesel histor geschicht biograf biograph histoire storic dokumentar ντοκιμαντερ ドキュメンタリー"),
    DRAMA(R.string.discover_drama, MoodGenres(listOf(18), listOf(27, 28)), MoodGenres(listOf(18), listOf(10762, 10766)), "dram δραμ ドラマ"),
    SURPRISE(R.string.discover_surprise, MoodGenres(emptyList()), MoodGenres(emptyList(), listOf(10767, 10763, 10764, 10766)), "");

    private val starts = words.split(' ').filter { it.isNotEmpty() }
    fun genres(kind: Kind) = if (kind == Kind.SERIES) shows else movies
    /** [text]: a category and a genre by [looseForSearch]. */
    fun saidIn(text: String): Boolean = starts.isEmpty() || text.split(' ').any { w -> starts.any { if (it.length <= 3) w == it else w.startsWith(it) } }
    companion object { fun of(kind: Kind) = entries.filter { it.genres(kind) != null } }
}

/** How long: a film's minutes, or an episode's. */
enum class Span(val film: Int?, val episode: Int?, val minutes: IntRange?, val episodes: IntRange?) {
    SHORT(R.string.discover_short, R.string.discover_half_hour, 40..95, 10..35), MEDIUM(R.string.discover_two_hours, R.string.discover_hour, 96..130, 36..75),
    LONG(R.string.discover_long, null, 131..400, null), ANY(R.string.discover_any, R.string.discover_any, null, null);
    fun label(kind: Kind) = if (kind == Kind.SERIES) episode else film
    fun range(kind: Kind) = if (kind == Kind.SERIES) episodes else minutes
}

enum class Age(val label: Int) {
    NEW(R.string.discover_new), RECENT(R.string.discover_recent), OLD(R.string.discover_old), ANY(R.string.discover_any);
    fun years(now: Int): IntRange? = when (this) { NEW -> now - 2..now; RECENT -> 2000..now; OLD -> 1900..1999; ANY -> null }
}

enum class Question(val text: Int) { KIND(R.string.vod_ask), MOOD(R.string.discover_q_mood), TIME(R.string.discover_q_time), AGE(R.string.discover_q_age) }

data class Answers(val kind: Kind = Kind.MOVIE, val mood: Mood = Mood.SURPRISE, val time: Span = Span.ANY, val age: Age = Age.ANY)

/** One title, whichever copy: without its quality, language and year. */
private fun titleOf(kind: Kind, name: String): String = tmdbKey(kind == Kind.SERIES, name, null)?.substringBeforeLast('|') ?: "$kind|$name"

/** Without TMDB, or when it names too little: what the playlist itself says of its titles, best rated first, each title once. */
internal fun ownPicks(rows: List<PickRow>, a: Answers, year: Int): List<Long> {
    val said = HashMap<String, Boolean>() // the same few categories over and over
    val years = a.age.years(year); val range = a.time.range(a.kind)
    return rows.asSequence().filter { r ->
        said.getOrPut(r.category + "|" + r.genre.orEmpty()) { a.mood.saidIn(looseForSearch(r.category) + " " + looseForSearch(r.genre.orEmpty())) } &&
            (years == null || (yearIn(r.name)?.let { r.name.substring(it + 1, it + 5).toInt() } ?: r.year)?.let { it in years } == true) &&
            // The playlist tells a film's length once its page was opened: not known, not a match.
            (range == null || r.seconds?.let { it / 60 in range } == true)
    }.sortedByDescending { it.rating ?: 0.0 }.distinctBy { titleOf(a.kind, it.name) }.map { it.id }.toList()
}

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
