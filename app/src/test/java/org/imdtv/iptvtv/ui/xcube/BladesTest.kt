package org.imdtv.iptvtv.ui.xcube

import org.junit.Assert.assertEquals
import org.junit.Test
import org.imdtv.iptvtv.ui.Tab
import org.imdtv.iptvtv.ui.visibleTabs

class BladesTest {
    @Test fun bladeSidesSplitAroundSelected() =
        assertEquals(listOf(Tab.SEARCH, Tab.LIVE) to listOf(Tab.SETTINGS), bladeSides(Tab.VOD))

    @Test fun nextBladeClamps() {
        assertEquals(Tab.SEARCH, nextBlade(Tab.LIVE, -1))
        assertEquals(Tab.SEARCH, nextBlade(Tab.SEARCH, -1))
        assertEquals(Tab.SETTINGS, nextBlade(Tab.SETTINGS, 1))
        assertEquals(Tab.VOD, nextBlade(Tab.LIVE, 1))
    }

    @Test fun recordingsBladeOnlyWhenOn() {
        assertEquals(Tab.SETTINGS, nextBlade(Tab.VOD, 1, visibleTabs(false)))
        assertEquals(Tab.RECORDINGS, nextBlade(Tab.VOD, 1, visibleTabs(true)))
        assertEquals(listOf(Tab.SEARCH, Tab.LIVE, Tab.VOD) to listOf(Tab.SETTINGS), bladeSides(Tab.RECORDINGS, visibleTabs(true)))
    }
}
