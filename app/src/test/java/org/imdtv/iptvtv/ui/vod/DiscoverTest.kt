package org.imdtv.iptvtv.ui.vod

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.MovieEntity
import org.imdtv.iptvtv.data.db.PickRow
import org.imdtv.iptvtv.data.db.insertTestProvider
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.search.looseForSearch
import org.imdtv.iptvtv.data.settings.ThemeId
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.ui.theme.themeOf
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Discover: a few questions, then five titles that fit, over the app's own database and with no TMDB key. */
@RunWith(RobolectricTestRunner::class)
@Config(application = IptvApp::class, qualifiers = "w960dp-h540dp-xhdpi")
class DiscoverTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<IptvApp>()
    private fun until(done: () -> Boolean) = rule.waitUntil(10_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); done() }

    @Test fun moodsInWhatPlaylistsSay() {
        fun moods(s: String) = Mood.entries.filter { it != Mood.SURPRISE && it.saidIn(looseForSearch(s)) }.toSet()
        for ((s, m) in listOf("EN | COMEDY" to Mood.FUNNY, "DE - Komödie" to Mood.FUNNY, "FR| Comédies" to Mood.FUNNY, "Acción" to Mood.ACTION, "4K AVENTURE" to Mood.ACTION, "Krimi & Thriller" to Mood.TENSE, "ÉPOUVANTE" to Mood.SCARY,
            "TR Aşk" to Mood.ROMANCE, "Kids" to Mood.FAMILY, "Science-Fiction" to Mood.FANTASY, "Sci-Fi" to Mood.FANTASY, "Dokumentation" to Mood.TRUE, "Dramă" to Mood.DRAMA, "Κωμωδίες" to Mood.FUNNY))
            assertEquals(s, setOf(m), moods(s))
        for (s in listOf("Romanian Movies", "Netflix", "Top 250", "4K UHD", "Arabic")) assertEquals(s, emptySet<Mood>(), moods(s))
    }

    @Test fun fromThePlaylistAlone() {
        val rows = listOf(PickRow(1, "Laughs (2025)", null, 6.0, null, "EN Comedy", null), PickRow(2, "EN - Old Laughs", 1990, 9.0, null, "EN Comedy", 90 * 60), PickRow(3, "Best Laughs", 2026, 8.0, "Comedy, Drama", "Films", null),
            PickRow(4, "4K - Laughs (2025)", null, 5.0, null, "Comedy 4K", null), PickRow(5, "Scream", 2026, 9.9, "Horror", "Films", null), PickRow(6, "No Year", null, 9.0, "Comedy", "Films", null))
        fun of(a: Answers) = ownPicks(rows, a, 2026)
        assertEquals(listOf(3L, 1L), of(Answers(mood = Mood.FUNNY, age = Age.NEW))); assertEquals(listOf(2L), of(Answers(mood = Mood.FUNNY, age = Age.OLD)))
        assertEquals(listOf(2L, 6L, 3L, 1L), of(Answers(mood = Mood.FUNNY))); assertEquals(listOf(2L), of(Answers(mood = Mood.FUNNY, time = Span.SHORT))); assertEquals(5, of(Answers()).size)
    }

    private fun films(names: List<String>, category: String = "Comedy"): Long = runBlocking {
        val db = app.container.db; val p = db.insertTestProvider()
        db.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.MOVIE, remoteId = "c", name = category), CategoryEntity(providerId = p, kind = Kind.MOVIE, remoteId = "h", name = "Comedy Hidden", hidden = true)))
        val cats = db.categoryDao().byRemoteIds(p, Kind.MOVIE).associate { it.remoteId to it.id }
        db.movieDao().upsert((names + "!Hidden").mapIndexed { i, n -> MovieEntity(providerId = p, categoryId = cats[if (n.startsWith("!")) "h" else "c"], remoteId = "$i", name = n.removePrefix("!"), poster = null, year = 2020, rating = 5.0, streamUrl = "http://x/$i") })
        p
    }
    private fun s(id: Int) = app.getString(id)
    private fun press(id: Int) { until { rule.onAllNodesWithText(s(id)).fetchSemanticsNodes().isNotEmpty() }; rule.onNodeWithText(s(id)).performScrollTo().performClick() }

    @Test fun questionsThenFiveThenOthersAndNeverTheSame() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false) // as with a remote
        val p = films((1..13).map { "Funny $it" } + "Funny 1 4K")
        val vm = VodViewModel(app); val opened = ArrayList<VodItem>()
        val watched = runBlocking { app.container.db.movieDao().byProvider(p).first { it.name == "Funny 1" }.item() }
        vm.setWatched(watched, true); until { vm.progress.value.isNotEmpty() }
        // Found not working, and one that does.
        val all0 = runBlocking { app.container.db.movieDao().byProvider(p).associate { it.name to org.imdtv.iptvtv.ui.heightKey(it.item()) } }
        vm.learnedHeights.value = mapOf(all0.getValue("Funny 13") to 0, all0.getValue("Funny 2") to 720)
        vm.discover.open()
        rule.setContent { CompositionLocalProvider(LocalTheme provides themeOf(ThemeId.CELESTIAL_GLASS)) { DiscoverScreen(vm) { opened += it } } }
        until { vm.discover.noKey }
        assertFalse("no key: the length isn't asked", Question.TIME in vm.discover.questions)
        until { rule.onAllNodes(isFocused() and hasText(s(org.imdtv.iptvtv.R.string.live_tab_movies))).fetchSemanticsNodes().isNotEmpty() }
        press(org.imdtv.iptvtv.R.string.live_tab_movies); press(org.imdtv.iptvtv.R.string.discover_funny)
        // Back goes one question back, to what was answered.
        until { rule.onAllNodesWithText(s(org.imdtv.iptvtv.R.string.discover_q_age)).fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        until { rule.onAllNodes(isFocused() and hasText(s(org.imdtv.iptvtv.R.string.discover_funny))).fetchSemanticsNodes().isNotEmpty() }
        press(org.imdtv.iptvtv.R.string.discover_funny); press(org.imdtv.iptvtv.R.string.discover_any)
        until { vm.discover.five?.size == 5 }
        val one = vm.discover.five!!.map { it.name }
        rule.onNodeWithText(s(org.imdtv.iptvtv.R.string.discover_results)).assertExists()
        press(org.imdtv.iptvtv.R.string.discover_more); until { vm.discover.five!!.map { it.name } != one && !vm.discover.looking }
        val two = vm.discover.five!!.map { it.name }
        press(org.imdtv.iptvtv.R.string.discover_more); until { vm.discover.five!!.size == 1 && !vm.discover.looking }
        val all = one + two + vm.discover.five!!.map { it.name }
        assertEquals("each once; not the watched one, the one that doesn't play, nor a hidden category's", (2..12).map { "Funny $it" }.toSet(), all.toSet()); assertEquals(11, all.size)
        press(org.imdtv.iptvtv.R.string.discover_more); until { vm.discover.over }
        rule.onNodeWithText(s(org.imdtv.iptvtv.R.string.discover_over)).assertExists()
        press(org.imdtv.iptvtv.R.string.discover_again); until { rule.onAllNodesWithText(s(org.imdtv.iptvtv.R.string.vod_ask)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun nothingFitsSaysSo() {
        films(listOf("A", "B"), "Horror"); val vm = VodViewModel(app); vm.discover.open(); until { vm.discover.noKey }
        rule.setContent { CompositionLocalProvider(LocalTheme provides themeOf(ThemeId.CELESTIAL_GLASS)) { DiscoverScreen(vm, phone = true) { } } }
        rule.runOnUiThread { repeat(3) { vm.discover.answer(Answers(mood = Mood.TRUE)) } }
        until { vm.discover.five?.isEmpty() == true }; rule.waitForIdle()
        rule.onNodeWithText(s(org.imdtv.iptvtv.R.string.discover_none)).assertExists()
    }

    @Test fun offeredWhereMoviesOrShowsIsAsked() {
        var asked = false
        rule.setContent { CompositionLocalProvider(LocalTheme provides themeOf(ThemeId.CELESTIAL_GLASS)) { VodAsk(Kind.MOVIE, {}, { asked = true }) { } } }
        press(org.imdtv.iptvtv.R.string.discover_help); assertTrue(asked)
    }
}
