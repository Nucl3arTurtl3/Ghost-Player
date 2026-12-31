package org.imdtv.iptvtv.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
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
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.settings.ThemeId
import org.imdtv.iptvtv.player.BackgroundSound
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Radio in the real activity: its place in the menus, playing on over the other pages, and what ends it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = IptvApp::class, sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class RadioTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app: IptvApp = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private lateinit var s: ActivityScenario<MainActivity>
    private lateinit var vm: AppViewModel; private lateinit var live: LiveViewModel

    @Before fun forgetTheLastTestsApp() = ViewModelProvider.AndroidViewModelFactory::class.java.declaredFields
        .filter { it.type == ViewModelProvider.AndroidViewModelFactory::class.java }.forEach { it.isAccessible = true; it.set(null, null) }
    @After fun hangUp() { runCatching { s.close() }; BackgroundSound.end(); radioTabOn = false }

    private fun str(id: Int) = app.getString(id)
    private fun pass(ms: Long) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); Thread.sleep(20); rule.mainClock.advanceTimeBy(ms) }
    private fun texts() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString("/") }
    private fun wait(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!done()) { if (System.currentTimeMillis() > end) throw AssertionError("no: $what; on ${vm.stack.value}, ${vm.tab.value}, ${live.station.value?.name}, ${vm.player.playingUrl.value}; it shows ${texts()}"); pass(20) }
    }
    private fun shown(m: SemanticsMatcher) = rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()
    private fun see(text: String) = wait("“$text”") { shown(hasText(text, substring = true)) }
    private fun press(vararg codes: Int) = codes.forEach { code -> s.onActivity { it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }; pass(100) }
    private fun click(m: SemanticsMatcher) { wait(m.description) { shown(m) }; rule.onAllNodes(m).onLast().performClick(); pass(50) }
    private fun named(text: String) = hasClickAction() and (hasText(text) or hasAnyDescendant(hasText(text)))
    private fun button(id: Int) = hasClickAction() and (hasContentDescription(str(id).trimStart { !it.isLetterOrDigit() }))
    private fun picture(name: String) { pass(500); s.onActivity { a -> File("build/radio-$name.png").outputStream().use { out ->
        val d = a.window.decorView; val b = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888); d.draw(android.graphics.Canvas(b)); b.compress(Bitmap.CompressFormat.PNG, 100, out)
    } } }
    /** Nothing answers at the test's addresses: as if it had. */
    private fun sings(what: String?) { s.onActivity { vm.player.song.value = what?.let { null to it }; live.stationError.value = null }; pass(50) }

    private fun launch(mode: DeviceMode, theme: ThemeId = ThemeId.CELESTIAL_GLASS, stations: Int = 9) {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        runBlocking {
            val c = app.container
            c.settings.settings.first(); c.settings.update { it.copy(theme = theme, recordingOn = true) }
            val p = c.db.insertTestProvider(); c.providerRepository.setActive(p)
            c.db.categoryDao().upsert(listOf("News" to Kind.LIVE, "UK Radio" to Kind.LIVE, "Radio Jazz" to Kind.LIVE, "Action" to Kind.MOVIE).mapIndexed { i, (n, k) -> CategoryEntity(providerId = p, kind = k, remoteId = "$i", name = n) })
            val cats = c.db.categoryDao().allKinds(p).associate { it.name to it.id }
            c.db.channelDao().upsert((1..4).map { ChannelEntity(providerId = p, categoryId = cats["News"], remoteId = "$it", name = "Channel $it", logo = null, number = it, tvgId = null, streamUrl = "http://h/$it") } +
                (1..stations).map { ChannelEntity(providerId = p, categoryId = cats[if (it <= 6) "UK Radio" else "Radio Jazz"], remoteId = "r$it", name = "Station $it", logo = null, number = 100 + it, tvgId = "r$it", streamUrl = "http://h/r$it", radio = true) })
            c.db.movieDao().upsert((1..5).map { MovieEntity(providerId = p, categoryId = cats["Action"], remoteId = "m$it", name = "Film $it", poster = null, year = 2021, rating = 7.5, streamUrl = "http://h/m$it") })
            val src = c.db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://guide.example/epg.xml", priority = 0, name = "Guide", lastFetched = System.currentTimeMillis()))
            val ids = c.db.channelDao().shownForGuide(p).filter { it.radio }
            c.db.epgDao().upsertLinks(ids.map { EpgLinkEntity(it.id, src, it.tvgId!!, manual = true) })
            val from = System.currentTimeMillis() - 600_000
            c.db.programmeDao().insertAll(ids.take(5).map { ch -> ProgrammeEntity(sourceId = src, epgChannelKey = ProgrammeEntity.key(src, ch.tvgId!!), start = from, stop = from + 7_200_000, title = "Morning on ${ch.name}", desc = null, episodeNum = null, icon = null) })
        }
        DeviceChoice.set(app, mode)
        s = ActivityScenario.launch(MainActivity::class.java)
        s.onActivity { a -> ViewModelProvider(a).let { vm = it[AppViewModel::class.java]; live = it[LiveViewModel::class.java] } }
        wait("started") { vm.stack.value.last() != Screen.Loading }
        if (stations > 0) wait("the stations are read") { live.stations.value.isNotEmpty() }
    }
    private fun plays(n: Int) = wait("Station $n") { live.station.value?.name == "Station $n" && vm.player.playingUrl.value == "http://h/r$n" }

    private fun onATv(theme: ThemeId) {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        launch(DeviceMode.TV, theme)
        val sign = hasContentDescription(str(R.string.radio_title))
        val name = SemanticsMatcher("the menu's Radio") { n -> n.config.getOrElseNullable(SemanticsProperties.Text) { null }.orEmpty().any { it.text.trim().equals(str(R.string.radio_title), ignoreCase = true) } }
        val entry = hasClickAction() and (name or sign or hasAnyDescendant(name or sign))
        click(entry); wait("Radio") { vm.stack.value == listOf(Screen.Radio) }; see("Station 1"); see("Morning on Station 1")
        picture("${theme.name.lowercase()}-page")
    }
    @Test fun liquid() = onATv(ThemeId.LIQUID_GLASS)
    @Test fun plus() = onATv(ThemeId.CELESTIAL_PLUS)
    @Test fun teletext() = onATv(ThemeId.TELETEXT)
    @Test fun q() = onATv(ThemeId.CELESTIAL_Q)
    @Test fun retro() = onATv(ThemeId.CELESTIAL_RETRO)
    @Test fun friend() = onATv(ThemeId.TV_FRIEND)

    /** Only the remote: into the list, play, open, on over other pages, the media keys, and a film ends it. */
    @Test fun withARemote() {
        onATv(ThemeId.CELESTIAL_GLASS)
        wait("the category has the focus") { shown(isFocused() and hasAnyDescendant(hasText(str(R.string.radio_all))) or isFocused() and hasText(str(R.string.radio_all))) }
        press(KeyEvent.KEYCODE_DPAD_DOWN); wait("its stations") { live.stationGroup != "all" }
        press(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT)
        wait("a station has the focus") { live.stationFocus != null }
        val first = live.stations.value.first { it.id == live.stationFocus }.name.substringAfter(' ').toInt()
        press(KeyEvent.KEYCODE_DPAD_CENTER); plays(first); sings("The Example Band - A Song"); see("The Example Band - A Song"); picture("tv-playing")
        assertNull("the app still opens on television", runBlocking { app.container.settings.settings.first().lastLiveChannelId })
        press(KeyEvent.KEYCODE_DPAD_CENTER); wait("its own page") { vm.stack.value.last() == Screen.Station }; wait("play has the focus") { shown(isFocused() and button(R.string.phone_pause)) }; picture("tv-station")
        press(KeyEvent.KEYCODE_DPAD_CENTER); wait("paused, and the stream let go") { vm.player.playingUrl.value == null && live.radioPaused.value != null }; assertEquals("Station $first", live.station.value?.name)
        press(KeyEvent.KEYCODE_DPAD_CENTER); plays(first)
        press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER); wait("the next one") { live.station.value?.name != "Station $first" && live.station.value != null && vm.player.playingUrl.value != null }
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; wait("back") { vm.stack.value.last() == Screen.Radio }
        val now = live.station.value!!.name.substringAfter(' ').toInt()
        for (t in listOf(Tab.SPORTS, Tab.MOVIES, Tab.SEARCH, Tab.HOME)) { s.onActivity { vm.selectTab(t) }; pass(1_500); plays(now) }
        sings("The Example Band - A Song"); picture("tv-note")
        press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); wait("paused from another page") { live.radioPaused.value != null }; press(KeyEvent.KEYCODE_MEDIA_PLAY); plays(now)
        s.onActivity { vm.player.play("http://h/m1", null, null, vod = true) }; wait("a film ends it") { live.station.value == null }
        s.onActivity { vm.player.stop() }; pass(200); assertNull(live.station.value)
    }

    /** Nobody touches the remote: dark, and the first press only brings the page back. */
    @Test fun goesDark() {
        launch(DeviceMode.TV); s.onActivity { vm.selectTab(Tab.RADIO); live.playStation(live.stations.value.first()) }; wait("playing") { live.station.value != null }
        s.onActivity { assertTrue("no screensaver", it.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0) }
        repeat(20) { pass(10_000) }; wait("dark") { vm.player.screenOff.value }; sings("The Example Band - A Song"); picture("tv-dark")
        press(KeyEvent.KEYCODE_DPAD_CENTER); assertFalse(vm.player.screenOff.value); assertEquals(listOf(Screen.Radio), vm.stack.value)
        s.moveToState(Lifecycle.State.CREATED); assertNull("standby stops it", vm.player.playingUrl.value)
    }

    @Test fun noStationsNoTab() { launch(DeviceMode.TV, stations = 0); see(str(R.string.tab_vod)); assertFalse(radioTabOn); assertFalse(shown(hasText(str(R.string.radio_title)))) }

    /** Scrolled past in the guide with autoplay, a station is only a preview: it doesn't follow you around. */
    @Test fun aPreviewIsNoRadio() {
        launch(DeviceMode.TV); s.onActivity { live.preview(live.stations.value.first(), ask = false) }; wait("preview") { vm.player.playingUrl.value != null }
        assertNull(live.station.value); s.onActivity { vm.selectTab(Tab.SPORTS) }; assertNull(vm.player.playingUrl.value)
    }

    @Test @Config(qualifiers = "w360dp-h780dp-port-xhdpi") fun onAPhone() {
        launch(DeviceMode.PHONE); val tab = SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
        click(named(str(R.string.radio_title)) and tab); see("Station 1"); see("Morning on Station 1"); assertEquals(listOf(Screen.Radio), vm.stack.value); picture("phone-page")
        click(named("Station 2")); plays(2); sings("The Example Band - A Song"); see("The Example Band - A Song"); picture("phone-bar")
        wait("on the lock screen") { BackgroundSound.host != null }; assertEquals("Station 2", BackgroundSound.host!!.title); assertEquals("The Example Band - A Song", BackgroundSound.host!!.line)
        // Every other page leaves it on, and the bar opens its page.
        for (l in listOf(R.string.phone_tab_sports, R.string.live_tv_guide, R.string.live_tab_home)) { click(named(str(l)) and tab); pass(200); plays(2); see("Station 2") }
        sings("The Example Band - A Song"); picture("phone-home")
        // The Background Sound setting is off, and it plays on all the same with the screen off.
        runBlocking { app.container.settings.update { it.copy(backgroundSound = false) } }; wait("off") { !vm.settings.value.backgroundSound }
        s.moveToState(Lifecycle.State.CREATED); pass(3_000); assertEquals("http://h/r2", vm.player.playingUrl.value); assertNotNull(BackgroundSound.host)
        // From the lock screen: pause, next.
        BackgroundSound.host!!.play(false); pass(100); assertNull(vm.player.playingUrl.value); assertFalse(BackgroundSound.host!!.playing); assertTrue(BackgroundSound.host!!.loaded)
        BackgroundSound.host!!.play(true); pass(200); plays(2); BackgroundSound.host!!.step(1); pass(200); plays(3)
        s.moveToState(Lifecycle.State.RESUMED); pass(200); plays(3); assertNotNull("still there on coming back", BackgroundSound.host)
        s.onActivity { vm.openStation() }; wait("page") { vm.stack.value.last() == Screen.Station }; sings("The Example Band - A Song"); picture("phone-station")
        click(button(R.string.live_menu_fav_add)); wait("favourite") { live.favouriteIds.value.size == 1 }
        click(named(str(R.string.sound_stop))); wait("off") { live.station.value == null && vm.player.playingUrl.value == null && vm.stack.value.last() == Screen.Home }
        pass(2_000); wait("nothing left on the lock screen") { BackgroundSound.host == null }
        click(named(str(R.string.radio_title)) and tab); see(str(R.string.live_rail_favourites))
    }

    /** From the bar: another channel, picked in Live, takes over. */
    @Test @Config(qualifiers = "w360dp-h780dp-port-xhdpi") fun aChannelEndsIt() {
        launch(DeviceMode.PHONE); s.onActivity { vm.selectTab(Tab.RADIO); live.playStation(live.stations.value.first()) }; wait("playing") { live.station.value != null }
        s.onActivity { vm.selectTab(Tab.LIVE); live.preview(live.channels.value.firstOrNull { !it.radio } ?: runBlocking { app.container.db.channelDao().byProvider(1).first { !it.radio } }) }
        wait("the channel") { live.station.value == null && vm.player.playingUrl.value?.startsWith("http://h/r") == false }
        pass(2_000); wait("no buttons for it") { BackgroundSound.host == null }
        s.moveToState(Lifecycle.State.CREATED); assertNull("a channel still stops", vm.player.playingUrl.value)
    }
}
