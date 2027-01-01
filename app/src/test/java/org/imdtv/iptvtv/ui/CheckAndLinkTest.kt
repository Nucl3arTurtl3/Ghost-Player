package org.imdtv.iptvtv.ui

import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.MainActivity
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.*
import org.imdtv.iptvtv.data.model.Episode
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.settings.ThemeId
import androidx.activity.compose.setContent
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.imdtv.iptvtv.ui.vod.VodDetail
import org.imdtv.iptvtv.ui.vod.VodViewModel
import org.imdtv.iptvtv.ui.vod.detailKey
import org.imdtv.iptvtv.ui.vod.item
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** Check Channels, the quality marks and Play a Link in the real activity, on a TV and on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(application = IptvApp::class, sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class CheckAndLinkTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app: IptvApp = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private lateinit var s: ActivityScenario<MainActivity>
    private lateinit var vm: AppViewModel; private lateinit var live: LiveViewModel; private lateinit var vod: VodViewModel
    private val min = 60_000L

    @Before fun forgetTheLastTestsApp() = ViewModelProvider.AndroidViewModelFactory::class.java.declaredFields
        .filter { it.type == ViewModelProvider.AndroidViewModelFactory::class.java }.forEach { it.isAccessible = true; it.set(null, null) }

    private fun str(id: Int, vararg a: Any) = app.getString(id, *a)
    private fun pass(ms: Long) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); Thread.sleep(20); rule.mainClock.advanceTimeBy(ms) }
    private fun wait(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!done()) { if (System.currentTimeMillis() > end) throw AssertionError("no: $what; on ${vm.stack.value}"); pass(20) }
    }
    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun see(text: String) = wait("“$text”") { shown(text) }
    private fun press(code: Int) { s.onActivity { it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }; pass(50) }
    private fun click(text: String) { see(text); rule.onAllNodes(hasClickAction() and (hasText(text, substring = true) or hasAnyDescendant(hasText(text, substring = true)))).onLast().performClick(); pass(50) }

    private fun launch(mode: DeviceMode, theme: ThemeId = ThemeId.CELESTIAL_GLASS) {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        runBlocking {
            val c = app.container
            c.settings.settings.first(); c.settings.update { it.copy(theme = theme) }
            val p = c.db.insertTestProvider(); c.providerRepository.setActive(p)
            c.db.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "1", name = "UK Entertainment"), CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "2", name = "UK Movies")))
            val cats = c.db.categoryDao().allKinds(p).associate { it.remoteId to it.id }
            c.db.channelDao().upsert((1..4).map { ChannelEntity(providerId = p, categoryId = cats[if (it == 4) "2" else "1"], remoteId = "$it", name = "Channel $it", logo = null, number = it, tvgId = "c$it", streamUrl = "http://h/$it") })
            c.db.seriesDao().upsert(listOf(SeriesEntity(providerId = p, categoryId = null, remoteId = "s", name = "The Show", poster = null, year = 2021, rating = null)))
            val src = c.db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://guide.example/epg.xml", priority = 0, name = "My Guide", lastFetched = System.currentTimeMillis()))
            val chs = c.db.channelDao().shownForGuide(p).sortedBy { it.number }
            c.db.epgDao().upsertLinks(chs.map { EpgLinkEntity(it.id, src, it.tvgId!!, manual = true) })
            val now = System.currentTimeMillis()
            fun prog(n: Int, title: String, from: Int, to: Int) = ProgrammeEntity(sourceId = src, epgChannelKey = ProgrammeEntity.key(src, "c$n"), start = now + from * min, stop = now + to * min, title = title, desc = null, episodeNum = null, icon = null)
            c.db.programmeDao().insertAll(listOf(prog(1, "Started Lately", -5, 40), prog(1, "Coming Up", 40, 100), prog(2, "On For Ages", -90, 60), prog(3, "Tomorrow Show", 600, 660), prog(4, "Great Film", 20, 140)))
        }
        DeviceChoice.set(app, mode)
        s = ActivityScenario.launch(MainActivity::class.java)
        s.onActivity { a -> ViewModelProvider(a).let { vm = it[AppViewModel::class.java]; live = it[LiveViewModel::class.java]; vod = it[VodViewModel::class.java] } }
        wait("started") { vm.stack.value.last() != Screen.Loading }
    }

    private fun back() { s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; pass(50) }
    private fun marks() = runBlocking { app.container.db.channelCheckDao().observeAll().first() }.associate { it.channelId to it.state }
    private fun refuse() = s.onActivity { live.checkPlayer().streamError(androidx.media3.common.PlaybackException("no", java.io.IOException("404"), androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)) }

    /** Three channels that don't play, from asking to the mark in the list. */
    private fun check(open: () -> Unit) {
        s.onActivity { vm.player.play("http://h/watching", null) }
        open(); wait("its page") { vm.stack.value.last() == Screen.CheckChannels }
        see(str(R.string.check_all)); assertNull("the stream watched lets go", vm.player.playingUrl.value)
        click(str(R.string.check_all)); val end = System.currentTimeMillis() + 60_000
        while (live.check.run.value?.phase == org.imdtv.iptvtv.player.CheckPhase.RUNNING && System.currentTimeMillis() < end) { refuse(); pass(100) }
        see(str(R.string.check_done)); wait("saved") { marks().size == 3 }
        assertEquals(setOf(StreamState.DEAD), marks().values.toSet()); see(str(R.string.check_dead))
        click(str(R.string.sports_channels_done)); wait("back") { vm.stack.value.last() == Screen.Live }; assertNull(live.check.run.value)
        wait("what was on goes on") { vm.player.playingUrl.value == "http://h/watching" }
        see(str(R.string.check_dead_mark))
        runBlocking { app.container.settings.update { it.copy(qualityMarks = false) } }; wait("off") { !shown(str(R.string.check_dead_mark)) }
    }
    @Test fun oneOkOnTheRemoteStartsAndOneStops() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        launch(DeviceMode.TV); s.onActivity { vm.selectTab(Tab.LIVE); live.askCheck("UK", org.imdtv.iptvtv.data.repo.RailEntry.Provider(uk)) }; see(str(R.string.check_all)); pass(300)
        press(KeyEvent.KEYCODE_DPAD_CENTER); wait("runs") { live.check.run.value?.phase == org.imdtv.iptvtv.player.CheckPhase.RUNNING }; see(str(R.string.still_no)); pass(300)
        press(KeyEvent.KEYCODE_DPAD_CENTER); wait("stopped") { live.check.run.value?.phase == org.imdtv.iptvtv.player.CheckPhase.DONE }; see(str(R.string.check_done)); pass(300)
        press(KeyEvent.KEYCODE_DPAD_CENTER); wait("closed") { vm.stack.value.last() == Screen.Live }
    }
    private val uk get() = runBlocking { app.container.db.categoryDao().allKinds(app.container.providerRepository.activeProviderId.first()!!) }.first { it.name == "UK Entertainment" }

    @Test fun checkOnATv() {
        launch(DeviceMode.TV); runBlocking { app.container.settings.update { it.copy(guideDisplay = org.imdtv.iptvtv.data.settings.GuideChannelDisplay.NAME) } }
        s.onActivity { vm.selectTab(Tab.LIVE) }; check { s.onActivity { live.select(org.imdtv.iptvtv.data.repo.RailEntry.Provider(uk)); live.askCheck("UK", org.imdtv.iptvtv.data.repo.RailEntry.Provider(uk)) } }
    }
    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun checkOnAPhone() {
        launch(DeviceMode.PHONE); s.onActivity { vm.selectTab(Tab.LIVE); live.select(org.imdtv.iptvtv.data.repo.RailEntry.Provider(uk)) }
        wait("its channels") { live.channels.value.size == 3 }; check { click(str(R.string.check_title)) }
    }

    /** Asked for before the page that opens it listens, as right after the app started: not lost. */
    @Test fun askedForTooEarlyItStillOpens() {
        launch(DeviceMode.TV); val c = app.container
        val early = LiveViewModel(app); runBlocking { early.askCheck("UK", org.imdtv.iptvtv.data.repo.RailEntry.Provider(uk)) }
        wait("asked") { early.check.run.value != null }; pass(100)
        assertNotNull(runBlocking { kotlinx.coroutines.withTimeoutOrNull(2_000) { early.openCheck.first() } }); s.onActivity { early.closeCheck() }
        assertTrue(c.checkAll.isEmpty)
    }

    @Test fun fromSettingsEveryChannelAndTheMarksGoAgain() {
        launch(DeviceMode.TV)
        val id = runBlocking { app.container.db.channelDao().shownForGuide(app.container.providerRepository.activeProviderId.first()!!).first().id.also { app.container.db.channelCheckDao().save(ChannelCheckEntity(it, StreamState.OK, 2160, 50, 1)) } }
        s.onActivity { vm.openSettings(org.imdtv.iptvtv.ui.settings.SettingsGroup.PLAYLISTS); ViewModelProvider(it)[org.imdtv.iptvtv.ui.settings.SettingsViewModel::class.java].checkChannels() }
        see(str(R.string.check_new, 3)); assertEquals(4, live.check.run.value!!.channels.size); back(); wait("closed") { vm.stack.value.last() is Screen.Settings }
        assertEquals(mapOf(id to StreamState.OK), marks()); s.onActivity { ViewModelProvider(it)[org.imdtv.iptvtv.ui.settings.SettingsViewModel::class.java].clearMarks() }; wait("cleared") { marks().isEmpty() }
    }

    @Test fun postersSayWhatTheirNameOrThePlayerSays() {
        launch(DeviceMode.TV); val p = runBlocking { app.container.providerRepository.activeProviderId.first()!! }
        fun film(name: String) = org.imdtv.iptvtv.ui.vod.VodItem(1, Kind.MOVIE, name, name, null, null, null, null, "http://h/f", p)
        assertEquals(listOf(2160, 1080, 720, null), listOf("4K | One", "Two FHD", "Three (HD)", "Four").map { org.imdtv.iptvtv.ui.vod.nameHeight(it) })
        assertEquals(StreamMark.FHD, StreamMark.of(800)); assertEquals(StreamMark.UHD, StreamMark.of(1600)); assertEquals(StreamMark.SD, StreamMark.of(576)); assertEquals(StreamMark.HD, StreamMark.of(720))
        runBlocking { val c = app.container.db; c.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.MOVIE, remoteId = "f", name = "Films")))
            c.movieDao().upsert(listOf(MovieEntity(providerId = p, categoryId = c.categoryDao().byRemoteIds(p, Kind.MOVIE).single().id, remoteId = "1", name = "4K | One", poster = null, year = null, rating = null, streamUrl = "http://h/1.mp4"))) }
        s.onActivity { vod.setKind(Kind.MOVIE); vm.selectTab(Tab.MOVIES) }
        fun tag(m: String) = rule.onAllNodes(hasContentDescription(m)).fetchSemanticsNodes().isNotEmpty()
        wait("its mark") { tag("4K") }; runBlocking { app.container.settings.update { it.copy(qualityMarks = false) } }; pass(300); assertTrue("the channels' switch leaves posters alone", tag("4K"))
        runBlocking { app.container.settings.update { it.copy(posterMarks = false) } }; wait("no mark") { !tag("4K") }
        assertEquals("$p:MOVIE:Four", heightKey(film("Four")))
    }

    private fun saved() = runBlocking { app.container.db.providerDao().all() }.find { it.url == org.imdtv.iptvtv.data.source.MY_LINKS }
    private fun links(phone: Boolean) {
        s.onActivity { vm.openLink() }; see(str(R.string.link_title)); see(str(R.string.link_url))
        click(str(R.string.link_play)); see(str(R.string.link_bad)); assertEquals(Screen.Link, vm.stack.value.last())
        val l = org.imdtv.iptvtv.data.source.MyLinks.make("http://my.example/cam/porch.m3u8", "", "", "")!!
        s.onActivity { vm.playLink(l) }; wait("plays") { vm.player.playingUrl.value == l.url }; assertEquals(Screen.Player("porch", live = false), vm.stack.value.last())
        back(); wait("its page again") { vm.stack.value.last() == Screen.Link && vm.player.playingUrl.value == null }
        s.onActivity { vm.saveLink(l) }; see("porch"); see("my.example")
        wait("a playlist of its own") { saved()?.let { p -> runBlocking { app.container.db.channelDao().byProvider(p.id) }.map { it.name } } == listOf("porch") }
        s.onActivity { vm.saveLink(org.imdtv.iptvtv.data.source.MyLinks.make("http://my.example/b", "Back Garden", "", "")!!) }; see("Back Garden")
        val first = saved()!!; wait("both") { runBlocking { app.container.db.channelDao().byProvider(first.id) }.size == 2 }
        click("Back Garden"); wait("the saved one plays") { vm.player.playingUrl.value == "http://my.example/b" }; back()
        if (phone) { rule.onAllNodesWithContentDescription(str(R.string.set_b_remove)).onFirst().performClick(); pass(50); click(str(R.string.set_b_remove)) } else s.onActivity { vm.removeLink(vm.myLinks.value.first()) }
        wait("one left") { vm.myLinks.value.map { it.name } == listOf("porch") && runBlocking { app.container.db.channelDao().byProvider(first.id) }.size == 1 }
        s.onActivity { vm.removeLink(vm.myLinks.value.single()) }; wait("no empty playlist") { saved() == null }
        s.onActivity { vm.saveLink(l) }; wait("again") { saved() != null }; s.onActivity { vm.back(); vm.editPlaylist(saved()!!.id) }; wait("Edit opens this page") { vm.stack.value.last() == Screen.Link }
    }
    @Test fun linkOnATv() { launch(DeviceMode.TV); links(false) }
    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun linkOnAPhone() { launch(DeviceMode.PHONE); links(true) }

    /** How the pages look, for a person to check: app/build/check-*.png. */
    private fun picture(name: String) { pass(500); s.onActivity { a -> java.io.File("build/check-$name.png").outputStream().use { out ->
        val d = a.window.decorView; val b = android.graphics.Bitmap.createBitmap(d.width, d.height, android.graphics.Bitmap.Config.ARGB_8888); d.draw(android.graphics.Canvas(b)); b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) } } }
    private fun pictures(at: String) {
        val chs = runBlocking { app.container.db.channelDao().shownForGuide(app.container.providerRepository.activeProviderId.first()!!) }
        val found = listOf(ChannelCheckEntity(chs[0].id, StreamState.OK, 2160, 50, 1), ChannelCheckEntity(chs[1].id, StreamState.OK, 1080, 50, 1), ChannelCheckEntity(chs[2].id, StreamState.DEAD, 0, 0, 1), ChannelCheckEntity(chs[3].id, StreamState.BLACK, 0, 0, 1))
        runBlocking { found.forEach { app.container.db.channelCheckDao().save(it) } }
        s.onActivity { vm.selectTab(Tab.LIVE); live.select(org.imdtv.iptvtv.data.repo.RailEntry.Provider(uk)) }; wait("marks") { rule.onAllNodes(hasContentDescription("4K")).fetchSemanticsNodes().isNotEmpty() }; picture("list-$at")
        s.onActivity { live.askCheck("UK", org.imdtv.iptvtv.data.repo.RailEntry.Provider(uk)) }; see(str(R.string.check_all)); picture("ask-$at")
        s.onActivity { live.check.run.value = org.imdtv.iptvtv.player.CheckRun("UK", chs, org.imdtv.iptvtv.player.CheckPhase.DONE, 3, 1, chs.zip(found)) }; see(str(R.string.check_done)); picture("done-$at")
        s.onActivity { live.check.run.value = live.check.run.value!!.copy(phase = org.imdtv.iptvtv.player.CheckPhase.RUNNING, at = 2) }; see(str(R.string.still_no)); picture("run-$at")
        s.onActivity { live.check.run.value = live.check.run.value!!.copy(phase = org.imdtv.iptvtv.player.CheckPhase.DONE) }; back()
        s.onActivity { vm.openLink(); vm.saveLink(org.imdtv.iptvtv.data.source.MyLinks.make("http://my.example/cam/porch.m3u8", "Porch", "", "")!!) }; see("Porch"); picture("link-$at")
    }
    @Test fun looksOnATv() { launch(DeviceMode.TV); pictures("tv") }
    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun looksOnAPhone() { launch(DeviceMode.PHONE); pictures("phone") }

    /** Two movies, one with the size in its name; the check finds neither plays, and their posters say so. */
    private fun films(open: (CategoryEntity) -> Unit) {
        val p = runBlocking { app.container.providerRepository.activeProviderId.first()!! }
        val cat = runBlocking { val c = app.container.db; c.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.MOVIE, remoteId = "f", name = "Films")))
            c.categoryDao().byRemoteIds(p, Kind.MOVIE).single().also { k -> c.movieDao().upsert(listOf("4K | One", "Two").map { MovieEntity(providerId = p, categoryId = k.id, remoteId = it, name = it, poster = null, year = null, rating = null, streamUrl = "http://h/$it.mp4") }
                + MovieEntity(providerId = p, categoryId = k.id, remoteId = "add", name = "Add-on", poster = null, year = null, rating = null, streamUrl = "stremio:x")) } }
        s.onActivity { vod.setKind(Kind.MOVIE); vm.selectTab(Tab.MOVIES) }; wait("the category") { vod.categories.value.any { it.category.id == cat.id } }
        s.onActivity { vod.gridCategory.value = cat }; see("Two"); open(cat)
        wait("its page") { vm.stack.value.last() == Screen.CheckChannels }; see(str(R.string.check_films_title) + " · Films"); see(str(R.string.check_films_ask, 2, 1))
        click(str(R.string.check_all)); val end = System.currentTimeMillis() + 60_000
        while (live.check.run.value?.phase == org.imdtv.iptvtv.player.CheckPhase.RUNNING && System.currentTimeMillis() < end) { refuse(); pass(100) }
        see(str(R.string.check_done)); wait("kept") { vod.learnedHeights.value.count { it.value == 0 } == 2 }; assertTrue("no channel was marked", marks().isEmpty())
        click(str(R.string.sports_channels_done)); wait("back") { vm.stack.value.last() != Screen.CheckChannels }
        see(str(R.string.check_dead_mark)); assertNull("not a size", vod.learnedHeight(org.imdtv.iptvtv.ui.vod.VodItem(1, Kind.MOVIE, "Two", "Two", null, null, null, null, "", p)))
        s.onActivity { vod.checkFilms(cat) }; wait("asks again") { live.check.run.value != null }; pass(200)
        assertFalse("all are marked by now", shown("Not Marked Yet")); assertEquals(2, runBlocking { live.checkedBefore() }.size)
    }
    @Test fun moviesOnATv() { launch(DeviceMode.TV); films { cat -> s.onActivity { vod.checkFilms(cat) } } }
    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun moviesOnAPhone() { launch(DeviceMode.PHONE); films { click(str(R.string.check_films_title)) } }

    /** Measured counts before the name; 0 and below are not sizes. */
    @Test fun whatAPosterSays() = assertEquals(listOf(StreamMark.HD, StreamMark.UHD, StreamMark.DEAD, StreamMark.BLACK, null),
        listOf(720 to "4K | Show", null to "4K | Show", 0 to "4K | Show", -1 to "Show", null to "Show").map { (h, name) -> titleMark(h, name) })

    /** The tour: once by itself after the first start, each step, and again from Settings; never for someone who updates. */
    private fun tour(phone: Boolean) {
        val tour = app.container.tour; pass(3_000)
        assertFalse("not for someone who had a playlist", shown(str(R.string.tour_title)))
        tour.firstStart(); s.onActivity { vm.selectTab(if (phone) Tab.LIVE else Tab.MOVIES) }; pass(2_000)
        val steps = runBlocking { tourSteps(phone, app.container.settings.settings.first()) }
        assertEquals(if (phone) 4 else 5, steps.size)
        steps.forEachIndexed { i, it -> see(str(it.title)); see(str(it.text)); click(str(if (i < steps.lastIndex) R.string.tour_next else R.string.tour_done)) }
        wait("closed") { !shown(str(R.string.tour_title)) }; tour.firstStart(); assertFalse("once", tour.due)
        s.onActivity { vm.selectTab(Tab.LIVE); vm.selectTab(Tab.HOME) }; pass(3_000); assertFalse(shown(str(R.string.tour_title)))
        tour.open.value = true; see(str(steps[0].title)); click(str(R.string.tour_skip)); wait("skipped") { !shown(str(R.string.tour_title)) }
    }
    @Test fun theTourOnATv() { launch(DeviceMode.TV); tour(phone = false) }
    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun theTourOnAPhone() { launch(DeviceMode.PHONE); tour(phone = true) }

    /** The Sync steps open by themselves the first time only; Show Me How brings them back. */
    private fun syncSteps(mode: DeviceMode) {
        launch(mode); val title = str(R.string.sg_way)
        s.onActivity { vm.openSettings(org.imdtv.iptvtv.ui.settings.SettingsGroup.BACKUP) }; if (mode == DeviceMode.PHONE) { val line = str(R.string.set_b_sync_expl); see(line); rule.onAllNodes(hasText(line, substring = true)).onLast().performScrollTo(); pass(50); click(line); see(str(R.string.set_b_group_backup)) }; click(str(R.string.set_b_sync_expl)); see(title)
        click(str(R.string.sg_to)); see(str(R.string.sg_first)); see(str(R.string.sg_replace)); click(str(R.string.sg_back)); see(title)
        click(str(R.string.set_b_cancel)); wait("closed") { !shown(title) }
        assertEquals("nothing is turned on by looking", org.imdtv.iptvtv.data.sync.SyncRole.OFF, app.container.sync.state.value.role)
        back(); click(str(R.string.set_b_sync_expl)); see(str(R.string.sg_row)); pass(1_000); assertFalse("once", shown(title))
        click(str(R.string.sg_row)); see(title)
    }
    @Test fun syncStepsOnATv() = syncSteps(DeviceMode.TV)
    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun syncStepsOnAPhone() = syncSteps(DeviceMode.PHONE)

    /** Only the login at first; the rest is one OK away. */
    @Test fun addPlaylistOnATvIsShort() {
        launch(DeviceMode.TV); pass(200)
        s.onActivity { vm.addPlaylist() }; see(str(R.string.set_b_password)); see(str(R.string.set_b_save))
        val extras = listOf(R.string.backup_address, R.string.set_b_user_agent, R.string.set_b_name_optional, R.string.vpn_title).map(::str)
        extras.forEach { assertFalse(it, shown(it)) }
        click(str(R.string.phone_more_options)); extras.forEach(::see); assertFalse(shown(str(R.string.phone_more_options)))
    }

    @Test fun ownLeaguesOnATv() {
        launch(DeviceMode.TV); pass(200)
        runBlocking { app.container.settings.update { it.copy(sportsOwnLeagues = setOf("lacrosse/5952|My League"), sportsLeagues = setOf("lacrosse/5952"), sportsSport = "lacrosse") } }
        s.onActivity { a -> vm.selectTab(Tab.SPORTS); ViewModelProvider(a)[org.imdtv.iptvtv.ui.sports.SportsViewModel::class.java].page.value = org.imdtv.iptvtv.ui.sports.SportsPage.LEAGUES }
        see(str(R.string.league_add)); click("My League"); wait("gone") { runBlocking { app.container.settings.settings.first() }.let { it.sportsOwnLeagues.isEmpty() && it.sportsLeagues.isEmpty() } }
    }

    /** After an update: five main points, and all of it when asked. */
    @Test fun whatsNewIsShortFirst() {
        launch(DeviceMode.TV); val up = app.container.updater
        up.whatsNew.value = (1..6).joinToString("\n") { "- **Thing $it:** it does this. And details $it" }
        see("Thing 5"); see("It does this"); assertFalse(shown("Thing 6")); assertFalse(shown("And details"))
        click(str(R.string.whats_all)); see("And details 6"); click(str(R.string.set_b_ok)); wait("closed") { up.whatsNew.value == null }
        up.whatsNew.value = "Only small fixes"; see("Only small fixes"); assertFalse(shown(str(R.string.whats_all)))
    }

    /** Each episode played keeps its own mark in the episode list. */
    private fun episodeMarks() {
        app.getSharedPreferences("vod_heights", 0).edit().clear().commit()
        val p = runBlocking { app.container.providerRepository.activeProviderId.first()!! }
        val show = org.imdtv.iptvtv.ui.vod.VodItem(1, Kind.SERIES, "s", "The Show", null, 2021, null, null, null, p)
        fun ep(n: Int) = Episode("e$n", 1, n, "Part $n", null, null, null, "http://h/e$n.mkv")
        s.onActivity { vod.details.value = mapOf(show.detailKey to VodDetail(null, null, null, null, null, null, listOf(ep(1), ep(2)))); vm.open(show) }
        see("Part 1"); fun tag(m: String) = rule.onAllNodes(hasContentDescription(m)).fetchSemanticsNodes().size
        assertEquals(0, tag("FHD"))
        s.onActivity { vod.learnedHeights.value = mapOf("$p:EPISODE:e2" to 1080) }; wait("its mark") { tag("FHD") == 1 }
        runBlocking { app.container.settings.update { it.copy(posterMarks = false) } }; wait("no marks") { tag("FHD") == 0 }
    }
    @Test fun episodesOnATv() { launch(DeviceMode.TV); episodeMarks() }
    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun episodesOnAPhone() { launch(DeviceMode.PHONE); episodeMarks() }

    /** An episode played in HD: the show's own poster says HD, whatever its name says. */
    @Test fun aShowHasTheMarkOfItsLastEpisode() {
        app.getSharedPreferences("vod_heights", 0).edit().clear().commit()
        launch(DeviceMode.TV); val p = runBlocking { app.container.providerRepository.activeProviderId.first()!! }
        runBlocking { val c = app.container.db; c.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.SERIES, remoteId = "k", name = "Shows")))
            c.seriesDao().upsert(listOf(SeriesEntity(providerId = p, categoryId = c.categoryDao().byRemoteIds(p, Kind.SERIES).single().id, remoteId = "q", name = "4K | Quiet", poster = null, year = null, rating = null))) }
        s.onActivity { vod.setKind(Kind.SERIES); vm.selectTab(Tab.SERIES) }
        fun tag(m: String) = rule.onAllNodes(hasContentDescription(m)).fetchSemanticsNodes().isNotEmpty()
        wait("its name's") { tag("4K") }; s.onActivity { vod.learnedHeights.value = mapOf("$p:SERIES:q" to 720) }; wait("the episode's") { tag("HD") && !tag("4K") }
    }
}
