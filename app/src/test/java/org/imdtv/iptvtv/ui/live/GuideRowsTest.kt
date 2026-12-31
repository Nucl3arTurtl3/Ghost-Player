package org.imdtv.iptvtv.ui.live

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideRowsTest {
    @Test fun rowsShareTheAreaWithTheirGaps() {
        assertEquals(72, guideRowPx(394, 5, 8)) // whole pixels; the 2 left over stay below the list
        assertEquals(35, guideRowPx(394, 10, 4))
    }

    @Test fun tallRowsKeepTheirFontAndOneLine() {
        val s = GLASS_GRID.forGuide(multiLine = false)
        assertEquals(1f, s.textScale, 0f); assertEquals(1, s.lines)
        assertEquals(1f, RETRO_GRID.forGuide(false).textScale, 0f)
    }

    @Test fun shortRowsShrinkText() {
        val s = GLASS_GRID.copy(rowHeight = 14.4.dp).forGuide(false)
        assertEquals(.65f, s.textScale, 0f); assertEquals(1, s.lines)
    }

    @Test fun multiLineNeedsRoomAndShrinksToFit() {
        val five = GLASS_GRID.copy(rowHeight = 29.2.dp).forGuide(true)
        assertEquals(2, five.lines); assertEquals((29.2f - 2) / 33.6f, five.textScale, .001f)
        assertEquals(2, XCUBE_GRID.forGuide(true).lines)
        assertEquals(1, GLASS_GRID.copy(rowHeight = 18.5.dp).forGuide(true).lines)
    }

    @Test fun epgTextSizeGrowsOnlyAsFarAsTheRowHolds() {
        assertEquals(1.2f, GLASS_GRID.copy(rowHeight = 40.dp).forGuide(false, 1.2f).textScale, 0f)
        assertEquals((22f - 4) / 17.5f, GLASS_GRID.copy(rowHeight = 22.dp).forGuide(false, 1.2f).textScale, .001f)
        assertEquals(.88f, GLASS_GRID.forGuide(false, .88f).textScale, 0f)
    }

    @Test fun channelNamesHaveTheirOwnSizeAndLines() {
        fun names(scale: Float = 1f, two: Boolean = false) = org.imdtv.iptvtv.ui.ChannelNames(scale, two)
        val row = GLASS_GRID.copy(rowHeight = 38.dp)
        row.forGuide(false, 1f, names(1.4f)).let { assertEquals(1f, it.textScale, 0f); assertEquals(19.6f, it.nameSp, .01f); assertEquals(1, it.nameLines) }
        row.forGuide(false, 1f, names(two = true)).let { assertEquals(1, it.lines); assertEquals(2, it.nameLines); assertEquals(14f, it.nameSp, .2f) }
        assertEquals("one line though titles have two", 1, row.forGuide(true, 1f, names()).nameLines)
        // Not chosen: as it was, row for row.
        for (h in 15..40) for (two in listOf(false, true)) for (e in listOf(.88f, 1f, 1.2f)) GLASS_GRID.copy(rowHeight = h.dp).forGuide(two, e).let { assertEquals("$h $two $e", it.sp(14f).value, it.nameSp, .001f); assertEquals(it.lines, it.nameLines) }
        assertEquals(0.dp, GLASS_GRID.lowestRow(names(), 1f)); assertEquals(0.dp, GLASS_GRID.lowestRow(names(.85f), 1f))
        assertEquals(10, rowsWithRoom(400, 10, 4, 0))
        for (n in listOf(names(two = true), names(1.4f), names(1.4f, true), names(.85f, true))) { // chosen, they fit, whatever number of channels was picked
            val low = GLASS_GRID.lowestRow(n, 1f).value.toInt() + 1; val rows = rowsWithRoom(300, 12, 4, low); val h = guideRowPx(300, rows, 4)
            assertTrue("$n: $rows rows of $h", rows in 3..11 && h >= low); assertEquals(n.lines, GLASS_GRID.copy(rowHeight = h.dp).forGuide(false, 1f, n).nameLines)
        }
    }

    @Test fun wrapGoesRoundOnlyAtTheEnds() {
        val up = androidx.compose.ui.input.key.Key.DirectionUp; val down = androidx.compose.ui.input.key.Key.DirectionDown
        assertEquals(4, wrapRow(0, 5, up)); assertEquals(0, wrapRow(4, 5, down))
        assertEquals(null, wrapRow(0, 5, down)); assertEquals(null, wrapRow(2, 5, up)); assertEquals(null, wrapRow(0, 1, up))
    }

    @Test fun toTopKeepsTheOthersInOrder() = assertEquals(listOf("c", "a", "b", "d"), toTop(listOf("a", "b", "c", "d"), 2))
}
