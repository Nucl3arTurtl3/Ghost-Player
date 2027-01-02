package org.imdtv.iptvtv.ui.vod

import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.addons.tmdbKey
import org.imdtv.iptvtv.data.db.PickRow
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.search.looseForSearch
import org.imdtv.iptvtv.data.source.yearIn

// Help Me Choose's questions, without the app around them: the computer app compiles this file too.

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
internal fun titleOf(kind: Kind, name: String): String = tmdbKey(kind == Kind.SERIES, name, null)?.substringBeforeLast('|') ?: "$kind|$name"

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
