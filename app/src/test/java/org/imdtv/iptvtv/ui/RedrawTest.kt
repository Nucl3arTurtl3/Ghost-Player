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
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

/** How much of a screen is worked out again while the remote moves through it: what makes a slow box feel slow. Counted by Compose's own tracing. */
@OptIn(androidx.compose.runtime.InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = IptvApp::class, sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class RedrawTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app: IptvApp = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private lateinit var s: ActivityScenario<MainActivity>
    private lateinit var vm: AppViewModel; private lateinit var live: LiveViewModel; private lateinit var vod: VodViewModel
    private val counts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile private var counting = false

    @Before fun start() {
        ViewModelProvider.AndroidViewModelFactory::class.java.declaredFields
            .filter { it.type == ViewModelProvider.AndroidViewModelFactory::class.java }.forEach { it.isAccessible = true; it.set(null, null) }
        androidx.compose.runtime.Composer.setTracer(object : androidx.compose.runtime.CompositionTracer {
            override fun isTraceInProgress() = counting
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { if ("imdtv" in info) counts.merge(info.substringAfter("org.imdtv.iptvtv.ui."), 1, Int::plus) }
            override fun traceEventEnd() = Unit
        })
    }
    @After fun stop() { counting = false }

    private fun pass(ms: Long) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); Thread.sleep(5); rule.mainClock.advanceTimeBy(ms) }
    private fun wait(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!done()) { if (System.currentTimeMillis() > end) throw AssertionError("no: $what; on ${vm.stack.value}"); pass(20) }
    }
    private fun shown(m: SemanticsMatcher) = rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()
    private fun see(text: String) = wait("“$text”") { shown(hasText(text, substring = true)) }
    private fun press(code: Int) { s.onActivity { it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }; pass(150) }
    /** What ran during [block], per press. */
    private fun count(name: String, presses: Int, block: () -> Unit): Map<String, Int> {
        pass(1500); counts.clear(); counting = true; block(); counting = false
        return counts.toMap().also { c -> File("build/redraw.txt").appendText("== $name: ${c.values.sum()} in $presses\n" + c.entries.sortedByDescending { it.value }.take(25).joinToString("") { "  ${it.value} ${it.key}\n" }) }
    }

    private fun Map<String, Int>.of(name: String) = entries.filter { it.key.startsWith(name) }.sumOf { it.value }

    private fun launch(theme: ThemeId) {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        runBlocking {
            val c = app.container
            c.settings.settings.first(); c.settings.update { it.copy(theme = theme) }
            val p = c.db.insertTestProvider(); c.providerRepository.setActive(p)
            c.db.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "1", name = "News"), CategoryEntity(providerId = p, kind = Kind.MOVIE, remoteId = "2", name = "Action")))
            val cats = c.db.categoryDao().allKinds(p).associate { it.kind to it.id }
            c.db.channelDao().upsert((1..60).map { ChannelEntity(providerId = p, categoryId = cats[Kind.LIVE], remoteId = "$it", name = "Channel $it", logo = null, number = it, tvgId = "c$it", streamUrl = "http://h/$it") })
            c.db.movieDao().upsert((1..60).map { MovieEntity(providerId = p, categoryId = cats[Kind.MOVIE], remoteId = "m$it", name = "Film $it", poster = null, year = 2021, rating = 7.5, streamUrl = "http://h/m$it") })
            val src = c.db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://guide.example/epg.xml", priority = 0, name = "My Guide", lastFetched = System.currentTimeMillis()))
            val chs = c.db.channelDao().byProvider(p)
            val from = System.currentTimeMillis() - 3_600_000L
            c.db.programmeDao().insertAll(chs.flatMap { ch -> (0 until 16).map { i -> ProgrammeEntity(sourceId = src, epgChannelKey = "$src|${ch.tvgId}", start = from + i * 1_800_000L, stop = from + (i + 1) * 1_800_000L, title = "Show $i", desc = null, episodeNum = null, icon = null) } })
            c.db.epgDao().upsertLinks(chs.map { EpgLinkEntity(it.id, src, it.tvgId!!, manual = true) })
        }
        DeviceChoice.set(app, DeviceMode.TV)
        s = ActivityScenario.launch(MainActivity::class.java)
        s.onActivity { a -> ViewModelProvider(a).let { vm = it[AppViewModel::class.java]; live = it[LiveViewModel::class.java]; vod = it[VodViewModel::class.java] } }
        wait("started") { vm.stack.value.last() != Screen.Loading }
    }

    private fun guide(theme: ThemeId) {
        launch(theme); s.onActivity { vm.selectTab(Tab.LIVE) }; see("Channel 1"); see("Show 2")
        wait("a channel has the focus") { live.focused.value != null }
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        val n = live.focused.value?.name
        // Of the rows: the one left, the one reached and the one that comes into view. The page and the grid stay as they are.
        val down = count("$theme guide down", 10) { repeat(10) { press(KeyEvent.KEYCODE_DPAD_DOWN) } }
        assertTrue("$down", down.of("live.LiveGuideScreen (") == 0 && down.of("live.GuideGrid (") == 0 && down.of("live.GuideRow (") <= 32)
        assertNotEquals("the remote moves", n, live.focused.value?.name)
        // Right: only its own row. The first presses here stay within the shown hours.
        val right = count("$theme guide right", 1) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertTrue("$right", right.of("live.GuideRow (") in 1..2)
        assertEquals(emptyMap<String, Int>(), count("$theme guide at rest", 1) { repeat(20) { pass(100) } }.filterKeys { !it.startsWith("NavClock") }) // the clock redraws itself when a minute passes
    }
    @Test fun glassGuide() = guide(ThemeId.CELESTIAL_GLASS)
    @Test fun liquidGuide() = guide(ThemeId.LIQUID_GLASS)
    @Test fun films() {
        launch(ThemeId.CELESTIAL_GLASS); s.onActivity { vm.selectTab(Tab.MOVIES) }; see("Film 1")
        press(KeyEvent.KEYCODE_DPAD_DOWN); press(KeyEvent.KEYCODE_DPAD_DOWN)
        count("films", 10) { repeat(5) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }; repeat(5) { press(KeyEvent.KEYCODE_DPAD_DOWN) } }
        assertEquals(emptyMap<String, Int>(), count("films at rest", 1) { repeat(20) { pass(100) } }.filterKeys { !it.startsWith("NavClock") }) // the clock redraws itself when a minute passes
    }
    @Test fun home() {
        launch(ThemeId.CELESTIAL_GLASS); pass(3000)
        count("home", 8) { repeat(4) { press(KeyEvent.KEYCODE_DPAD_DOWN) }; repeat(4) { press(KeyEvent.KEYCODE_DPAD_RIGHT) } }
        assertEquals(emptyMap<String, Int>(), count("home at rest", 1) { repeat(20) { pass(100) } }.filterKeys { !it.startsWith("NavClock") }) // the clock redraws itself when a minute passes
    }
}
