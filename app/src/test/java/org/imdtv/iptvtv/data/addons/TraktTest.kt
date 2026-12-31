package org.imdtv.iptvtv.data.addons

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.imdtv.iptvtv.data.db.ProgressEntity
import org.imdtv.iptvtv.data.db.TitleRow
import org.imdtv.iptvtv.data.model.Episode
import org.imdtv.iptvtv.data.model.Kind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TraktTest {
    @get:Rule val dir = TemporaryFolder()
    private val server = MockWebServer()
    private val day = 86_400_000L
    private var now = java.time.Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()
    /** path (no query) → answers in turn, the last one kept. */
    private val answers = HashMap<String, ArrayDeque<MockResponse>>()
    private val asked = ArrayList<Pair<String, String>>()
    private val saved = LinkedHashMap<Triple<Kind, Long, String>, ProgressEntity>()
    private val films = ArrayList<TitleRow>()

    private fun on(path: String, vararg r: MockResponse) { answers[path] = ArrayDeque(r.toList()) }
    private fun body(s: String) = MockResponse().setBody(s)
    private fun posts() = asked.filter { it.first == "/sync/history" }.map { it.second }

    @Before fun serve() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                synchronized(asked) { asked += path to request.body.readUtf8() }
                val q = answers[path] ?: return MockResponse().setBody("[]")
                return if (q.size > 1) q.removeFirst() else q.first()
            }
        }
        on("/oauth/device/code", body("""{"device_code":"d","user_code":"ABCD1234","verification_url":"https://auth.trakt.tv/activate","expires_in":600,"interval":5}"""))
        on("/oauth/device/token", MockResponse().setResponseCode(400), body(token("a1", "r1")))
        on("/users/settings", body("""{"user":{"username":"sam"}}"""))
        on("/sync/history", body("""{"added":{"movies":1,"episodes":0}}"""))
    }
    @After fun stop() = server.shutdown()

    private fun token(a: String, r: String) = """{"access_token":"$a","refresh_token":"$r","expires_in":604800}"""
    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("trakt", 0)
    private fun trakt() = Trakt(TraktClient(OkHttpClient(), "id", server.url("/"), server.url("/")), prefs, java.io.File(dir.root, "trakt.json"),
        films = { films }, rows = { saved.values.toList() }, save = { l -> l.forEach { saved[Triple(it.kind, it.itemId, it.episode)] = it } },
        title = { r -> if (r.kind == Kind.MOVIE) films.find { it.id == r.itemId }?.let { TraktPlay(false, it.name, it.year, null, null, r.updatedAt) }
            else TraktPlay(true, "EN - The Office", 2005, 1, 2, r.updatedAt) },
        now = { now }, pause = { })
    private suspend fun connected() = trakt().also { assertTrue(it.connect { }) }
    private fun film(id: Long, name: String, year: Int?) = TitleRow(id, 1, name, year, 0)
    private fun row(id: Long, done: Boolean, at: Long = now, kind: Kind = Kind.MOVIE, episode: String = "") = ProgressEntity(1, kind, id, 0, 0, at, done, episode)

    @Test fun signsInByCode() = runTest {
        val t = trakt()
        assertNull(t.account.value)
        var code: DeviceCode? = null
        assertTrue(t.connect { code = it })
        assertEquals("ABCD1234", code!!.code)
        assertEquals("sam", t.account.value)
        assertEquals("sam", trakt().account.value) // kept over a restart
    }

    @Test fun aRefusedCodeEndsTheSignIn() = runTest {
        on("/oauth/device/token", MockResponse().setResponseCode(418))
        val t = trakt()
        assertFalse(t.connect { })
        assertNull(t.account.value)
    }

    @Test fun filmsWatchedOnTraktAreWatchedHere() = runTest {
        films += listOf(film(1, "EN - Alien (1979)", null), film(2, "DE - Alien (1979)", null), film(3, "Alien (2019)", null), film(4, "Heat", null), film(5, "Dune", 2022))
        saved[Triple(Kind.MOVIE, 4L, "")] = row(4, false) // being watched again since
        on("/sync/history/movies", body("""[
            {"watched_at":"2026-12-20T20:00:00.000Z","type":"movie","movie":{"title":"Alien","year":1979,"ids":{"trakt":1}}},
            {"watched_at":"2026-12-19T20:00:00.000Z","type":"movie","movie":{"title":"Heat","year":1995,"ids":{"trakt":2}}},
            {"watched_at":"2026-12-19T20:00:00.000Z","type":"movie","movie":{"title":"Dune","year":2021,"ids":{"trakt":3}}}]""").setHeader("X-Pagination-Page-Count", "1"))
        connected().sync(force = true)
        assertEquals(setOf(1L, 2L, 5L), saved.values.filter { it.completed }.map { it.itemId }.toSet())
        assertEquals(java.time.Instant.parse("2026-12-20T20:00:00Z").toEpochMilli(), saved[Triple(Kind.MOVIE, 1L, "")]!!.updatedAt)
    }

    @Test fun everyPageIsRead() = runTest {
        films += listOf(film(1, "Alien", 1979), film(2, "Heat", 1995))
        on("/sync/history/movies", body("""[{"watched_at":"2026-12-20T20:00:00.000Z","movie":{"title":"Alien","year":1979}}]""").setHeader("X-Pagination-Page-Count", "2"),
            body("""[{"watched_at":"2026-12-20T20:00:00.000Z","movie":{"title":"Heat","year":1995}}]""").setHeader("X-Pagination-Page-Count", "2"))
        connected().sync(force = true)
        assertEquals(2, saved.size)
    }

    @Test fun episodesWatchedOnTraktAreWatchedOnceTheSeriesIsKnown() = runTest {
        on("/sync/history/episodes", body("""[{"watched_at":"2026-12-20T20:00:00.000Z","episode":{"season":1,"number":2},"show":{"title":"The Office","year":2005}}]"""))
        val t = connected()
        t.sync(force = true)
        t.opened(7, 1, "EN - The Office", 2005, listOf(ep("e1", 1, 1), ep("e2", 1, 2)))
        assertEquals(listOf("e2"), saved.values.filter { it.completed }.map { it.episode })
    }
    private fun ep(id: String, s: Int, n: Int) = Episode(remoteId = id, season = s, number = n, title = "", plot = null, thumb = null, durationSecs = null, streamUrl = "")

    @Test fun aFinishedFilmIsSentOnce() = runTest {
        films += film(1, "DE - Der Untergang (2004)", null)
        on("/search/movie/exact", body("""[{"type":"movie","movie":{"title":"Untergang","year":1960,"ids":{"trakt":5}}},{"type":"movie","movie":{"title":"Downfall","year":2004,"ids":{"trakt":489}}}]"""))
        val t = connected()
        t.watched(row(1, true)); now += 30_000; t.watched(row(1, true)) // saved again during the credits
        assertEquals(1, posts().size)
        assertTrue(posts()[0], "\"trakt\":489" in posts()[0] && "2026-12-27T12:00:00Z" in posts()[0])
        now += day; t.watched(row(1, true)) // watched again another day
        assertEquals(2, posts().size)
    }

    @Test fun anEpisodeIsSentByItsNumbers() = runTest {
        on("/search/show/exact", body("""[{"type":"show","show":{"title":"The Office","year":2005,"ids":{"trakt":2302}}}]"""))
        connected().watched(row(7, true, kind = Kind.SERIES, episode = "e2"))
        val p = kotlinx.serialization.json.Json.parseToJsonElement(posts().single())
        assertEquals("""{"shows":[{"ids":{"trakt":2302},"seasons":[{"number":1,"episodes":[{"number":2,"watched_at":"2026-12-27T12:00:00Z"}]}]}]}""", p.toString())
    }

    @Test fun anUnknownFilmIsNotSent() = runTest {
        films += film(1, "Alien (1979)", null)
        on("/search/movie/exact", body("""[{"type":"movie","movie":{"title":"Alien","year":2019,"ids":{"trakt":9}}}]"""))
        connected().watched(row(1, true))
        assertEquals(0, posts().size)
    }

    @Test fun offlineItWaitsForTheNextSync() = runTest {
        films += film(1, "Alien", 1979)
        on("/search/movie/exact", MockResponse().setResponseCode(503), body("""[{"type":"movie","movie":{"title":"Alien","year":1979,"ids":{"trakt":295}}}]"""))
        connected().watched(row(1, true))
        assertEquals(0, posts().size)
        trakt().sync(force = true) // after a restart
        assertEquals(1, posts().size)
    }

    @Test fun markedUnwatchedHereStaysSo() = runTest {
        films += film(1, "Alien", 1979)
        on("/sync/history/movies", body("""[{"watched_at":"2026-12-20T20:00:00.000Z","movie":{"title":"Alien","year":1979}}]"""))
        val t = connected()
        t.sync(force = true); saved.clear()
        t.unwatched(listOf(row(1, false))); t.sync(force = true)
        assertEquals(0, saved.size)
    }

    @Test fun aSeriesTakenOutOfContinueWatchingStaysOut() = runTest {
        on("/sync/history/episodes", body("""[{"watched_at":"2026-12-20T20:00:00.000Z","episode":{"season":1,"number":2},"show":{"title":"The Office","year":2005}}]"""))
        val t = connected()
        t.opened(7, 1, "EN - The Office", 2005, listOf(ep("e2", 1, 2)))
        t.sync(force = true)
        val had = saved.values.toList(); assertEquals(1, had.size)
        saved.clear(); t.unwatched(had); t.sync(force = true)
        assertEquals(0, saved.size)
    }

    @Test fun clearedHistoryStaysCleared() = runTest {
        films += film(1, "Alien", 1979)
        on("/sync/history/movies", body("""[{"watched_at":"2026-12-20T20:00:00.000Z","movie":{"title":"Alien","year":1979}}]"""))
        val t = connected()
        t.sync(force = true); saved.clear(); t.cleared(); t.sync(force = true)
        assertEquals(0, saved.size)
    }

    @Test fun watchlistKeepsTraktsOrderOnce() = runTest {
        on("/sync/watchlist/movies/added/desc", body("""[{"type":"show","show":{"title":"Fool Night","year":2026}},{"type":"movie","movie":{"title":"Heat","year":1995}}]"""))
        on("/sync/watchlist/shows/added/desc", body("""[{"type":"show","show":{"title":"Fool Night","year":2026}}]"""))
        val t = connected(); t.sync(force = true)
        assertEquals(listOf(TmdbRef(true, "SERIES|fool night|2026"), TmdbRef(false, "MOVIE|heat|1995")), t.watchlist.value)
    }

    @Test fun anOldSignInIsRenewedAndTheNewOneKept() = runTest {
        on("/oauth/token", body(token("a2", "r2")), body(token("a3", "r3")))
        val t = connected()
        now += 7 * day; t.sync(force = true)
        assertTrue(asked.any { it.first == "/oauth/token" && "\"r1\"" in it.second })
        now += 7 * day; trakt().sync(force = true)
        assertTrue(asked.any { it.first == "/oauth/token" && "\"r2\"" in it.second }) // each renewal works once only
    }

    @Test fun aRefusedRenewalAsksToSignInAgain() = runTest {
        on("/oauth/token", MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}"""))
        val t = connected()
        now += 7 * day; t.sync(force = true)
        assertNull(t.account.value)
    }

    @Test fun noNetworkKeepsTheSignIn() = runTest {
        on("/oauth/token", MockResponse().setResponseCode(503))
        val t = connected()
        now += 7 * day
        assertFalse(t.sync(force = true))
        assertEquals("sam", t.account.value)
    }

    @Test fun disconnectForgetsEverything() = runTest {
        on("/sync/watchlist/movies/added/desc", body("""[{"type":"movie","movie":{"title":"Heat","year":1995}}]"""))
        val t = connected(); t.sync(force = true); t.disconnect()
        assertNull(t.account.value); assertEquals(emptyList<TmdbRef>(), t.watchlist.value)
        assertTrue(asked.any { it.first == "/oauth/revoke" })
        assertFalse(java.io.File(dir.root, "trakt.json").exists()); assertTrue(prefs.all.isEmpty())
    }

    @Test fun notConnectedNothingIsAsked() = runTest {
        films += film(1, "Alien", 1979)
        val t = trakt()
        t.watched(row(1, true)); t.sync(force = true); t.unwatched(listOf(row(1, false)))
        assertEquals(0, asked.size)
    }
}
