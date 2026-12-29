package org.imdtv.iptvtv.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import org.imdtv.iptvtv.data.model.Episode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-mdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class UpNextCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ep = Episode("e4", 1, 4, "The Signal", null, null, null, "http://x/e4")

    @Test fun countsDownNamesTheEpisodeAndPlaysIt() {
        var shade by mutableFloatStateOf(0f)
        var played = 0
        rule.setContent { UpNextCard(NextUp("u", true, ep, {}, {}), { shade }, Modifier) { played++ } }
        rule.onNodeWithText("Up next in 10 s").assertIsDisplayed()
        rule.onNodeWithText("S1E4 · The Signal").assertIsDisplayed()
        shade = .75f
        rule.onNodeWithText("Up next in 3 s").assertIsDisplayed()
        rule.onNodeWithText("Play Now", substring = true).performTouchInput { click() }
        rule.runOnIdle { assertEquals(1, played) }
    }

    @Test fun withoutAutoPlayNothingCountsDown() {
        rule.setContent { UpNextCard(NextUp("u", false, ep, {}, {}), { .5f }, Modifier) {} }
        rule.onNodeWithText("Up next").assertIsDisplayed()
    }

    @Test fun seconds() = assertEquals(listOf(10, 5, 1, 0), listOf(0f, .5f, .95f, 1f).map(::nextSeconds))

    /** Small: it covers little of the picture. A look: build/upnext.png */
    @Test @Config(qualifiers = "w960dp-h540dp-xhdpi") fun small() {
        rule.setContent { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF35506B))) {
            UpNextCard(NextUp("u", true, ep, {}, {}), { .4f }, Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(end = 48.dp, bottom = 110.dp).testTag("card")) {} } }
        val b = rule.onNodeWithTag("card").fetchSemanticsNode().size
        val d = rule.activity.window.decorView; val p = android.graphics.Bitmap.createBitmap(d.width, d.height, android.graphics.Bitmap.Config.ARGB_8888); d.draw(android.graphics.Canvas(p))
        java.io.File("build/upnext.png").outputStream().use { p.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        println("SIZE ${b.width / 2}x${b.height / 2}dp"); org.junit.Assert.assertTrue("${b.height / 2}", b.width / 2 <= 200 && b.height / 2 <= 90)
    }
}
