import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.imdtv.iptvtv.data.backup.*
import org.imdtv.iptvtv.data.sync.*
import org.junit.Assert.*
import org.junit.Test
import tv.ghostcable.desktop.*
import tv.ghostcable.desktop.Sync
import java.io.File

/** A TV as far as syncing goes, in the Android app's own words. */
private class PretendTv : AutoCloseable {
    val key = newSyncKey(); val web = MockWebServer(); var name = "Living Room TV"; val asked = ArrayList<String>()
    var now = SyncSnapshot(Backup(emptyList()), emptyList()); var mine = emptyList<SHistory>(); val got = ArrayList<SHistory>(); var knows = true
    init { web.dispatcher = object : Dispatcher() { override fun dispatch(r: RecordedRequest): MockResponse { asked += r.path!!.substringAfterLast('/')
        fun sealed(s: String) = MockResponse().setBody(Buffer().write(seal(key, s.toByteArray()))).setHeader("X-At", "5000")
        return when (r.path) {
            SyncPath.HELLO.path -> MockResponse()
            SyncPath.PAIR.path -> if (r.getHeader("X-Code") == "123456") MockResponse().setBody("abc ${key.hex()}") else MockResponse().setResponseCode(403)
            SyncPath.SNAPSHOT.path -> if (!knows) MockResponse().setResponseCode(403) else encodeSnapshot(now).let { s -> val h = sha256(s.toByteArray()); if (r.getHeader("X-Hash") == h) MockResponse().setResponseCode(304).setHeader("X-Hash", h) else sealed(s).setHeader("X-Hash", h) }
            else -> { got += decodeHistory(String(open(key, r.body.readByteArray()))); sealed(encodeHistory(mine)) } } } }; web.start() }
    val found get() = FoundTv(name, web.hostName, web.port)
    override fun close() = web.shutdown()
}
private class Box(override var config: Config) : Synced { val said = ArrayList<String>(); var active: Int? = null
    override fun set(f: (Config) -> Config) { config = f(config) }
    override fun followedTo(c: Config, gone: Set<String>, active: Int?) { config = c.copy(places = config.places); this.active = active }
    override fun say(text: String) { said += text }; override fun ui(f: () -> Unit) = f() }
private class PretendStore : SyncStore { val l = LinkedHashMap<String, Triple<String, String, String>>(); var n = 0
    override suspend fun syncFiles() = l.map { (i, f) -> SyncFile(f.first, i, f.third) }; override suspend fun readSync(id: String) = l[id]!!.second
    override suspend fun writeSync(name: String, text: String, id: String?) { l[id ?: "f${++n}"] = Triple(name, text, "t${++n}") }; override suspend fun deleteSync(id: String) { l.remove(id) } }

class SyncTest {
    private val xtream = BPlaylist("Main", "XTREAM", "http://tv.example:80", listOf(BEpgSource("http://g/x")), listOf(BCategory("LIVE", "7", true), BCategory("LIVE", "8", false)), listOf(BFavourite("LIVE", "11"), BFavourite("MOVIE", "22"), BFavourite("SERIES", "33")), hiddenChannels = listOf("12"))
    private val m3u = BPlaylist("List", "M3U", org.imdtv.iptvtv.data.security.m3uBackupUrl("http://l.example/get.php?username=bob&password=p%26w&type=m3u"))
    private fun saved(p: Playlist) = p.saved()
    private fun prefs() = LockedFile(File.createTempFile("sync", ".json").apply { delete() })
    private fun sync(b: Box, store: SyncStore? = null, file: LockedFile = prefs()) = Sync(b, CoroutineScope(Dispatchers.Unconfined), file, { store }, OkHttpClient())

    @Test fun playlistsComeWithTheirLoginsAndWhatIsHiddenAndOnesMadeHereStay() {
        val mine = Playlist("own", "Mine", PlaylistType.M3U, "http://own/x.m3u", "", "", ""); val old = Playlist("was", "Old name", PlaylistType.XTREAM, "http://tv.example:80/", "ann", "before", "")
        val c = Config(playlists = listOf(saved(mine), saved(old)), favourites = setOf("was/live/1", "own/live/5"), hidden = setOf("was/cat/1"))
        val (n, ids, cannot) = mirrored(c, SyncSnapshot(Backup(listOf(xtream, m3u, BPlaylist("Plex", "PLEX", "http://p"), BPlaylist("Off", "M3U", "http://o", enabled = false))), listOf(SLogin("ann", "secret"), SLogin("bob", "p&w"), null, null)), emptySet()) { "new" }
        val l = n.playlists.map { it.opened() }
        assertEquals(listOf("was", "new", "own"), l.map { it.id }); assertEquals(listOf("Plex"), cannot); assertEquals(setOf("was", "new"), ids)
        assertFalse("bob" in m3u.url); assertEquals("secret", l[0].password); assertEquals("Main", l[0].name); assertTrue(l[1].url, "username=bob" in l[1].url && "password=p%26w" in l[1].url)
        assertEquals(setOf("was/live/11", "was/movie/22", "was/series/33", "own/live/5"), n.favourites); assertEquals(setOf("was/cat/7", "was/live/12"), n.hidden)
        // The TV takes one off: it goes here too, and only that one.
        val again = mirrored(n, SyncSnapshot(Backup(listOf(xtream)), listOf(SLogin("ann", "secret"))), ids).first
        assertEquals(listOf("was", "own"), again.playlists.map { it.id })
        // Nothing new: the same playlists, not loaded again.
        assertEquals(again, mirrored(again, SyncSnapshot(Backup(listOf(xtream)), listOf(SLogin("ann", "secret"))), setOf("was")).first)
    }

    @Test fun whatWasWatchedGoesBothWaysAndTheNewerStands() {
        val p = saved(Playlist("a", "A", PlaylistType.XTREAM, "http://tv", "ann", "x", ""))
        val c = Config(playlists = listOf(p), places = mapOf("a/movie/1" to Place(60_000, 600_000, 100), "a/episode/9" to Place(590_000, 600_000, 300, "77"), "rec/1" to Place(1, 2, 900), "a/movie/old" to Place(1, 600_000, 10)))
        val out = history(c, 50).single(); assertEquals("ann", out.username)
        assertEquals(setOf(BProgress("MOVIE", "1", "", 60_000, 600_000, 100, false), BProgress("SERIES", "77", "9", 600_000, 600_000, 300, true)), out.progress.toSet())
        val theirs = SHistory("XTREAM", "http://tv", "ann", listOf(BProgress("MOVIE", "1", "", 90_000, 600_000, 200, false), BProgress("SERIES", "77", "9", 5, 600_000, 200, false), BProgress("SERIES", "77", "10", 7, 600_000, 400, false)), emptyList())
        val m = merged(c, listOf(theirs, SHistory("XTREAM", "http://tv", "someone else", theirs.progress, emptyList())))
        assertEquals(90_000L, m["a/movie/1"]!!.at); assertEquals(590_000L, m["a/episode/9"]!!.at); assertEquals(Place(7, 600_000, 400, "77"), m["a/episode/10"]); assertEquals(5, m.size)
    }

    @Test fun pairsOverTheHomeNetworkAndKeepsInStep() = runBlocking { PretendTv().use { tv ->
        val b = Box(Config()); val s = sync(b); tv.now = SyncSnapshot(Backup(listOf(xtream)), listOf(SLogin("ann", "secret")), 0)
        tv.mine = listOf(SHistory("XTREAM", xtream.url, "ann", listOf(BProgress("MOVIE", "22", "", 50_000, 600_000, 900, false)), emptyList()))
        assertTrue(s.hello(tv.found)); assertFalse(s.pair(tv.found, "000000")); assertTrue(s.pair(tv.found, "123 456"))
        s.pull(); val id = b.config.playlists.single().id; assertNull(s.problem); assertEquals("secret", b.config.playlists.single().opened().password); assertEquals(0, b.active); assertEquals(50_000L, b.config.places["$id/movie/22"]!!.at)
        b.set { it.copy(places = it.places + ("$id/movie/23" to Place(70_000, 600_000, System.currentTimeMillis()))) }; s.tell(); assertTrue(tv.got.any { h -> h.progress.any { it.remoteId == "23" && it.positionMs == 70_000L } })
        tv.now = SyncSnapshot(Backup(emptyList()), emptyList()); s.pull(); assertTrue(b.config.playlists.isEmpty())
        tv.knows = false; s.pull(); assertTrue(s.problem!!, "no longer knows" in s.problem!!); s.stop(); assertNull(s.followed)
    } }

    @Test fun theKeyIsNotReadableAndItFollowsAgainAfterARestart() = runBlocking { PretendTv().use { tv -> val f = File.createTempFile("sync", ".json").apply { delete() }
        sync(Box(Config()), file = LockedFile(f)).pair(tv.found, "123456"); assertFalse(tv.key.hex() in f.readText()); assertEquals("Living Room TV", sync(Box(Config()), file = LockedFile(f)).followed?.name) } }

    @Test fun throughGoogleDriveWithACode() = runBlocking {
        val code = newSyncCode(); val key = codeKey(code).unhex(); val store = PretendStore(); val b = Box(Config()); val s = sync(b, store)
        assertFalse(s.pairByCode(code))
        val snapshot = encodeSnapshot(SyncSnapshot(Backup(listOf(xtream)), listOf(SLogin("ann", "secret")), 0)); val theirs = listOf(SHistory("XTREAM", xtream.url, "ann", listOf(BProgress("MOVIE", "22", "", 50_000, 600_000, 900, false)), emptyList()))
        store.writeSync(masterFile(codeId(code)), sealPacket(key, DrivePacket("Den", 1_000, snapshot, theirs)), null)
        assertTrue(s.pairByCode(code.chunked(5).joinToString("-").lowercase())); s.pull(); assertNull(s.problem); assertEquals("Den", s.followed!!.name)
        val id = b.config.playlists.single().id; assertEquals(50_000L, b.config.places["$id/movie/22"]!!.at)
        b.set { it.copy(places = it.places + ("$id/movie/23" to Place(70_000, 600_000, 2_000))) }; s.tell()
        val left = openPacket(key, store.l.values.single { it.first == boxFile(codeId(code)) }.second); assertTrue(left.history.single().progress.any { it.remoteId == "23" })
        // Somebody else's file under that name is not taken.
        store.l.entries.first().let { it.setValue(Triple(it.value.first, sealPacket(newSyncKey(), DrivePacket("X", 9_000, encodeSnapshot(SyncSnapshot(Backup(emptyList()), emptyList())))), "later")) }; s.pull()
        assertEquals(1, b.config.playlists.size); assertNotNull(s.problem)
        s.stop(); assertEquals(1, store.l.size)
    }

    @Test fun aSmallRecordingIsOnlyTakenWhenWhole() { assertTrue(Shrink.sound(1000, 500, 3_600_000, 3_590_000)); assertFalse(Shrink.sound(1000, 950, 3_600_000, 3_600_000)); assertFalse(Shrink.sound(1000, 0, 3_600_000, 3_600_000)); assertFalse(Shrink.sound(1000, 500, 3_600_000, 3_000_000)) }
    @Test fun aNameWithOddLettersSurvivesTheWayToTheDrive() { val u = okhttp3.HttpUrl.Companion.run { driveStream("1AbC_-x/123/News: a/b %20 é?.ts").url.toHttpUrl() }; assertEquals("1AbC_-x", u.pathSegments[0]); assertEquals("News: a/b %20 é?.ts", u.pathSegments[1]) }
}
