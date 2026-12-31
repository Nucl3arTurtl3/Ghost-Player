package org.imdtv.iptvtv.data.addons

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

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

data class TmdbTitle(val key: String, val genres: List<Int>, val popularity: Double) {
    fun entity(now: Long) = TmdbTitleEntity(key, genres.joinToString(","), popularity, now)
}

/** "MOVIE|title|year" for a playlist [name] (its tags and year cleaned off; the year in the name first, else [year]); null = no title. */
fun tmdbKey(series: Boolean, name: String, year: Int?): String? {
    val title = org.imdtv.iptvtv.data.source.subtitleQuery(name).ifBlank { return null }
    val y = org.imdtv.iptvtv.data.source.yearIn(name)?.let { name.substring(it + 1, it + 5).toInt() } ?: year
    return "${if (series) "SERIES" else "MOVIE"}|${title.lowercase()}|${y ?: ""}"
}

/** What the key check or a lookup says about the key, for the settings status row. */
enum class TmdbStatus { OK, REFUSED, BUSY, OFFLINE }

/** TMDB said no (401 bad key, 429 too many asks): not cached, so the next page open asks again. */
class TmdbRefused(val status: TmdbStatus) : Exception(status.name)

data class TmdbMatch(val score: Double?, val id: Long?, val genres: List<Int> = emptyList(), val popularity: Double = 0.0)

/** One episode as TMDB has it (Discord, 25 Dec); [score] null = too few votes. */
data class TmdbEpisode(val plot: String?, val still: String?, val score: Double?, val aired: String?)

/** #280: a title's logo (a picture of its name), its actors in billing order, and who directed and produced it. */
data class TmdbDetails(val logo: String?, val cast: List<TmdbActor>, val crew: List<TmdbActor> = emptyList())
/** [jobs]: only for [TmdbDetails.crew]. */
data class TmdbActor(val name: String, val role: String?, val photo: String?, val id: Long? = null, val jobs: List<TmdbJob> = emptyList())
/** The crew the Starring page lists, in its order; [tmdb] = TMDB's name for the job. */
enum class TmdbJob(val tmdb: String) { DIRECTOR("Director"), PRODUCER("Producer"), EXECUTIVE_PRODUCER("Executive Producer") }
/** A title TMDB names, by its [tmdbKey]. */
data class TmdbRef(val series: Boolean, val key: String)
/** What Discover asks for: any of [genres], none of [without]. */
data class TmdbWish(val genres: List<Int> = emptyList(), val without: List<Int> = emptyList(), val minutes: IntRange? = null, val years: IntRange? = null, val score: Double = 6.2, val votes: Int = 100)
data class TmdbPerson(val id: Long, val name: String)

class TmdbClient(private val http: OkHttpClient, private val base: HttpUrl = "https://api.themoviedb.org/".toHttpUrl()) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The first result's score (one decimal) when it has at least [MIN_VOTES] votes; throws [TmdbRefused] or an IO error. */
    suspend fun search(key: String, series: Boolean, title: String, year: Int?): TmdbMatch {
        val url = base.newBuilder().addPathSegments(if (series) "3/search/tv" else "3/search/movie")
            .addQueryParameter("query", title)
            .apply { if (year != null) addQueryParameter(if (series) "first_air_date_year" else "year", "$year") }.build()
        val first = json.parseToJsonElement(get(key, url)).jsonObject["results"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return TmdbMatch(null, null)
        val votes = first["vote_count"]?.jsonPrimitive?.longOrNull ?: 0
        val avg = first["vote_average"]?.jsonPrimitive?.doubleOrNull
        return TmdbMatch(avg?.takeIf { votes >= MIN_VOTES }?.let { Math.round(it * 10) / 10.0 }, first["id"]?.jsonPrimitive?.longOrNull,
            genreIds(first), first["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
    }

    /** [season]'s episodes by number, texts in [language] (ISO 639-1; TMDB leaves out what it has no translation of). */
    suspend fun season(key: String, seriesId: Long, season: Int, language: String): Map<Int, TmdbEpisode> {
        val url = base.newBuilder().addPathSegments("3/tv/$seriesId/season/$season").addQueryParameter("language", language).build()
        return json.parseToJsonElement(get(key, url)).jsonObject["episodes"]?.jsonArray.orEmpty().mapNotNull { e ->
            val o = e.jsonObject
            fun text(k: String) = o[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val n = o["episode_number"]?.jsonPrimitive?.longOrNull?.toInt() ?: return@mapNotNull null
            val voted = (o["vote_count"]?.jsonPrimitive?.longOrNull ?: 0) >= MIN_VOTES
            n to TmdbEpisode(text("overview"), text("still_path")?.let { "https://image.tmdb.org/t/p/w500$it" },
                o["vote_average"]?.jsonPrimitive?.doubleOrNull?.takeIf { voted }?.let { Math.round(it * 10) / 10.0 }, text("air_date"))
        }.toMap()
    }

    /** Title [id]'s logo, in [language] if there is one, else English, else any; its cast in billing order, and its directors and producers. */
    suspend fun details(key: String, series: Boolean, id: Long, language: String): TmdbDetails {
        val url = base.newBuilder().addPathSegments("3/${if (series) "tv" else "movie"}/$id").addQueryParameter("append_to_response", "credits,images")
            .addQueryParameter("include_image_language", "$language,en,null").build()
        val o = json.parseToJsonElement(get(key, url)).jsonObject
        fun kotlinx.serialization.json.JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val logos = o["images"]?.jsonObject?.get("logos")?.jsonArray.orEmpty().map { it.jsonObject }.filter { it.text("file_path")?.endsWith(".png") == true } // some are .svg, which the app can't draw
        val logo = logos.find { it.text("iso_639_1") == language } ?: logos.find { it.text("iso_639_1") == "en" } ?: logos.firstOrNull()
        fun people(list: String) = o["credits"]?.jsonObject?.get(list)?.jsonArray.orEmpty().mapNotNull { e ->
            val a = e.jsonObject
            TmdbActor(a.text("name") ?: return@mapNotNull null, a.text("character"), a.text("profile_path")?.let { "https://image.tmdb.org/t/p/w185$it" }, a["id"]?.jsonPrimitive?.longOrNull,
                TmdbJob.entries.filter { it.tmdb == a.text("job") })
        }
        // One entry a person: who directed and produced is in TMDB's list once for each.
        val crew = people("crew").filter { it.jobs.isNotEmpty() }.groupBy { it.id ?: it.name }.values
            .map { same -> same.first().copy(jobs = same.flatMap { it.jobs }.distinct().sorted()) }.sortedBy { it.jobs.first() }
        return TmdbDetails(logo?.text("file_path")?.let { "https://image.tmdb.org/t/p/w500$it" }, people("cast"), crew)
    }

    /** The best-known person called [query]: the whole name, or how it starts once a second word is being typed (a film's title mustn't find people). */
    suspend fun person(key: String, query: String): TmdbPerson? {
        val q = org.imdtv.iptvtv.data.search.queryWords(query).joinToString(" ")
        if (q.length < 4) return null
        val url = base.newBuilder().addPathSegments("3/search/person").addQueryParameter("query", q).build()
        return json.parseToJsonElement(get(key, url)).jsonObject["results"]?.jsonArray.orEmpty().map { it.jsonObject }.mapNotNull { o ->
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val n = org.imdtv.iptvtv.data.search.foldForSearch(name)
            if (n != q && !(' ' in q && n.startsWith(q))) return@mapNotNull null
            TmdbPerson(o["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null, name) to (o["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
        }.maxByOrNull { it.second }?.first
    }

    /** What person [id] acted in or directed (or [produced]), the most popular first; not talk shows and news, where everyone has been a guest. */
    suspend fun personTitles(key: String, id: Long, produced: Boolean = false): List<TmdbRef> {
        val jobs = TmdbJob.entries.filter { produced || it == TmdbJob.DIRECTOR }.map { it.tmdb }
        val o = json.parseToJsonElement(get(key, base.newBuilder().addPathSegments("3/person/$id/combined_credits").build())).jsonObject
        fun kotlinx.serialization.json.JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull
        val made = o["crew"]?.jsonArray.orEmpty().map { it.jsonObject }.filter { it.text("job") in jobs }
        return (o["cast"]?.jsonArray.orEmpty().map { it.jsonObject } + made).filter { r -> genreIds(r).none { it == 10767 || it == 10763 } }
            .sortedByDescending { it["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0 }.mapNotNull { r ->
                val series = r.text("media_type") == "tv"
                tmdbKey(series, r.text(if (series) "name" else "title") ?: return@mapNotNull null, r.text(if (series) "first_air_date" else "release_date")?.take(4)?.toIntOrNull())?.let { TmdbRef(series, it) }
            }.distinct()
    }

    /** Titles TMDB recommends to those who liked title [id]. */
    suspend fun recommended(key: String, series: Boolean, id: Long): List<TmdbRef> =
        titles(series, get(key, base.newBuilder().addPathSegments("3/${if (series) "tv" else "movie"}/$id/recommendations").build())).map { TmdbRef(series, it.key) }

    /** Series [id]'s IMDb id ("tt0903747"), which IntroDB goes by. */
    suspend fun imdbId(key: String, id: Long): String? =
        json.parseToJsonElement(get(key, base.newBuilder().addPathSegments("3/tv/$id/external_ids").build())).jsonObject["imdb_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("tt") }

    /** Genre id → name in [language] (ISO 639-1). */
    suspend fun genres(key: String, series: Boolean, language: String): Map<Int, String> {
        val url = base.newBuilder().addPathSegments(if (series) "3/genre/tv/list" else "3/genre/movie/list").addQueryParameter("language", language).build()
        return json.parseToJsonElement(get(key, url)).jsonObject["genres"]?.jsonArray.orEmpty().mapNotNull { g ->
            val o = g.jsonObject
            val id = o["id"]?.jsonPrimitive?.longOrNull?.toInt() ?: return@mapNotNull null
            id to (o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null)
        }.toMap()
    }

    /** One page of [genre]'s titles, most popular first. */
    suspend fun discover(key: String, series: Boolean, genre: Int, page: Int): List<TmdbTitle> = titles(series, get(key,
        base.newBuilder().addPathSegments(if (series) "3/discover/tv" else "3/discover/movie").addQueryParameter("with_genres", "$genre")
            .addQueryParameter("sort_by", "popularity.desc").addQueryParameter("page", "$page").build()))

    /** One page of what fits [w], most popular first: each title by its name in [language] and by its own, as a playlist may have either. */
    suspend fun suggest(key: String, series: Boolean, w: TmdbWish, page: Int, language: String): List<List<TmdbRef>> {
        val date = if (series) "first_air_date" else "primary_release_date"
        val url = base.newBuilder().addPathSegments(if (series) "3/discover/tv" else "3/discover/movie").addQueryParameter("sort_by", "popularity.desc").addQueryParameter("include_adult", "false")
            .addQueryParameter("vote_average.gte", "${w.score}").addQueryParameter("vote_count.gte", "${w.votes}").addQueryParameter("language", language).addQueryParameter("page", "$page")
        fun and(name: String, v: Any?) { if (v != null) url.addQueryParameter(name, "$v") }
        and("with_genres", w.genres.joinToString("|").ifEmpty { null }); and("without_genres", w.without.joinToString(",").ifEmpty { null })
        and("with_runtime.gte", w.minutes?.first); and("with_runtime.lte", w.minutes?.last)
        and("$date.gte", w.years?.first?.let { "$it-01-01" }); and("$date.lte", w.years?.last?.let { "$it-12-31" })
        return json.parseToJsonElement(get(key, url.build())).jsonObject["results"]?.jsonArray.orEmpty().map { e ->
            val o = e.jsonObject
            val year = o[if (series) "first_air_date" else "release_date"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
            (if (series) listOf("name", "original_name") else listOf("title", "original_title")).mapNotNull { n -> o[n]?.jsonPrimitive?.contentOrNull?.let { tmdbKey(series, it, year) } }.distinct().map { TmdbRef(series, it) }
        }.filter { it.isNotEmpty() }
    }

    /** One page of this week's trending titles, in TMDB's order. */
    suspend fun trending(key: String, series: Boolean, page: Int): List<TmdbTitle> = titles(series, get(key,
        base.newBuilder().addPathSegments(if (series) "3/trending/tv/week" else "3/trending/movie/week").addQueryParameter("page", "$page").build()))

    /** The first search result's genres, under the playlist title's own key; null = TMDB has no match. */
    suspend fun lookup(key: String, series: Boolean, name: String, year: Int?): TmdbTitle? {
        val k = tmdbKey(series, name, year) ?: return null
        val title = org.imdtv.iptvtv.data.source.subtitleQuery(name)
        val y = k.substringAfterLast('|').toIntOrNull()
        val url = base.newBuilder().addPathSegments(if (series) "3/search/tv" else "3/search/movie").addQueryParameter("query", title)
            .apply { if (y != null) addQueryParameter(if (series) "first_air_date_year" else "year", "$y") }.build()
        val first = json.parseToJsonElement(get(key, url)).jsonObject["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        return TmdbTitle(k, genreIds(first), first["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
    }

    /** The trailer and the cast of title [id], in [language] (ISO 639-1) where TMDB has it. */
    suspend fun extras(key: String, series: Boolean, id: Long, language: String): TitleExtras {
        // A series' cast over all its seasons, not the last one's only.
        val credits = if (series) "aggregate_credits" else "credits"
        val o = json.parseToJsonElement(get(key, base.newBuilder().addPathSegments(if (series) "3/tv/$id" else "3/movie/$id").addQueryParameter("language", language)
            .addQueryParameter("append_to_response", "videos,$credits").addQueryParameter("include_video_language", "$language,en,null").build())).jsonObject
        val videos = o.objects("videos", "results").filter { it.text("site") == "YouTube" && youtubeId(it.text("key")) != null }
        // The user's language before English, a trailer before a teaser, the studio's own before a fan's.
        val best = videos.filter { it.text("type") == "Trailer" || it.text("type") == "Teaser" }.minWithOrNull(compareBy(
            { it.text("iso_639_1") != language }, { it.text("type") != "Trailer" }, { it["official"]?.jsonPrimitive?.contentOrNull != "true" }))
        val cast = o.objects(credits, "cast").mapNotNull { p ->
            val name = p.text("name") ?: return@mapNotNull null
            CastMember(p["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null, name,
                p.text("character") ?: (p["roles"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull()?.jsonObject?.text("character"), photo(p.text("profile_path")))
        }.distinctBy { it.id }.take(CAST_SHOWN)
        return TitleExtras(best?.text("key"), cast)
    }

    suspend fun person(key: String, id: Long, language: String): Person {
        suspend fun ask(lang: String, more: Boolean) = json.parseToJsonElement(get(key, base.newBuilder().addPathSegments("3/person/$id").addQueryParameter("language", lang)
            .apply { if (more) addQueryParameter("append_to_response", "combined_credits") }.build())).jsonObject
        val o = ask(language, true)
        val roles = o.objects("combined_credits", "cast").sortedByDescending { it["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0 }
        fun keys(series: Boolean) = roles.filter { it.text("media_type") == if (series) "tv" else "movie" }.mapNotNull { r -> title(series, r)?.key }.distinct()
        return Person(id, o.text("name").orEmpty(), photo(o.text("profile_path"), "h632"),
            o.text("biography") ?: if (language == "en") null else runCatching { ask("en", false).text("biography") }.getOrNull(), // written in few languages
            o.text("birthday"), o.text("deathday"), o.text("place_of_birth"), keys(false), keys(true))
    }

    private fun kotlinx.serialization.json.JsonObject.text(name: String): String? = (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    private fun kotlinx.serialization.json.JsonObject.objects(vararg path: String): List<kotlinx.serialization.json.JsonObject> {
        var at: kotlinx.serialization.json.JsonElement? = this
        path.forEach { at = (at as? kotlinx.serialization.json.JsonObject)?.get(it) }
        return (at as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? kotlinx.serialization.json.JsonObject }
    }
    private fun photo(path: String?, size: String = "w185") = path?.let { "https://image.tmdb.org/t/p/$size$it" }

    private fun genreIds(o: kotlinx.serialization.json.JsonObject) =
        o["genre_ids"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.longOrNull?.toInt() }

    private fun titles(series: Boolean, body: String): List<TmdbTitle> =
        json.parseToJsonElement(body).jsonObject["results"]?.jsonArray.orEmpty().mapNotNull { title(series, it.jsonObject) }

    private fun title(series: Boolean, o: kotlinx.serialization.json.JsonObject): TmdbTitle? {
        val name = o[if (series) "name" else "title"]?.jsonPrimitive?.contentOrNull ?: return null
        val year = o[if (series) "first_air_date" else "release_date"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
        return TmdbTitle(tmdbKey(series, name, year) ?: return null, genreIds(o), o["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
    }

    /** Whether TMDB takes the key (the settings status row). */
    suspend fun check(key: String): TmdbStatus =
        runCatching { get(key, base.newBuilder().addPathSegments("3/configuration").build()); TmdbStatus.OK }
            .getOrElse { (it as? TmdbRefused)?.status ?: TmdbStatus.OFFLINE }

    private suspend fun get(key: String, url: HttpUrl): String = withContext(Dispatchers.IO) {
        val k = key.trim()
        // A v4 read token is a JWT ("eyJ…"); anything else is a v3 key.
        val req = if (k.startsWith("eyJ")) Request.Builder().url(url).header("Authorization", "Bearer $k")
                  else Request.Builder().url(url.newBuilder().addQueryParameter("api_key", k).build())
        http.newCall(req.header("Accept", "application/json").build()).execute().use { r ->
            when {
                r.code == 401 -> throw TmdbRefused(TmdbStatus.REFUSED)
                r.code == 429 -> throw TmdbRefused(TmdbStatus.BUSY)
                // The message only: the URL holds the key.
                !r.isSuccessful -> throw java.io.IOException("TMDB HTTP ${r.code}")
            }
            r.body?.string().orEmpty()
        }
    }

    companion object { const val MIN_VOTES = 10L; const val CAST_SHOWN = 20 }
}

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
