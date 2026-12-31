package org.imdtv.iptvtv.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.MainActivity
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.*
import org.imdtv.iptvtv.data.settings.HeaderSize
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.settings.ThemeId
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.imdtv.iptvtv.ui.vod.VodItem
import org.imdtv.iptvtv.ui.vod.VodViewModel
import org.imdtv.iptvtv.ui.xmb.XmbColumn
import org.imdtv.iptvtv.ui.xmb.XmbState
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

/** Videos on Demand in the real activity: the menus' one entry, "Movies or TV Shows?", and going from one to the other on the page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = IptvApp::class, sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class OnDemandTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app: IptvApp = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private lateinit var s: ActivityScenario<MainActivity>
    private lateinit var vm: AppViewModel; private lateinit var live: LiveViewModel; private lateinit var vod: VodViewModel

    @Before fun forgetTheLastTestsApp() = ViewModelProvider.AndroidViewModelFactory::class.java.declaredFields
        .filter { it.type == ViewModelProvider.AndroidViewModelFactory::class.java }.forEach { it.isAccessible = true; it.set(null, null) }

    private fun str(id: Int) = app.getString(id)
    private fun pass(ms: Long) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); Thread.sleep(20); rule.mainClock.advanceTimeBy(ms) }
    private fun texts() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString("/") }
    private fun wait(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000 // GitHub's machine builds the release at the same time
        while (!done()) { if (System.currentTimeMillis() > end) throw AssertionError("no: $what; on ${vm.stack.value}, ${vm.tab.value}; it shows ${texts()}"); pass(20) }
    }
    private fun focus() = rule.onAllNodes(isFocused()).fetchSemanticsNodes().map { n -> "${n.config} ${n.children.map { it.config }}" }
    private fun shown(m: SemanticsMatcher) = rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()
    private fun see(text: String) = wait("“$text”") { shown(hasText(text, substring = true)) }
    private fun press(vararg codes: Int) = codes.forEach { code -> s.onActivity { it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }; pass(100) }
    private fun click(m: SemanticsMatcher) { wait(m.description) { shown(m) }; rule.onAllNodes(m).onLast().performClick(); pass(50) }
    private fun click(text: String) = click(hasClickAction() and (hasText(text) or hasAnyDescendant(hasText(text))))
    private fun chip(kind: Int) = hasClickAction() and hasText(str(kind)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
    /** A copy in build/ for a look. */
    private fun picture(name: String) { pass(500); s.onActivity { a -> File("build/ondemand-$name.png").outputStream().use { out ->
        val d = a.window.decorView; val b = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); d.draw(c)
        ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView?.let { v -> c.drawColor(0x99000000.toInt()); c.translate((d.width - v.width) / 2f, (d.height - v.height) / 2f); v.draw(c) }
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
    } } }

    private fun launch(mode: DeviceMode, theme: ThemeId = ThemeId.CELESTIAL_GLASS) {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        runBlocking {
            val c = app.container
            c.settings.settings.first(); c.settings.update { it.copy(theme = theme) }
            val p = c.db.insertTestProvider(); c.providerRepository.setActive(p)
            c.db.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "1", name = "News"), CategoryEntity(providerId = p, kind = Kind.MOVIE, remoteId = "2", name = "Action"), CategoryEntity(providerId = p, kind = Kind.SERIES, remoteId = "3", name = "Drama")))
            val cats = c.db.categoryDao().allKinds(p).associate { it.kind to it.id }
            c.db.channelDao().upsert((1..4).map { ChannelEntity(providerId = p, categoryId = cats[Kind.LIVE], remoteId = "$it", name = "Channel $it", logo = null, number = it, tvgId = "c$it", streamUrl = "http://h/$it") })
            c.db.movieDao().upsert((1..5).map { MovieEntity(providerId = p, categoryId = cats[Kind.MOVIE], remoteId = "m$it", name = "Film $it", poster = null, year = 2021, rating = 7.5, streamUrl = "http://h/m$it") })
            c.db.seriesDao().upsert((1..5).map { SeriesEntity(providerId = p, categoryId = cats[Kind.SERIES], remoteId = "s$it", name = "Show $it", poster = null, year = 2021, rating = 8.1) })
        }
        DeviceChoice.set(app, mode)
        s = ActivityScenario.launch(MainActivity::class.java)
        s.onActivity { a -> ViewModelProvider(a).let { vm = it[AppViewModel::class.java]; live = it[LiveViewModel::class.java]; vod = it[VodViewModel::class.java] } }
        wait("started") { vm.stack.value.last() != Screen.Loading }
    }
    private fun back() { s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; pass(50) }
    private fun on(kind: Kind, title: String) { wait("$kind") { vm.stack.value == listOf(Screen.Vod) && vod.kind.value == kind && vm.tab.value == vodTab(kind) }; see(title) }

    /** The menu asks, the page has both, and the menu asks again next time. */
    private fun asks(theme: ThemeId, entry: SemanticsMatcher) {
        launch(DeviceMode.TV, theme); val name = theme.name.lowercase()
        val from = vm.stack.value
        click(entry); see(str(R.string.vod_ask)); assertEquals("not before it is known which", from, vm.stack.value); picture("$name-ask")
        click(str(R.string.live_tab_series)); wait("the window closed") { !shown(hasText(str(R.string.vod_ask))) }
        on(Kind.SERIES, if (theme == ThemeId.CELESTIAL_RETRO) "DRAMA" else "Drama"); picture("$name-shows")
        if (theme != ThemeId.CELESTIAL_RETRO) see("Show 1")
        click(chip(R.string.live_tab_movies)); on(Kind.MOVIE, if (theme == ThemeId.CELESTIAL_RETRO) "ACTION" else "Action"); picture("$name-movies")
        if (theme == ThemeId.CELESTIAL_Q) return // its categories are open over the menu now
        click(entry); see(str(R.string.vod_ask)); click(str(R.string.live_tab_movies)); on(Kind.MOVIE, if (theme == ThemeId.CELESTIAL_RETRO) "ACTION" else "Action")
    }
    private fun named(id: Int) = hasClickAction() and hasText(str(id), substring = true, ignoreCase = true)

    @Test fun glass() = asks(ThemeId.CELESTIAL_GLASS, named(R.string.tab_vod))
    @Test fun liquid() = asks(ThemeId.LIQUID_GLASS, named(R.string.tab_vod))
    @Test fun plus() = asks(ThemeId.CELESTIAL_PLUS, named(R.string.tab_vod))
    @Test fun teletext() = asks(ThemeId.TELETEXT, named(R.string.tab_vod))
    @Test fun q() = asks(ThemeId.CELESTIAL_Q, named(R.string.tab_vod))
    @Test fun retro() = asks(ThemeId.CELESTIAL_RETRO, named(R.string.tab_vod_short))
    @Test fun friend() = asks(ThemeId.TV_FRIEND, hasClickAction() and (hasContentDescription(str(R.string.tab_vod)) or hasAnyDescendant(hasContentDescription(str(R.string.tab_vod)))))

    /** Left and Right go through the blades without a question; the page has the choice. */
    @Test fun xcube() {
        launch(DeviceMode.TV, ThemeId.XCUBE_180); see("Channel 1")
        s.onActivity { vm.selectTab(Tab.MOVIES) }; on(Kind.MOVIE, "Film 1"); see(str(R.string.tab_vod)); picture("xcube-movies")
        click(chip(R.string.live_tab_series)); on(Kind.SERIES, "Show 1"); assertFalse(vm.askVod.value); picture("xcube-shows")
    }

    /** One column: Movies, TV Shows, then the chosen one's categories. */
    @Test fun gamestation() {
        launch(DeviceMode.TV, ThemeId.GAMESTATION); see("News")
        s.onActivity { live.xmb = XmbState(column = XmbColumn.VOD) }; see("Movies  ✓"); see("Action"); picture("gamestation")
        // Both within one frame, as on a slow box: OK is for the item just reached.
        s.onActivity { a -> listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER).forEach { k -> a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k)) } }
        see("TV Shows  ✓"); see("Drama"); assertEquals(Kind.SERIES, vod.kind.value)
        s.onActivity { live.xmb = XmbState(column = XmbColumn.VOD, item = 2) }; pass(50)
        press(KeyEvent.KEYCODE_DPAD_CENTER); see("Show 1"); assertEquals("Drama", vod.gridCategory.value?.name); picture("gamestation-folder")
    }

    /** With a remote: the window has the focus, Back closes it and nothing moved; a remote's own Movies button doesn't ask. */
    @Test fun withARemote() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        launch(DeviceMode.TV)
        val from = vm.stack.value
        s.onActivity { vm.selectTab(Tab.VOD) }; see(str(R.string.vod_ask))
        wait("Movies has the focus") { shown(isFocused() and hasText(str(R.string.live_tab_movies))) }
        s.onActivity { ShadowDialog.getLatestDialog().onBackPressed() }; wait("closed") { !shown(hasText(str(R.string.vod_ask))) }
        assertEquals(from, vm.stack.value); assertFalse(vm.askVod.value)
        s.onActivity { vm.selectTab(Tab.SERIES) }; on(Kind.SERIES, "Show 1"); assertFalse(vm.askVod.value)
        s.onActivity { vm.selectTab(Tab.MOVIES) }; on(Kind.MOVIE, "Film 1")
        // From a poster, Up reaches Movies | TV Shows.
        press(KeyEvent.KEYCODE_DPAD_UP); wait("the choice has the focus, not ${focus()}") { shown(chip(R.string.live_tab_movies) and isFocused()) }
        press(KeyEvent.KEYCODE_DPAD_RIGHT); wait("TV Shows has it") { shown(chip(R.string.live_tab_series) and isFocused()) }
        press(KeyEvent.KEYCODE_DPAD_CENTER); on(Kind.SERIES, "Show 1")
    }

    @Test @Config(qualifiers = "w360dp-h780dp-port-xhdpi") fun onAPhone() {
        launch(DeviceMode.PHONE)
        val tab = hasClickAction() and hasText(str(R.string.tab_vod_short))
        click(tab); see(str(R.string.vod_ask)); assertEquals(listOf(Screen.Home), vm.stack.value); picture("phone-ask")
        click(str(R.string.live_tab_series)); on(Kind.SERIES, "Show 1"); see(str(R.string.tab_vod)); picture("phone-shows")
        click(tab); see(str(R.string.vod_ask)); s.onActivity { ShadowDialog.getLatestDialog().onBackPressed() }; wait("closed") { !shown(hasText(str(R.string.vod_ask))) }
        assertEquals(Kind.SERIES, vod.kind.value); back(); assertEquals(listOf(Screen.Home), vm.stack.value)
    }

    /** Takes calls and never answers: what goes wrong is only what the test says. */
    private val silent = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    @org.junit.After fun hangUp() { silent.close(); s.close() }
    private fun breaks(status: Int) = s.onActivity { vm.player.player.stop(); vm.player.streamError(androidx.media3.common.PlaybackException("x",
        org.imdtv.iptvtv.player.RefusedException(status), androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)) }
    private fun film(mode: DeviceMode) {
        launch(mode); val link = "http://127.0.0.1:${silent.localPort}"
        runBlocking { val c = app.container; val f = c.db.movieDao().byProvider(c.providerRepository.activeProviderId.first()!!).first()
            c.db.movieDao().upsert(listOf("2160p", "1080p", "720p").map { f.copy(id = 0, remoteId = "d$it", name = "Dune (2021) $it", streamUrl = "$link/$it") }) }
        var id = 0L; runBlocking { id = app.container.db.movieDao().titles(listOf(app.container.providerRepository.activeProviderId.first()!!)).single { it.name.endsWith("2160p") }.id }
        s.onActivity { vod.play("$link/2160p", runBlocking { app.container.db.movieDao().byIds(listOf(id)).single().let { VodItem(it.id, Kind.MOVIE, it.remoteId, it.name, null, it.year, null, it.categoryId, it.streamUrl, it.providerId) } })
            vm.playFullScreen("Dune", live = false) }
        wait("plays") { vm.player.playingUrl.value == "$link/2160p" }
        if (mode == DeviceMode.PHONE) see("Dune"); pass(500)
    }
    private fun fails(status: Int) { repeat(4) { breaks(status); pass(50) } }

    @Test fun aFilmThatFailsSaysWhyAndOkTriesAgain() {
        film(DeviceMode.TV); fails(458)
        see(str(R.string.err_many)); see(str(R.string.err_many_body)); see(str(R.string.err_retry_ok)); see("HTTP 458"); picture("error-tv")
        assertNotNull(vm.player.nextTry.value)
        press(KeyEvent.KEYCODE_DPAD_CENTER); wait("tries again") { vm.player.player.playbackState == androidx.media3.common.Player.STATE_BUFFERING }; see(str(R.string.err_trying)); assertNull(vm.player.nextTry.value)
        assertTrue("still in the film", vm.stack.value.last() is Screen.Player)
    }

    @Test fun aDeviceThatCantKeepUpIsOfferedALowerQuality() {
        film(DeviceMode.TV); s.onActivity { vm.player.tooSlow.value = vm.player.playingUrl.value }
        see(str(R.string.slow_title)); see(str(R.string.slow_lower_ok)); picture("slow-tv")
        fun find(v: android.view.View): androidx.media3.ui.PlayerView? = v as? androidx.media3.ui.PlayerView ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        s.onActivity { a -> find(a.window.decorView)!!.let { it.controllerShowTimeoutMs = 1; it.hideController() } }
        wait("the controls are gone") { var up = true; s.onActivity { a -> up = find(a.window.decorView)!!.isControllerFullyVisible }; !up }
        s.onActivity { a -> find(a.window.decorView)!!.let { it.isFocusableInTouchMode = true; assertTrue(it.requestFocus()) } }
        press(KeyEvent.KEYCODE_DPAD_CENTER); see("Full HD"); wait("HD") { shown(hasText("HD")) }; assertFalse(shown(hasText("4K"))); picture("slow-menu")
        click("Full HD"); wait("the lower one plays") { vm.player.playingUrl.value.orEmpty().endsWith("/1080p") }
        assertTrue(vm.stack.value.last() is Screen.Player); assertFalse(shown(hasText(str(R.string.slow_title))))
    }

    @Test fun aChannelThatFailsTriesAgainWithOkAndKeepsItsMenu() {
        launch(DeviceMode.TV); val link = "http://127.0.0.1:${silent.localPort}/live"
        s.onActivity { val c = app.container; val ch = runBlocking { val dao = c.db.channelDao(); val p = c.providerRepository.activeProviderId.first()!!
                val one = dao.byProvider(p).first().copy(streamUrl = link); dao.upsert(listOf(one)); dao.byProvider(p).first { it.id == one.id } }
            live.startOn(ch); vm.playFullScreen(ch.name, live = true) }
        wait("plays") { vm.player.playingUrl.value == link }; fails(403)
        see(str(R.string.err_refused)); see(str(R.string.err_hold_ok)); picture("error-channel")
        press(KeyEvent.KEYCODE_DPAD_CENTER); wait("tries again") { vm.player.player.playbackState == androidx.media3.common.Player.STATE_BUFFERING }; see(str(R.string.err_trying))
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun onAPhoneRetryIsAButton() {
        film(DeviceMode.PHONE); fails(503)
        see(str(R.string.err_server)); see(app.getString(R.string.err_again_in, 30).takeWhile { !it.isDigit() }); picture("error-phone")
        wait("Retry Now") { shown(hasText(str(R.string.err_retry))) }; rule.onAllNodes(hasText(str(R.string.err_retry))).onLast().performTouchInput { click() }
        wait("tries again") { vm.player.player.playbackState == androidx.media3.common.Player.STATE_BUFFERING }
    }

    /** Categories beside the guide without asking for them, and one press of Left to get into them, also on a catch-up channel. */
    private fun categoriesStay(theme: ThemeId) {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false) // a remote, not a finger
        launch(DeviceMode.TV, theme)
        runBlocking { val c = app.container; val p = c.providerRepository.activeProviderId.first()!!
            c.db.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "9", name = "Sports")))
            val cat = c.db.categoryDao().byRemoteIds(p, Kind.LIVE).single { it.remoteId == "9" }.id
            c.db.channelDao().upsert((5..7).map { ChannelEntity(providerId = p, categoryId = cat, remoteId = "$it", name = "Match $it", logo = null, number = it, tvgId = "c$it", streamUrl = "http://h/$it") })
            c.db.channelDao().upsert(c.db.channelDao().byProvider(p).map { it.copy(archiveDays = 3) })
            // Enough to fill the list, and a programme with a long title and description beside it.
            c.db.categoryDao().upsert(listOf("Movies", "Kids", "Documentaries", "Canada", "UK Entertainment", "Music", "French", "Local", "Hockey", "Football", "Weather", "A category with a very long name indeed").mapIndexed { i, n -> CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "2$i", name = n) })
            c.db.channelDao().upsert(c.db.categoryDao().allKinds(p).filter { it.remoteId.length == 2 }.map { ChannelEntity(providerId = p, categoryId = it.id, remoteId = "9" + it.remoteId, name = "In " + it.name, logo = null, number = 90, tvgId = null, streamUrl = "http://h/9") })
            val src = c.db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://g/e.xml", priority = 0, name = "G", lastStatus = "OK", lastFetched = System.currentTimeMillis()))
            val chs = c.db.channelDao().shownForGuide(p).filter { it.tvgId != null }; c.db.epgDao().upsertLinks(chs.map { EpgLinkEntity(it.id, src, it.tvgId!!, manual = true) })
            val h = 3_600_000L; val from = System.currentTimeMillis() / h * h - h
            c.db.programmeDao().insertAll(chs.flatMap { ch -> (0 until 6).map { i -> ProgrammeEntity(sourceId = src, epgChannelKey = ProgrammeEntity.key(src, ch.tvgId!!), start = from + i * h, stop = from + (i + 1) * h, title = "The Evening News and Everything After It", desc = "Two reporters follow a story from the harbour to the hills. ".repeat(5), episodeNum = null, icon = null) } }) }
        s.onActivity { vm.selectTab(Tab.LIVE) }; wait("the categories") { (live.rail.value?.size ?: 0) > 10 }
        val row = { t: String -> isFocused() and (hasText(t) or hasAnyDescendant(hasText(t))) }
        wait("News is chosen in the list") { live.entry.value?.title == "News" || run { live.rail.value?.firstOrNull { it.entry.title == "News" }?.let { r -> s.onActivity { live.select(r.entry) } }; false } }; see("Channel 1"); pass(1000)
        picture("beside-${theme.name.lowercase()}")
        press(KeyEvent.KEYCODE_DPAD_LEFT); wait("in the categories") { shown(row("News")) }; assertFalse("not back in time", live.inPast.value)
        press(KeyEvent.KEYCODE_DPAD_DOWN); wait("on Sports") { shown(row("Sports")) }; picture("beside-in-${theme.name.lowercase()}")
        press(KeyEvent.KEYCODE_DPAD_RIGHT); see("Match 5"); wait("back in the guide") { !shown(row("Sports")) }; assertTrue("the list is still there", shown(hasText("News")))
        if (theme != ThemeId.TV_FRIEND) for (z in listOf(HeaderSize.MEDIUM, HeaderSize.SMALL)) {
            runBlocking { app.container.settings.update { it.withHeader(z).copy(previewFade = z == HeaderSize.MEDIUM) } }; pass(800); picture("beside-${theme.name.lowercase()}-${z.name.lowercase()}")
        }
    }
    @Test fun categoriesStayInGhostGlass() = categoriesStay(ThemeId.CELESTIAL_GLASS)
    @Test fun categoriesStayInLiquidGlass() = categoriesStay(ThemeId.LIQUID_GLASS)
    @Test fun categoriesStayInTvFriend() = categoriesStay(ThemeId.TV_FRIEND)

    /** Beside the posters as beside the guide: Left goes in, a category opens and the list stays, and without picking you are back on the same poster. */
    private fun categoriesStayBesideFilms(theme: ThemeId) {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        launch(DeviceMode.TV, theme)
        runBlocking { val c = app.container; val p = c.providerRepository.activeProviderId.first()!!
            c.db.categoryDao().upsert(listOf("Comedy", "Crime", "Documentary", "Family", "Horror", "Kids", "Musicals", "New", "Romance", "Sci-Fi", "Thrillers", "War", "Westerns", "Winter with a very long name indeed").mapIndexed { i, n -> CategoryEntity(providerId = p, kind = Kind.MOVIE, remoteId = "3$i", name = n) })
            c.db.movieDao().upsert(c.db.categoryDao().byRemoteIds(p, Kind.MOVIE).filter { it.remoteId.length > 1 }.flatMap { cat -> (1..12).map { MovieEntity(providerId = p, categoryId = cat.id, remoteId = "x${cat.id}-$it", name = "${cat.name} $it", poster = null, year = 2021, rating = 7.5, streamUrl = "http://h/x") } }) }
        s.onActivity { vm.selectTab(Tab.MOVIES) }; on(Kind.MOVIE, "Film 1"); wait("the list") { vod.categories.value.size > 10 }
        val name = theme.name.lowercase()
        val row = { t: String -> isFocused() and (hasText(t) or hasAnyDescendant(hasText(t))) }
        fun poster(t: String) = wait("$t has the focus, not ${focus()}") { vod.focused.value?.name == t && shown(row(t)) }
        poster("Film 1"); pass(800); picture("films-$name")
        press(KeyEvent.KEYCODE_DPAD_DOWN); poster("Comedy 1")
        press(KeyEvent.KEYCODE_DPAD_LEFT); wait("in the list, on All") { shown(row(str(R.string.vod_all))) }
        press(KeyEvent.KEYCODE_BACK)
        poster("Comedy 1")
        press(KeyEvent.KEYCODE_DPAD_LEFT); wait("in the list again") { shown(row(str(R.string.vod_all))) }
        press(KeyEvent.KEYCODE_DPAD_RIGHT); poster("Comedy 1")
        press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN); wait("on Comedy, not ${focus()}") { shown(row("Comedy")) }; picture("films-in-$name")
        // A slow box draws nothing between quick presses: they still count, in and out.
        fun quick(vararg k: Int) = s.onActivity { a -> k.forEach { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, it)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, it)) } }
        press(KeyEvent.KEYCODE_BACK); poster("Comedy 1")
        quick(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN); wait("quickly on Comedy, not ${focus()}") { shown(row("Comedy")) }
        press(KeyEvent.KEYCODE_DPAD_CENTER); wait("Comedy is open") { vod.gridCategory.value?.name == "Comedy" }; poster("Comedy 1"); assertTrue("the list is still there", shown(hasText("Crime"))); pass(500); picture("films-grid-$name")
        // From one category straight to the next: the focus goes with it.
        press(KeyEvent.KEYCODE_DPAD_DOWN); wait("the second line") { vod.focused.value?.name != "Comedy 1" }; val second = vod.focused.value!!.name
        press(KeyEvent.KEYCODE_DPAD_LEFT); wait("in the list, on Comedy") { shown(row("Comedy")) }; press(KeyEvent.KEYCODE_DPAD_RIGHT); poster(second)
        press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN); wait("on Crime") { shown(row("Crime")) }; press(KeyEvent.KEYCODE_DPAD_RIGHT); poster("Crime 1")
        // Up from the top goes to the menu, and Down from the menu comes back in.
        if (theme != ThemeId.TV_FRIEND) {
            press(KeyEvent.KEYCODE_DPAD_LEFT); repeat(6) { press(KeyEvent.KEYCODE_DPAD_UP) }; val tab = isFocused() and (hasText(str(R.string.tab_vod), substring = true) or hasAnyDescendant(hasText(str(R.string.tab_vod), substring = true)))
            wait("the menu, not ${focus()}") { shown(tab) }; press(KeyEvent.KEYCODE_DPAD_DOWN); wait("in the list from the menu, not ${focus()}") { shown(row("Crime")) }
        } else {
            press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT); wait("out of the list") { !shown(row("Crime")) }; press(KeyEvent.KEYCODE_DPAD_RIGHT); wait("in from the side menu, not ${focus()}") { shown(row("Crime")) }
        }
        press(KeyEvent.KEYCODE_DPAD_RIGHT); poster("Crime 1")
        // Movies | TV Shows is over the posters, and Left from it goes in too.
        press(KeyEvent.KEYCODE_DPAD_UP); wait("the choice") { shown(chip(R.string.live_tab_movies) and isFocused()) }; press(KeyEvent.KEYCODE_DPAD_LEFT); wait("in from the choice") { shown(row("Crime")) }
        // Switched off, it is only there when asked for.
        runBlocking { app.container.settings.update { it.copy(vodRailDocked = false) } }; press(KeyEvent.KEYCODE_DPAD_RIGHT); poster("Crime 1"); wait("gone") { !shown(hasText("Horror")) }
        press(KeyEvent.KEYCODE_DPAD_LEFT); wait("popped out") { shown(row("Crime")) }
    }
    @Test fun filmCategoriesStayInGhostGlass() = categoriesStayBesideFilms(ThemeId.CELESTIAL_GLASS)
    @Test fun filmCategoriesStayInLiquidGlass() = categoriesStayBesideFilms(ThemeId.LIQUID_GLASS)
    @Test fun filmCategoriesStayInTvFriend() = categoriesStayBesideFilms(ThemeId.TV_FRIEND)
}
