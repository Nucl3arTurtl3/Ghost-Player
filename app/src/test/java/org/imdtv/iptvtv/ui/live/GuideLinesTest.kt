package org.imdtv.iptvtv.ui.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import org.imdtv.iptvtv.ui.theme.Inter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import androidx.compose.foundation.background
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** #130: the shortest rows [forGuide] gives 2 lines (Large header, 6 rows on a 1080p TV: ~29.5dp) really draw 2 lines. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real font metrics
class GuideLinesTest {
    @get:Rule val rule = createComposeRule()

    @Test fun twoLinesFitTheRowsSizedForThem() {
        val row = 29.5f
        val style = GLASS_GRID.copy(rowHeight = row.dp).forGuide(true)
        assertEquals(2, style.lines)
        var drawn = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                MaterialTheme { // its 24sp body line height is what cut names back to 1 line
                    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = Inter)) {
                        GuideLines {
                            Box(Modifier.width(120.dp).height(row.dp)) {
                                Text("Sky Cinema Premiere UHD", fontSize = style.sp(14f), fontWeight = FontWeight.Medium,
                                    maxLines = style.lines, overflow = TextOverflow.Ellipsis, onTextLayout = { drawn = it.lineCount })
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(2, drawn)
    }

    /** Channel Name Size and Lines, drawn as in the guide. */
    @Test fun aLongNameIsWholeOnTwoLinesAndGrowsWithItsSize() {
        val long = "Sky Sports Premier League UHD"; val names = listOf(1f to false, 1f to true, 1.4f to false, 1.4f to true)
        rule.setContent { CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) { MaterialTheme { CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = Inter)) {
            androidx.compose.foundation.layout.Column(Modifier.background(androidx.compose.ui.graphics.Color(0xFF101830))) { for ((scale, two) in names) {
                val n = org.imdtv.iptvtv.ui.ChannelNames(scale, two); val style = GLASS_GRID.copy(rowHeight = maxOf(32.dp, GLASS_GRID.lowestRow(n, 1f))).forGuide(false, 1f, n)
                GuideLines { GuideRow(org.imdtv.iptvtv.data.db.ChannelEntity(id = 1, providerId = 1, categoryId = 1, remoteId = "1", name = long, logo = null, number = 101, tvgId = null, streamUrl = "u"), long, emptyList(), 0, 0, 0, style, false, { false }, Modifier, {}, {}) }
            } }
        } } } }
        val lines = rule.onAllNodesWithText(long, useUnmergedTree = true).fetchSemanticsNodes().map { n ->
            val l = ArrayList<androidx.compose.ui.text.TextLayoutResult>(); n.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(l); l[0] }
        assertEquals(listOf(1, 2, 1, 2), lines.map { it.lineCount }); fun shown(i: Int) = lines[i].getLineEnd(lines[i].lineCount - 1, visibleEnd = true)
        assertTrue("${shown(0)} ${shown(1)} letters", shown(1) > shown(0)); assertTrue("${shown(2)} ${shown(3)} letters", shown(3) > shown(2))
        lines.forEach { org.junit.Assert.assertFalse("cut off below", it.didOverflowHeight && it.lineCount == 2 && !it.isLineEllipsized(1)) }
    }
}
