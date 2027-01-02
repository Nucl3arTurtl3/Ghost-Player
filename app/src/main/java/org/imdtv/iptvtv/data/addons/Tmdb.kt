package org.imdtv.iptvtv.data.addons

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.sync.withPermit

/** Add-ons › TMDB: a movie's or series' own TMDB score, looked up with the user's own key. */
@Entity(tableName = "tmdb_score")
data class TmdbScoreEntity(
    /** "MOVIE|title|year" (year may be empty). */
    @PrimaryKey val key: String,
    /** null = TMDB has no match or too few votes. */
    val score: Double?,
    val tmdbId: Long?,
    val fetchedAt: Long,
)

@Dao
interface TmdbDao {
    @Query("SELECT * FROM tmdb_score WHERE `key` = :key") suspend fun get(key: String): TmdbScoreEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: TmdbScoreEntity)
}

/** Automatic library: a title's TMDB genres and popularity, by the same key as [TmdbScoreEntity]. Kept for good. */
@Entity(tableName = "tmdb_title")
data class TmdbTitleEntity(
    @PrimaryKey val key: String,
    /** Comma-separated TMDB genre ids; "" = looked up, none (or no match). */
    val genres: String,
    val popularity: Double,
    val fetchedAt: Long,
)

@Dao
interface TmdbTitleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rows: List<TmdbTitleEntity>)
    @Query("SELECT * FROM tmdb_title") suspend fun all(): List<TmdbTitleEntity>
    @Query("SELECT `key` FROM tmdb_title") suspend fun keys(): List<String>
}

internal fun TmdbTitle.entity(now: Long) = TmdbTitleEntity(key, genres.joinToString(","), popularity, now)

/** Scores with a cache: a score is kept 7 days, a miss 1 day. Never throws; [status] keeps the last answer about the key. */
class TmdbRatings(private val client: TmdbClient, private val dao: TmdbDao,
                  /** Automatic library: each answer's genres kept too (null in tests that don't need it). */ private val titles: TmdbTitleDao? = null,
                  private val now: () -> Long = System::currentTimeMillis) {
    val status = kotlinx.coroutines.flow.MutableStateFlow<TmdbStatus?>(null)
    // A screen of posters asks at once: a few lookups at a time, and none more with a key TMDB has refused.
    private val gate = kotlinx.coroutines.sync.Semaphore(4)
    @Volatile private var refused: String? = null

    suspend fun score(key: String, series: Boolean, name: String, year: Int?): Double? {
        if (key.isBlank()) return null
        val k = tmdbKey(series, name, year) ?: return null
        val title = org.imdtv.iptvtv.data.source.subtitleQuery(name)
        val y = k.substringAfterLast('|').toIntOrNull()
        suspend fun cached() = dao.get(k)?.takeIf { now() - it.fetchedAt < (if (it.score != null) HIT_MS else MISS_MS) }
        cached()?.let { return it.score }
        if (key == refused) return null
        return gate.withPermit {
            cached()?.let { return@withPermit it.score } // the same title on another row, fetched meanwhile
            runCatching { client.search(key, series, title, y) }
                .onSuccess { m -> status.value = TmdbStatus.OK; dao.put(TmdbScoreEntity(k, m.score, m.id, now()))
                    titles?.put(listOf(TmdbTitleEntity(k, m.genres.joinToString(","), m.popularity, now()))) }
                .onFailure { status.value = (it as? TmdbRefused)?.status ?: TmdbStatus.OFFLINE; if (status.value == TmdbStatus.REFUSED) refused = key
                    android.util.Log.i("IptvTmdb", "No TMDB score: ${it.javaClass.simpleName}") }
                .getOrNull()?.score
        }
    }

    /** The title's TMDB number; null = no key, no match, or TMDB can't be reached. */
    suspend fun id(key: String, series: Boolean, name: String, year: Int?): Long? {
        if (key.isBlank()) return null
        score(key, series, name, year) // looks it up, or finds it kept
        return tmdbKey(series, name, year)?.let { dao.get(it)?.tmdbId }
    }

    // Kept until the app closes: a page is often opened again on the way back.
    private val extras = java.util.concurrent.ConcurrentHashMap<Triple<Boolean, Long, String>, TitleExtras>()
    private val people = java.util.concurrent.ConcurrentHashMap<Pair<Long, String>, Person>()

    /** The trailer and cast of a title; null = no key, no match, or TMDB can't be reached. [id]: its TMDB number if the provider sent it. */
    suspend fun extras(key: String, series: Boolean, name: String, year: Int?, id: Long?, language: String): TitleExtras? {
        if (key.isBlank() || key == refused) return null
        val number = id ?: id(key, series, name, year) ?: return null
        val k = Triple(series, number, language)
        return extras[k] ?: ask(key) { client.extras(key, series, number, language) }?.also { extras[k] = it }
    }

    suspend fun person(key: String, id: Long, language: String): Person? =
        if (key.isBlank() || key == refused) null else people[id to language] ?: ask(key) { client.person(key, id, language) }?.also { people[id to language] = it }

    private suspend fun <T> ask(key: String, what: suspend () -> T): T? = runCatching { what() }.onFailure {
        if (it is kotlinx.coroutines.CancellationException) throw it
        if ((it as? TmdbRefused)?.status == TmdbStatus.REFUSED) { refused = key; status.value = TmdbStatus.REFUSED }
        android.util.Log.i("IptvTmdb", "No TMDB answer: ${it.javaClass.simpleName}")
    }.getOrNull()

    /** [season] of the series called [name], by the match its score came from; empty when TMDB has none or can't be asked. */
    suspend fun season(key: String, name: String, year: Int?, season: Int, language: String): Map<Int, TmdbEpisode> {
        val id = id(key, true, name, year) ?: return emptyMap()
        return runCatching { client.season(key, id, season, language) }.getOrDefault(emptyMap())
    }

    /** The logo and cast of the title called [name], by the match its score came from; null when TMDB has none or can't be asked. */
    suspend fun details(key: String, series: Boolean, name: String, year: Int?, language: String): TmdbDetails? {
        val id = id(key, series, name, year) ?: return null
        return runCatching { client.details(key, series, id, language) }.getOrNull()
    }

    /** As [TmdbClient.recommended] for the title called [name]; empty when TMDB has none or can't be asked, as the ones below. */
    suspend fun recommended(key: String, series: Boolean, name: String, year: Int?): List<TmdbRef> =
        id(key, series, name, year)?.let { id -> runCatching { client.recommended(key, series, id) }.getOrNull() }.orEmpty()
    suspend fun imdbId(key: String, name: String, year: Int?): String? = id(key, true, name, year)?.let { id -> runCatching { client.imdbId(key, id) }.getOrNull() }
    suspend fun personTitles(key: String, id: Long, produced: Boolean = false): List<TmdbRef> = runCatching { client.personTitles(key, id, produced) }.getOrDefault(emptyList())
    suspend fun person(key: String, query: String): TmdbPerson? = if (key.isBlank() || key == refused) null else runCatching { client.person(key, query) }.getOrNull()

    companion object {
        const val HIT_MS = 7 * 86_400_000L
        const val MISS_MS = 86_400_000L
    }
}
