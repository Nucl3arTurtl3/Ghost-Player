package org.imdtv.iptvtv.data.addons

import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.imdtv.iptvtv.data.db.ProgressEntity
import org.imdtv.iptvtv.data.db.TitleRow
import org.imdtv.iptvtv.data.model.Episode
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.security.Secrets
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.math.abs

/** What the TV shows to sign in: [code], entered at [url]. */
data class DeviceCode(val device: String, val code: String, val url: String, val expiresIn: Int, val interval: Int)
data class TraktToken(val access: String, val refresh: String, val expiresIn: Long)
/** A film, or an episode of the series [name], watched [at]. */
@Serializable data class TraktPlay(val series: Boolean, val name: String, val year: Int?, val season: Int?, val number: Int?, val at: Long)
/** One line of the user's Trakt history. */
data class TraktSeen(val series: Boolean, val title: String, val year: Int?, val season: Int?, val number: Int?, val at: Long)

/** Trakt answered with an error; 429 and 5xx are worth another try later. */
class TraktException(val code: Int) : IOException("Trakt HTTP $code") { val later get() = code == 429 || code >= 500 }

/** trakt.tv. New apps get no client secret: the TV signs in with a code, and this app's id isn't one (BuildConfig.TRAKT_CLIENT_ID; empty = Trakt is left out). */
class TraktClient(private val http: OkHttpClient, private val clientId: String,
                  private val api: HttpUrl = "https://api.trakt.tv/".toHttpUrl(), private val auth: HttpUrl = "https://auth.trakt.tv/".toHttpUrl()) {
    private val json = Json { ignoreUnknownKeys = true }
    private class Answer(val body: String, val pages: Int)

    suspend fun code(): DeviceCode = obj(auth, "oauth/device/code") { put("client_id", clientId) }.let { o ->
        DeviceCode(o.text("device_code")!!, o.text("user_code")!!, o.text("verification_url")!!, o["expires_in"]!!.jsonPrimitive.intOrNull ?: 600, o["interval"]?.jsonPrimitive?.intOrNull ?: 5) }
    /** The sign-in once [device]'s code was entered; throws 400 while it hasn't been. */
    suspend fun token(device: String): TraktToken = tokenOf(obj(auth, "oauth/device/token") { put("client_id", clientId); put("code", device) })
    /** [refresh] works once: the answer holds the next one. */
    suspend fun renew(refresh: String): TraktToken = tokenOf(obj(auth, "oauth/token") { put("client_id", clientId); put("refresh_token", refresh); put("grant_type", "refresh_token") })
    suspend fun revoke(access: String) { call(auth.at("oauth/revoke"), null, buildJsonObject { put("client_id", clientId); put("token", access) }) }

    suspend fun username(access: String): String = json.parseToJsonElement(call(api.at("users/settings"), access).body).jsonObject["user"]?.jsonObject?.text("username").orEmpty()

    /** Films or episodes watched since [since] (epoch ms, 0 = ever), every page. */
    suspend fun history(access: String, series: Boolean, since: Long): List<TraktSeen> = pages("sync/history/${if (series) "episodes" else "movies"}", access, since).mapNotNull { o ->
        val t = o[if (series) "show" else "movie"]?.jsonObject ?: return@mapNotNull null
        val e = o["episode"]?.jsonObject
        TraktSeen(series, t.text("title") ?: return@mapNotNull null, t.int("year"), e?.int("season"), e?.int("number"),
            o.text("watched_at")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return@mapNotNull null)
    }

    /** The films and series on the watchlist, newest first. Either list can hold both kinds. */
    suspend fun watchlist(access: String): List<TmdbRef> = listOf("movies", "shows").flatMap { pages("sync/watchlist/$it/added/desc", access, 0) }.mapNotNull { o ->
        val series = o["show"] is JsonObject
        val t = (o["show"] ?: o["movie"])?.jsonObject ?: return@mapNotNull null
        tmdbKey(series, t.text("title") ?: return@mapNotNull null, t.int("year"))?.let { TmdbRef(series, it) }
    }.distinct()

    /** Trakt's id for a title, by its name in any language; null = none of that name and year (give or take one), and nothing is guessed. */
    suspend fun find(series: Boolean, title: String, year: Int?): Long? {
        val kind = if (series) "show" else "movie"
        val url = api.at("search/$kind/exact").newBuilder().addQueryParameter("query", title).addQueryParameter("limit", "20").build()
        return json.parseToJsonElement(call(url, null).body).jsonArray.mapNotNull { it.jsonObject[kind]?.jsonObject }
            .firstOrNull { t -> year == null || t.int("year")?.let { abs(it - year) <= 1 } == true }?.get("ids")?.jsonObject?.get("trakt")?.jsonPrimitive?.longOrNull
    }

    /** Adds [play] of title [id] to the history. */
    suspend fun add(access: String, play: TraktPlay, id: Long) {
        val at = Instant.ofEpochMilli(play.at).toString()
        call(api.at("sync/history"), access, buildJsonObject {
            putJsonArray(if (play.series) "shows" else "movies") { addJsonObject {
                putJsonObject("ids") { put("trakt", id) }
                if (!play.series) put("watched_at", at)
                else putJsonArray("seasons") { addJsonObject { put("number", play.season); putJsonArray("episodes") { addJsonObject { put("number", play.number); put("watched_at", at) } } } }
            } }
        })
    }

    private suspend fun pages(path: String, access: String, since: Long): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var page = 1
        do {
            val a = call(api.at(path).newBuilder().addQueryParameter("page", "$page").addQueryParameter("limit", "250")
                .apply { if (since > 0) addQueryParameter("start_at", Instant.ofEpochMilli(since).toString()) }.build(), access)
            json.parseToJsonElement(a.body).jsonArray.mapTo(out) { it.jsonObject }
        } while (page++ < a.pages)
        return out
    }

    private fun HttpUrl.at(path: String) = newBuilder().addPathSegments(path).build()
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.int(k: String) = this[k]?.jsonPrimitive?.intOrNull
    private fun tokenOf(o: JsonObject) = TraktToken(o.text("access_token")!!, o.text("refresh_token")!!, o["expires_in"]?.jsonPrimitive?.longOrNull ?: 604_800)
    private suspend fun obj(base: HttpUrl, path: String, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        json.parseToJsonElement(call(base.at(path), null, buildJsonObject(body)).body).jsonObject

    private suspend fun call(url: HttpUrl, access: String?, body: JsonObject? = null): Answer = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", "GhostCableTV/${org.imdtv.iptvtv.BuildConfig.VERSION_NAME}").header("trakt-api-version", "2").header("trakt-api-key", clientId)
            .apply { if (access != null) header("Authorization", "Bearer $access"); if (body != null) post(body.toString().toRequestBody("application/json".toMediaType())) else header("Content-Type", "application/json") }.build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw TraktException(r.code)
            Answer(r.body?.string().orEmpty(), r.header("X-Pagination-Page-Count")?.toIntOrNull() ?: 1)
        }
    }
}

@Serializable private data class TraktState(
    /** When a film ([tmdbKey]) or an episode ("key 1x2") was last watched. */
    val movies: Map<String, Long> = emptyMap(), val episodes: Map<String, Map<String, Long>> = emptyMap(),
    val watchlist: List<String> = emptyList(),
    /** Watched here, not on Trakt yet. */
    val pending: List<TraktPlay> = emptyList(),
    /** Marked unwatched here, and when the whole history was cleared here: Trakt's older plays don't bring them back. */
    val unwatched: Map<String, Long> = emptyMap(), val clearedAt: Long = 0,
    val syncedAt: Long = 0,
)

/**
 * Settings › Movies & Series › Trakt: what's finished here goes to the user's Trakt history, what they watched elsewhere is
 * marked watched here, and their watchlist is a row. Nothing is asked of Trakt until they connect. Marking something
 * unwatched here leaves Trakt's history alone.
 */
class Trakt(
    private val client: TraktClient, private val prefs: SharedPreferences, private val file: File,
    /** The films of the playlists in use. */ private val films: suspend () -> List<TitleRow>,
    /** What was played on this TV. */ private val rows: suspend () -> List<ProgressEntity>,
    private val save: suspend (List<ProgressEntity>) -> Unit,
    /** The title (and episode numbers) a row is of; null = not known. */ private val title: suspend (ProgressEntity) -> TraktPlay?,
    private val now: () -> Long = System::currentTimeMillis, private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    /** The Trakt user name; null = not connected. */
    val account: StateFlow<String?> get() = _account
    private val _account = MutableStateFlow(prefs.getString("user", null))
    val watchlist: StateFlow<List<TmdbRef>> get() = _watchlist
    private val _watchlist = MutableStateFlow<List<TmdbRef>>(emptyList())
    /** When Trakt was last read; 0 = never. */
    val syncedAt: StateFlow<Long> get() = _syncedAt
    private val _syncedAt = MutableStateFlow(0L)

    private val stateLock = Mutex()
    private val tokenLock = Mutex()
    private val syncLock = Mutex()
    private val sendLock = Mutex()
    private var state: TraktState? = null
    private class Opened(val providerId: Long, val key: String, val episodes: List<Episode>)
    /** The series whose episodes are known this session, by row id. */
    private val opened = java.util.concurrent.ConcurrentHashMap<Long, Opened>()

    private suspend fun state(): TraktState = stateLock.withLock { loaded() }
    private suspend fun loaded(): TraktState = state ?: withContext(Dispatchers.IO) {
        runCatching { JSON.decodeFromString<TraktState>(file.readText()) }.getOrDefault(TraktState())
    }.also { state = it; show(it) }
    private suspend fun change(f: (TraktState) -> TraktState) = stateLock.withLock {
        val new = f(loaded())
        state = new; show(new)
        withContext(Dispatchers.IO) { val tmp = File(file.path + ".tmp"); tmp.writeText(JSON.encodeToString(new)); tmp.renameTo(file) }
        Unit
    }
    private fun show(s: TraktState) { _watchlist.value = s.watchlist.map { TmdbRef(it.startsWith("SERIES|"), it) }; _syncedAt.value = s.syncedAt }

    /** Signs in: [show] gets the code, then this waits until it's entered. False = refused or run out. */
    suspend fun connect(show: (DeviceCode) -> Unit): Boolean {
        val c = client.code()
        show(c)
        var wait = c.interval
        val end = now() + c.expiresIn * 1000L
        while (now() < end) {
            pause(wait * 1000L)
            val t = try { client.token(c.device) } catch (e: TraktException) {
                if (e.code == 429) wait += 1 else if (e.code != 400 && !e.later) return false
                continue
            }
            tokenLock.withLock { keep(t) }
            val user = client.username(t.access)
            prefs.edit().putString("user", user).commit()
            _account.value = user
            return true
        }
        return false
    }

    private fun keep(t: TraktToken) {
        // Written before it's used: the old refresh token stops working once this one exists.
        prefs.edit().putString("access", Secrets.encrypt(t.access)).putString("refresh", Secrets.encrypt(t.refresh)).putLong("until", now() + t.expiresIn * 1000).commit()
    }

    suspend fun disconnect() {
        val access = Secrets.decrypt(prefs.getString("access", null))
        forget()
        if (access != null) quietly { client.revoke(access) }
    }

    private suspend fun forget() {
        prefs.edit().clear().commit()
        _account.value = null
        stateLock.withLock { state = TraktState(); show(state!!); withContext(Dispatchers.IO) { file.delete() } }
    }

    /** Runs [block] signed in, renewing the sign-in a day before it ends or when Trakt no longer takes it. */
    private suspend fun <T> signedIn(block: suspend (String) -> T): T {
        val access = access(null)
        return try { block(access) } catch (e: TraktException) { if (e.code != 401) throw e; block(access(refused = access)) }
    }
    private suspend fun access(refused: String?): String = tokenLock.withLock {
        val have = Secrets.decrypt(prefs.getString("access", null)) ?: throw TraktException(401)
        val left = prefs.getLong("until", 0) - now()
        if (have != refused && left > DAY) return@withLock have
        val refresh = Secrets.decrypt(prefs.getString("refresh", null)) ?: throw TraktException(401)
        val t = try { client.renew(refresh) } catch (e: IOException) {
            if (e is TraktException && (e.code == 400 || e.code == 401)) {
                // The user took the app off their account. What's still to send waits for when they sign in again.
                prefs.edit().clear().commit(); _account.value = null
            } else if (have != refused && left > 0) return@withLock have
            throw e
        }
        keep(t)
        t.access
    }

    /** Reads Trakt again: at most every half hour, unless [force]. False = it couldn't be reached. */
    suspend fun sync(force: Boolean = false): Boolean = syncLock.withLock {
        val s = state()
        if (_account.value == null || !force && now() - s.syncedAt < GAP) return true
        send()
        quietly {
            // Everything the first time and when asked for; else only the last month, where late additions turn up.
            val since = if (force || s.syncedAt == 0L) 0 else s.syncedAt - 30 * DAY
            val at = now()
            val seen = signedIn { t -> client.history(t, false, since) + client.history(t, true, since) }
            val list = signedIn { client.watchlist(it) }
            change { it.copy(watchlist = list.map { r -> r.key }, syncedAt = at).adding(seen) }
            markFilms()
            opened.forEach { (id, o) -> markEpisodes(id, o) }
        }
    }

    private fun TraktState.adding(seen: List<TraktSeen>): TraktState {
        val m = HashMap(movies)
        val e = episodes.mapValuesTo(HashMap()) { HashMap(it.value) }
        for (s in seen) {
            val k = tmdbKey(s.series, s.title, s.year) ?: continue
            if (!s.series) m[k] = maxOf(m[k] ?: 0, s.at)
            else if (s.season != null && s.number != null) e.getOrPut(k) { HashMap() }.merge("${s.season}x${s.number}", s.at, ::maxOf)
        }
        return copy(movies = m, episodes = e)
    }

    private suspend fun markFilms() = withContext(Dispatchers.Default) {
        val s = state()
        if (s.movies.isEmpty()) return@withContext
        val find = finder(s.movies)
        val mine = rows().filter { it.kind == Kind.MOVIE }.associateBy { it.itemId }
        save(films().mapNotNull { f ->
            val k = tmdbKey(false, f.name, f.year) ?: return@mapNotNull null
            find(k)?.takeIf { s.counts(k, it, mine[f.id]) }?.let { ProgressEntity(f.providerId, Kind.MOVIE, f.id, 0, 0, it, true) }
        })
    }

    fun episodesOf(id: Long): List<Episode>? = opened[id]?.episodes

    /** A series' page opened: its episodes watched elsewhere are marked. */
    suspend fun opened(id: Long, providerId: Long, name: String, year: Int?, episodes: List<Episode>) {
        val o = Opened(providerId, tmdbKey(true, name, year) ?: return, episodes)
        opened[id] = o
        if (_account.value != null) markEpisodes(id, o)
    }

    private suspend fun markEpisodes(id: Long, o: Opened) {
        val s = state()
        val seen = finder(s.episodes)(o.key) ?: return
        val mine = rows().filter { it.kind == Kind.SERIES && it.itemId == id }.associateBy { it.episode }
        save(o.episodes.mapNotNull { e ->
            val n = "${e.season}x${e.number}"
            seen[n]?.takeIf { s.counts("${o.key} $n", it, mine[e.remoteId]) }?.let { ProgressEntity(o.providerId, Kind.SERIES, id, 0, 0, it, true, e.remoteId) }
        })
    }

    /** Whether a play at [at] marks [mine] watched: not when it's been started, marked unwatched or cleared since. */
    private fun TraktState.counts(key: String, at: Long, mine: ProgressEntity?) =
        at > clearedAt && at > (unwatched[key] ?: 0) && (mine == null || !mine.completed && mine.updatedAt < at)

    /** [map]'s value for a library key: its year may be one off, and a title the playlist gives no year goes by name. */
    private fun <T> finder(map: Map<String, T>): (String) -> T? {
        val byName by lazy { map.entries.associate { it.key.substringBeforeLast('|') to it.value } }
        return { k -> map[k] ?: k.substringBeforeLast('|').let { n -> k.substringAfterLast('|').toIntOrNull()?.let { y -> map["$n|${y - 1}"] ?: map["$n|${y + 1}"] } ?: if (k.endsWith('|')) byName[n] else null } }
    }

    /** [row] was finished or marked watched here: on to Trakt, now or at the next sync. */
    suspend fun watched(row: ProgressEntity) {
        if (_account.value == null || !row.completed) return
        val play = title(row) ?: return
        val key = tmdbKey(play.series, play.name, play.year) ?: return
        val n = if (play.series) "${play.season ?: return}x${play.number ?: return}" else null
        var new = false
        change { s ->
            // The place is saved every half minute, through the credits too: one play.
            val last = if (n == null) s.movies[key] else s.episodes[key]?.get(n)
            new = last == null || play.at - last > AGAIN
            if (!new) s else s.adding(listOf(TraktSeen(play.series, play.name, play.year, play.season, play.number, play.at))).copy(pending = s.pending + play)
        }
        if (new) send()
    }

    /** [rows] were marked unwatched here, or taken out of Continue Watching. */
    suspend fun unwatched(rows: List<ProgressEntity>) {
        if (_account.value == null) return
        val keys = rows.mapNotNull { title(it) }.mapNotNull { p -> tmdbKey(p.series, p.name, p.year)?.let { if (p.series) "$it ${p.season}x${p.number}" else it } }
        if (keys.isNotEmpty()) change { s -> s.copy(unwatched = s.unwatched + keys.associateWith { now() }) }
    }

    /** The watch history was cleared on this TV. */
    suspend fun cleared() { if (_account.value != null) change { it.copy(clearedAt = now(), pending = emptyList()) } }

    /** Sends what's waiting, oldest first; without a connection it goes on waiting. */
    private suspend fun send() = sendLock.withLock {
        quietly {
            for (p in state().pending) {
                val year = tmdbKey(p.series, p.name, p.year)?.substringAfterLast('|')?.toIntOrNull()
                try {
                    val id = client.find(p.series, org.imdtv.iptvtv.data.source.subtitleQuery(p.name), year)
                    if (id != null) signedIn { client.add(it, p, id) } else Log.i(TAG, "Not on Trakt: ${p.name}")
                } catch (e: TraktException) { if (e.later || e.code == 401 || _account.value == null) throw e; Log.i(TAG, "Trakt refused ${p.name}: ${e.code}") }
                change { s -> s.copy(pending = s.pending - p) }
                pause(1_000) // Trakt takes one a second
            }
        }
    }

    /** False when [block] couldn't reach Trakt, or got something else than an answer. */
    private suspend fun quietly(block: suspend () -> Unit): Boolean = try { block(); true } catch (e: CancellationException) { throw e } catch (e: Exception) {
        Log.i(TAG, "Trakt: ${if (e is TraktException) e.message else e.javaClass.simpleName}"); false
    }

    private companion object {
        const val TAG = "IptvTrakt"
        const val DAY = 86_400_000L
        const val GAP = 30 * 60_000L
        const val AGAIN = 6 * 3_600_000L
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
