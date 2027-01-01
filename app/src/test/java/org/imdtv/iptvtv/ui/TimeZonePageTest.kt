package org.imdtv.iptvtv.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import java.util.TimeZone
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.data.settings.AppZone
import org.imdtv.iptvtv.ui.settings.DateTimeRows
import org.imdtv.iptvtv.ui.settings.SettingsViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class TimeZonePageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<IptvApp>()
    private val own = TimeZone.getDefault()
    @After fun back() { AppZone.apply(""); appZone = ""; TimeZone.setDefault(own) }

    @Test fun aPlacePickedMovesEveryClockAndAutomaticMovesItBack() {
        val noonUtc = 1_800_014_400_000L // 15 Jan 2027, 12:00 UTC
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val vm = SettingsViewModel(app)
        rule.setContent { Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) { androidx.compose.foundation.text.BasicText("at " + clockTime(noonUtc)); DateTimeRows(vm, FocusRequester()) } }
        fun pick(from: String, to: String) {
            rule.onNodeWithText("Time Zone").performScrollTo().performClick(); rule.waitForIdle()
            rule.onNode(hasText(to, substring = true)).performScrollTo().performClick(); rule.waitForIdle()
        }
        fun waitFor(text: String) = rule.waitUntil(10_000) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        pick("Automatic", "Tokyo"); waitFor("at 21:00"); assertEquals("Asia/Tokyo", TimeZone.getDefault().id)
        pick("Tokyo", "Toronto"); waitFor("at 07:00")
        app.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_TIMEZONE_CHANGED)); rule.waitForIdle()
        assertEquals("America/Toronto", TimeZone.getDefault().id)
        pick("Toronto", "Automatic"); waitFor("at " + clockTime(noonUtc, own.toZoneId())) // by what is on screen: looking there also lets the saving go on
        assertEquals("", appZone)
        assertEquals("", runBlocking { app.container.settings.settings.first().timeZone })
    }

    @Test fun placesRunFromWestToEastAndAllExist() {
        val now = 1_800_014_400_000L; val all = AppZone.sorted(now)
        assertEquals("Pacific/Honolulu", all.first()); assertEquals("Pacific/Auckland", all.last()); assertTrue("${all.size}", all.size > 80)
        assertEquals(all.map { TimeZone.getTimeZone(it).getOffset(now) }.sorted(), all.map { TimeZone.getTimeZone(it).getOffset(now) })
        assertTrue("a backup's own zone is offered too", "Asia/Pyongyang" in AppZone.sorted(now, "Asia/Pyongyang")); assertTrue("Mars/Base" !in AppZone.sorted(now, "Mars/Base"))
    }

    @Test fun anUnknownZoneLeavesTheDevicesAlone() { AppZone.apply("Mars/Base"); assertEquals(own, TimeZone.getDefault()) }
}
