import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.imdtv.iptvtv.data.model.*
import tv.ghostcable.desktop.*
import java.io.File
import kotlin.test.*

class DesktopTest {
    private val dir: File = kotlin.io.path.createTempDirectory("ghost").toFile()
    private fun channel(id: String, name: String, tvg: String? = null) = Channel(id, "1", name, null, null, tvg, "http://x/$id")
    private fun t(ms: Long) = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(ms)) + " +0000"

    @Test fun theCatalogueComesBackAsSaved() {
        val c = Catalogue(listOf(Category("1", "News é", Kind.LIVE)), listOf(channel("a", "One", "x").copy(number = 7, epgShiftMinutes = 60, radio = true)), listOf(Category("2", "M", Kind.MOVIE)), listOf(Movie("m", null, "Film", "p", 2024, 7.5, "u", 5L)),
            emptyList(), listOf(Series("s", "3", "Show", null, null, null)), listOf("http://epg"), 99)
        val f = File(dir, "c"); CatalogueFile.write(f, c); val r = CatalogueFile.read(f)!!
        assertEquals(c.channels, r.channels); assertEquals(c.movies, r.movies); assertEquals(c.series, r.series); assertEquals(c.liveCategories, r.liveCategories); assertEquals(c.epgUrls, r.epgUrls); assertEquals(99, r.loadedAt)
        f.writeText("junk"); assertNull(CatalogueFile.read(f))
    }

    @Test fun guideFindsChannelsByIdThenByNameAndSurvivesACutOffFile() {
        val now = 1_800_000_000_000L; val h = 3_600_000L
        val xml = """<tv><channel id="BBC1.uk"><display-name>BBC One</display-name></channel><channel id="sky"><display-name>Sky News</display-name></channel>""" +
            """<programme start="${t(now - h)}" stop="${t(now + h)}" channel="bbc1.UK"><title>Early</title></programme><programme start="${t(now + h / 2)}" stop="${t(now + 2 * h)}" channel="BBC1.uk"><title>Late</title></programme>""" +
            """<programme start="${t(now - h)}" stop="${t(now + h)}" channel="sky"><title>News &amp; more</title></programme><programme start="${t(now + 90 * h)}" stop="${t(now + 91 * h)}" channel="sky"><title>Far</title></programme><prog"""
        val one = channel("1", "First", "bbc1.uk"); val sky = channel("2", "UK: Sky News HD")
        val g = readGuides(listOf { xml.byteInputStream() }, listOf(one, sky, channel("3", "None")), now)
        assertEquals("Early", g.at(one, now)?.title); assertEquals(now + h / 2, g.at(one, now)?.stop) // cut where the next begins
        assertEquals("Late", g.next(one, now)?.title); assertEquals("Late", g.at(one, now + h)?.title); assertNull(g.at(one, now + 3 * h))
        assertEquals(listOf("News & more"), g.day(sky).map { it.title }); assertEquals(2, g.channels)
    }

    @Test fun anM3uFileOnThisPcLoads() = runBlocking {
        val m3u = File(dir, "my list.m3u").apply { writeText("#EXTM3U\n#EXTINF:-1 group-title=\"News\",Chan\nhttp://h/live.ts\n#EXTINF:-1 group-title=\"Films\",Film\nhttp://h/f.mp4\n#EXTINF:-1,Show S01E02\nhttp://h/s.mkv\n") }
        val c = Library(Playlist("p", "n", PlaylistType.M3U, fileLink(m3u), "", "", ""), false, File(dir, "x").apply { mkdirs() }).load {}
        assertEquals(listOf("Chan"), c.channels.map { it.name }); assertEquals(listOf("Film"), c.movies.map { it.name }); assertEquals(listOf("Show"), c.series.map { it.name })
    }

    @Test fun profilesKeepTheirOwnAndNobodyIsLockedOut() {
        var c = Config(favourites = setOf("p/live/1"), places = mapOf("p/movie/2" to Place(1, 9, 1)), teams = setOf("t"), volume = 40).withMain().withProfile(" Sam ").withProfile("")
        val sam = c.profiles.last(); assertEquals(listOf("Main", "Sam"), c.profiles.map { it.name }); assertNotEquals(c.profiles[0].colour, sam.colour); assertTrue(c.asksWho()); assertFalse(c.copy(askProfile = false).asksWho())
        c = c.switchedTo(sam.id); assertEquals(Own(), c.own()); assertEquals(40, c.volume); c = c.copy(favourites = setOf("p/live/7"))
        c = c.switchedTo("main"); assertEquals(setOf("p/live/1"), c.favourites); assertEquals(setOf("t"), c.teams); assertEquals(c, c.switchedTo("main")); assertEquals(c, c.switchedTo("nobody"))
        assertEquals(setOf("p/live/7"), c.switchedTo(sam.id).favourites)
        c = c.withPin(sam.id, "1234"); assertTrue(org.imdtv.iptvtv.data.parental.Pin.matches("1234", c.profiles.last().pin)); assertFalse("1234" in ConfigFile(File(dir, "c.json")).let { it.write(c); File(dir, "c.json").readText() })
        assertFalse(c.pinAllowed("main")); assertNull(c.withPin("main", "1111").profiles[0].pin); assertTrue(c.switchedTo(sam.id).copy(askProfile = false).asksWho())
        assertFalse(c.deleteAllowed("main")); assertFalse(c.switchedTo(sam.id).deleteAllowed("main")); assertEquals(1, c.withoutProfile(sam.id).profiles.size); assertFalse(c.withoutProfile(sam.id).asksWho())
        assertEquals(c, ConfigFile(File(dir, "c.json")).read()); assertEquals(Own(favourites = setOf("q/live/1")), Own(setOf("p/live/1", "q/live/1"), mapOf("p/x" to Place(1, 1, 1)), mapOf("p" to "1")).without("p"))
        repeat(10) { c = c.withProfile("x$it") }; assertEquals(MAX_PROFILES, c.profiles.size); assertEquals(MAX_PROFILES, c.profiles.map { it.colour }.distinct().size)
    }

    @Test fun whatIsHiddenIsGoneFromLiveTvOnly() {
        fun ch(id: String, cat: String?) = Channel(id, cat, id, null, null, null, "u")
        val c = Catalogue(listOf(Category("1", "News", Kind.LIVE), Category("2", "Sport", Kind.LIVE)), listOf(ch("a", "1"), ch("b", "2"), ch("c", "2"), ch("d", null)), emptyList(), listOf(Movie("a", "1", "Film", null, null, null, null)), emptyList(), emptyList(), emptyList(), 0)
        assertSame(c, visible(c, "p", setOf("other/cat/1")))
        val v = visible(c, "p", setOf("p/cat/1", "p/live/b")); assertEquals(listOf("c", "d"), v.channels.map { it.remoteId }); assertEquals(listOf("2"), v.liveCategories.map { it.remoteId }); assertEquals(1, v.movies.size)
        assertEquals(listOf("a", "b", "c"), visible(c, "p", setOf("p/cat/")).channels.map { it.remoteId })
    }

    @Test fun helpMeChoosePicksFromThePlaylistsOwnWords() {
        fun m(id: String, cat: String, name: String, y: Int?, r: Double) = Movie(id, cat, name, null, y, r, null)
        val c = Catalogue(emptyList(), emptyList(), listOf(Category("1", "EN | Comedy", Kind.MOVIE), Category("2", "Action", Kind.MOVIE)), listOf(m("1", "1", "Low (2024)", 2024, 5.0), m("2", "1", "High", 2025, 8.0), m("3", "2", "Bang", 2025, 9.0), m("4", "1", "Old", 1980, 9.5), m("5", "1", "High 4K", 2025, 7.0)), emptyList(), emptyList(), emptyList(), 0)
        val a = org.imdtv.iptvtv.ui.vod.Answers(mood = org.imdtv.iptvtv.ui.vod.Mood.FUNNY, age = org.imdtv.iptvtv.ui.vod.Age.NEW); assertEquals(listOf("2", "1"), Choose.own(c, a, 2026).map { it.id })
        assertEquals("Something Funny", words(a.mood.label)); assertTrue(org.imdtv.iptvtv.ui.vod.Question.entries.all { words(it.text).isNotEmpty() })
    }

    @Test fun aChosenTimeZoneMovesTheClockAndSurvives() {
        val own = java.util.TimeZone.getDefault(); val f = File(dir, "zone.json")
        try {
            org.imdtv.iptvtv.data.settings.AppZone.apply("Asia/Tokyo"); assertEquals(java.time.LocalDate.of(2027, 1, 16), dayOf(1_800_028_800_000L)) // 16:00 UTC on the 15th
            ConfigFile(f).write(Config(timeZone = "Asia/Tokyo")); assertEquals("Asia/Tokyo", ConfigFile(f).read().timeZone)
        } finally { org.imdtv.iptvtv.data.settings.AppZone.apply(""); java.util.TimeZone.setDefault(own) }
    }

    @Test fun oneReleaseForAllCountsAsAnUpdate() = runBlocking {
        val s = MockWebServer(); s.start()
        fun rel(tag: String, draft: Boolean = false) = """{"tag_name":"$tag","draft":$draft,"html_url":"https://github.com/x/$tag"}"""
        s.enqueue(MockResponse().setBody("[${rel("windows-v9.0.0")},${rel("v0.10.0")},${rel("v0.9.0")},${rel("v7.0.0", true)}]"))
        assertEquals("0.10.0", newerVersion("0.9.0", s.url("/").toString())?.version)
        s.enqueue(MockResponse().setBody("[${rel("windows-v9.0.0")},${rel("v0.1.0")}]")); assertNull(newerVersion("0.1.0", s.url("/").toString())); s.shutdown()
    }

    @Test fun whatVlcReadsNeverLeadsAroundTheVpn() {
        val at = "https://cdn.example/a/list.m3u8?x=1".toHttpUrl()
        val t = Relay.turned("#EXTM3U\r\n#EXT-X-KEY:METHOD=AES-128,URI=\"/key\"\n#EXT-X-MAP:URI=\"data:text/plain,a\"\nseg.ts\n\nhttp://other.example/b.ts\nrtmp://x/y\n", at) { "<$it>" }
        assertEquals("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"<https://cdn.example/key>\"\n#EXT-X-MAP:URI=\"data:text/plain,a\"\n<https://cdn.example/a/seg.ts>\n\n<http://other.example/b.ts>\nhttp://127.0.0.1:1/\n", t)
        val s = MockWebServer(); s.start(); val asked = ArrayList<String>()
        val relay = Relay { id -> asked += id; okhttp3.OkHttpClient() }; val http = okhttp3.OkHttpClient()
        fun get(url: String, range: String? = null) = http.newCall(okhttp3.Request.Builder().url(url).apply { range?.let { header("Range", it) } }.build()).execute().use { Triple(it.code, it.body!!.string(), it.header("Content-Range")) }
        // A playlist that was moved: its links count from where it is now.
        s.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/deep/er/list.m3u8")); s.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:5,\none.ts\n")); s.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 2-4/9").setBody("abc"))
        val r = org.imdtv.iptvtv.data.source.StreamRequest(s.url("/list.m3u8").toString(), mapOf("User-Agent" to "Box"), "v1"); val url = relay.url(r)
        assertTrue(url.startsWith("http://127.0.0.1:") && url.endsWith("/list.m3u8")); val seg = get(url).second.lines()[2]; assertTrue(seg.startsWith("http://127.0.0.1:"), seg)
        assertEquals(Triple(206, "abc", "bytes 2-4/9"), get(seg, "bytes=2-4")); assertEquals(listOf("v1", "v1"), asked)
        s.takeRequest(); s.takeRequest(); s.takeRequest().let { assertEquals("/deep/er/one.ts", it.path); assertEquals("Box", it.getHeader("User-Agent")) }
        // No word, no way in; and a kind of playlist whose links it can't be sure of isn't passed on.
        assertEquals(403, get(url.replace(Regex("(:\\d+/)\\w+"), "$1nope")).first); s.enqueue(MockResponse().setBody("<?xml version=\"1.0\"?><MPD></MPD>")); assertEquals(415, get(url).first)
        assertEquals(4, s.requestCount); s.shutdown()
    }

    @Test fun aPlaylistWithAVpnNeverGoesWithoutIt() {
        val s = MockWebServer(); s.start(); val lib = Library(Playlist("p", "n", PlaylistType.M3U, s.url("/l.m3u").toString(), "", "", "", "", "gone"), false, dir)
        val e = kotlin.runCatching { runBlocking { lib.load {} } }.exceptionOrNull()!!; assertEquals(words(org.imdtv.iptvtv.R.string.vpn_missing), plainError(e)); assertEquals(0, s.requestCount); s.shutdown()
        assertEquals("gone", lib.stream("http://h/1.ts").vpnId); assertTrue(kotlin.runCatching { Net.forVlc(lib.stream("rtmp://h/1")) }.isFailure); assertTrue(Net.forVlc(lib.stream("http://h/1.ts")).first.startsWith("http://127.0.0.1:"))
        val f = File(dir, "vpns-test.json"); LockedFile(f).edit().putString("a", "PrivateKey").putString("b", "x").remove("b").commit(); assertFalse("PrivateKey" in f.readText()); assertEquals(mapOf("a" to "PrivateKey"), LockedFile(f).all)
        assertEquals("v", Playlist("p", "n", PlaylistType.M3U, "u", "", "", "", "", "v").saved().opened().vpn)
    }

    @Test fun tilesFillTheWindowWithoutLyingOnEachOther() {
        for (large in listOf(false, true)) for (n in 1..4) for (main in 0 until n) { val l = (0 until n).map { tilePlace(it, n, large, main) }
            assertTrue(l.all { (x, y, w, h) -> x >= 0 && y >= 0 && x + w <= 1.0001f && y + h <= 1.0001f && w > 0 && h > 0 })
            for (a in 0 until n) for (b in 0 until a) { val (ax, ay, aw, ah) = l[a]; val (bx, by, bw, bh) = l[b]; assertTrue(ax + aw <= bx + .0001f || bx + bw <= ax + .0001f || ay + ah <= by + .0001f || by + bh <= ay + .0001f, "$n $large $main: $a on $b") } }
    }

    @Test fun loginsAreNotPlainAndSettingsSurviveDamage() {
        val p = Playlist("p", "n", PlaylistType.XTREAM, "http://h", "someone", "s3cret!", "")
        val f = File(dir, "config.json"); ConfigFile(f).write(Config(listOf(p.saved())))
        assertFalse("s3cret!" in f.readText()); assertEquals(p, ConfigFile(f).read().playlists.single().opened())
        f.writeText("{broken"); assertEquals(Config(), ConfigFile(f).read()); assertTrue(File(dir, "config.bad.json").exists())
    }

    @Test fun catchUpSettingsAreKeptAndTheirGuideGoesBackFurther() {
        val h = 3_600_000L; val now = 1_800_000_000_000L; val f = File(dir, "k")
        val back = channel("1", "One", "a").copy(archiveDays = 2, catchupSource = "shift|"); val plain = channel("2", "Two", "b")
        CatalogueFile.write(f, Catalogue(emptyList(), listOf(back, plain), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), 1)); assertEquals(listOf(back, plain), CatalogueFile.read(f)!!.channels)
        val xml = "<tv>" + listOf("a", "b").joinToString("") { c -> listOf(30, 60).joinToString("") { n -> """<programme start="${t(now - n * h)}" stop="${t(now - n * h + h)}" channel="$c"><title>$n</title></programme>""" } } + "</tv>"
        val g = readGuides(listOf { xml.byteInputStream() }, listOf(back, plain), now)
        assertEquals(listOf("30"), g.day(back).map { it.title }); assertEquals(emptyList(), g.day(plain))
    }

    @Test fun pastLinksFollowThePlaylistsKind() = runBlocking {
        val lib = Library(Playlist("p", "n", PlaylistType.M3U, "http://h/l.m3u", "", "", ""), false, dir)
        val c = channel("1", "One").copy(streamUrl = "http://h/one.ts|User-Agent=x", archiveDays = 3)
        assertTrue(lib.past(c, 1_700_000_000_000, 1_700_003_600_000).single().let { it.startsWith("http://h/one.ts?utc=1700000000&") && it.endsWith("|User-Agent=x") })
        assertTrue(lib.past(c.copy(streamUrl = "http://h:80/me/pw/55", catchupSource = "xc|"), 1_700_000_000_000, 1_700_003_600_000).first().startsWith("http://h/timeshift/me/pw/60/"))
        assertEquals(emptyList(), lib.past(c.copy(archiveDays = null), 1, 2))
    }

    /** Runs [f] with a recorder over [list]; its scope is ended afterwards, as when the app closes. */
    private fun recorder(server: MockWebServer, start: List<Recording>, f: suspend (Recorder, () -> List<Recording>) -> Unit) = runBlocking {
        var list = start; val job = kotlinx.coroutines.Job(coroutineContext[kotlinx.coroutines.Job]); val http = okhttp3.OkHttpClient()
        val r = Recorder(kotlinx.coroutines.CoroutineScope(coroutineContext + job), http, { http }, { list }, { c -> list = c(list) }, { File(dir, "rec") }, { _, l -> org.imdtv.iptvtv.data.source.StreamRequest(server.url(l).toString(), emptyMap()) }, retryMs = 50)
        try { f(r) { list } } finally { job.cancel(); server.shutdown() }
    }
    private suspend fun until(f: () -> Boolean) = kotlinx.coroutines.withTimeout(30_000) { while (!f()) kotlinx.coroutines.delay(20) }
    private fun rec(id: String, start: Long, stop: Long, vararg links: String) = Recording(id, "p", "1", "One", title = "News: at 9?", start = start, stop = stop, links = links.map(Vault::lock))
    private fun ts(n: Int) = okio.Buffer().write(ByteArray(n) { 0x47 })

    @Test fun onlyFinishedUnpinnedRecordingsWithAnOldFileAreOld() {
        val now = System.currentTimeMillis(); File(dir, "rec").mkdirs()
        fun saved(id: String, days: Int, state: RecState = RecState.DONE, keep: Boolean = false) =
            rec(id, 0, 1, "/x").copy(state = state, keep = keep, file = File(dir, "rec/$id.ts").apply { writeText(id); setLastModified(now - days * 86_400_000L) }.path)
        val gone = rec("unplugged", 0, 1, "/x").copy(state = RecState.DONE, file = File(dir, "rec/none.ts").path)
        recorder(MockWebServer(), listOf(saved("old", 31), saved("cut", 40, RecState.CUT), saved("new", 29), saved("pinned", 60, keep = true), saved("running", 60, RecState.RUNNING), rec("missed", 0, 1, "/x").copy(state = RecState.MISSED), gone)) { r, list ->
            assertEquals(listOf("old", "cut"), r.old(30).map { it.id })
            r.old(30).forEach { r.delete(it.id) }
            assertEquals(listOf("new", "pinned", "running", "missed", "unplugged"), list().map { it.id }); assertEquals(false, File(dir, "rec/old.ts").exists()); assertEquals(true, File(dir, "rec/new.ts").exists())
        }
    }
    @Test fun aRefusedRecordingGoesOnTryingAndAPastOneTriesItsNextLink() {
        val s = MockWebServer(); s.dispatcher = object : okhttp3.mockwebserver.Dispatcher() { var n = 0
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = when (request.path) { "/live" -> if (n++ < 2) MockResponse().setResponseCode(403) else MockResponse().setBody(ts(200_000)); "/good" -> MockResponse().setBody(ts(5000)); else -> MockResponse().setResponseCode(404) } }
        val now = System.currentTimeMillis()
        recorder(s, listOf(rec("live", now - 1000, now + 5000, "/live"), rec("past", 1000, 2000, "/bad", "/good").copy(past = true), rec("gone", 1000, 2000, "/bad").copy(past = true), rec("late", 1000, 2000, "/live"))) { r, list ->
            r.tick(); fun of(id: String) = list().first { it.id == id }
            until { list().none { it.state == RecState.RUNNING || it.state == RecState.PLANNED } }
            assertEquals(RecState.DONE, of("live").state); assertTrue(of("live").size >= 200_000); assertEquals("One - News at 9 - " , File(of("live").file!!).name.take(18))
            assertEquals(RecState.DONE to 5000L, of("past").let { it.state to it.size }); assertEquals(RecState.MISSED, of("late").state)
            assertEquals(RecState.FAILED, of("gone").state); assertNull(of("gone").file); assertTrue("404" in of("gone").note!!)
            r.delete("past"); assertEquals(3, list().size); assertEquals(1, File(dir, "rec").listFiles()!!.size)
        }
    }

    @Test fun stoppingKeepsWhatIsSavedAndACrashGoesOnInANewFile() {
        val s = MockWebServer(); s.enqueue(MockResponse().setBody(ts(3_000_000)).throttleBody(200_000, 100, java.util.concurrent.TimeUnit.MILLISECONDS))
        val now = System.currentTimeMillis(); val left = File(dir, "left.ts").apply { writeText("half") }
        recorder(s, listOf(rec("a", now, now + 3_600_000, "/x"), rec("b", now - 1000, now + 3_600_000, "/x").copy(state = RecState.RUNNING, file = left.path), rec("c", now + 9_000_000, now + 9_900_000, "/x"))) { r, list ->
            r.recover(); assertEquals(RecState.CUT, list()[1].state); val rest = list()[2]; assertTrue(rest.state == RecState.PLANNED && rest.start >= now && rest.file == null)
            r.stop(rest.id); assertEquals(3, list().size); r.tick(); until { (File(list()[0].file ?: "none").length()) > 100_000 }
            r.stop("a"); until { list()[0].state != RecState.RUNNING }; assertEquals(RecState.DONE, list()[0].state); assertTrue(list()[0].size > 100_000); assertEquals(RecState.PLANNED, list()[2].state)
        }
    }

    @Test fun aGameIsFoundInTheGuideThenByChannelName() {
        val h = 3_600_000L; val now = 1_800_000_000_000L
        fun side(id: String, n: String) = org.imdtv.iptvtv.data.sports.Side(id, n, n, n.take(3), null, null)
        val league = org.imdtv.iptvtv.data.sports.leagueById("soccer/eng.1")!!
        val g = org.imdtv.iptvtv.data.sports.Game("1", league, "Premier League", null, now + h, org.imdtv.iptvtv.data.sports.GameState.PRE, "", side("1", "Arsenal"), side("2", "Chelsea"), listOf("Sky Sports"))
        val a = channel("a", "Movies"); val b = channel("b", "Sky Sports Main"); val c = channel("c", "EPL 03: Arsenal v Chelsea"); val d = channel("d", "ENDED | Arsenal v Chelsea"); val e = channel("e", "Sky Sports 2 HD").copy(archiveDays = 2)
        val game = Programme(now + h, now + 3 * h, "Live: Arsenal v Chelsea", null)
        val guide = Guide(mapOf("a" to listOf(Programme(now, now + 4 * h, "A Film", null)), "b" to listOf(Programme(now - h, now + h, "Darts", null), game), "e" to listOf(game)))
        val all = listOf(a, b, c, d, e)
        assertEquals(listOf("b" to false, "e" to false, "c" to true), whereToWatch(g, all, guide, now).map { it.channel.remoteId to it.named })
        // Over: only where catch-up has it.
        assertEquals(listOf("e"), whereToWatch(g.copy(state = org.imdtv.iptvtv.data.sports.GameState.POST), all, guide, now + 5 * h).map { it.channel.remoteId })
        assertEquals(listOf("c", "e"), likelyChannels(g, all).map { it.remoteId })
    }

    @Test fun aShorterListIsOnlyDoubtedWhenMostOfItIsGone() {
        fun c(n: Int, m: Int = 0) = Catalogue(emptyList(), (0 until n).map { channel("$it", "C$it") }, emptyList(), (0 until m).map { Movie("$it", null, "M", null, null, null, null) }, emptyList(), emptyList(), emptyList(), 1)
        assertTrue(isCutShort(c(100), c(40))); assertTrue(isCutShort(c(100, 60), c(100, 0))); assertFalse(isCutShort(c(100), c(60))); assertFalse(isCutShort(c(20), c(2))); assertFalse(isCutShort(c(60), c(600)))
    }

    @Test fun marksComeFromThePictureOrTheName() {
        assertEquals(listOf("4K", "FHD", "FHD", "HD", "SD"), listOf(2160, 1080, 1920 * 9 / 16, 720, 576).map(::markOf))
        assertEquals("4K", nameMark("Lantern Bay 4K DV")); assertEquals("FHD", nameMark("Film [1080p]")); assertEquals("HD", nameMark("Film HD")); assertNull(nameMark("Shadhd Film"))
    }

    @Test fun aPlusOneChannelsGuideIsAnHourLater() {
        val h = 3_600_000L; val now = 1_800_000_000_000L
        val xml = """<tv><programme start="${t(now)}" stop="${t(now + h)}" channel="a"><title>X</title></programme></tv>"""
        val one = channel("1", "One", "a"); val later = channel("2", "One +1", "a").copy(epgShiftMinutes = 60); val g = readGuides(listOf { xml.byteInputStream() }, listOf(one, later), now)
        assertEquals(now, g.day(one).single().start); assertEquals(now + h, g.day(later).single().start)
    }

    @Test fun theBackupAddressAnswersWhenTheFirstIsGone() = runBlocking {
        val s = MockWebServer(); s.dispatcher = object : okhttp3.mockwebserver.Dispatcher() { override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = MockResponse().setBody("#EXTM3U\n#EXTINF:-1,Chan\nhttp://h/live.ts\n") }; s.start()
        val gone = java.net.ServerSocket(0).use { it.localPort }
        val p = Playlist("b", "n", PlaylistType.M3U, "http://127.0.0.1:$gone/l.m3u", "", "", "", s.url("/").toString())
        assertEquals(p, p.saved().opened()); Net.playlists(listOf(p))
        assertEquals(listOf("Chan"), Library(p, false, File(dir, "y").apply { mkdirs() }).load {}.channels.map { it.name })
        assertEquals(s.port, java.net.URI(Net.forVlc(org.imdtv.iptvtv.data.source.StreamRequest("http://127.0.0.1:$gone/x.ts", emptyMap())).first).port); Net.playlists(emptyList()); s.shutdown()
    }
}
