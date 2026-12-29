package org.imdtv.iptvtv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TabsTest {
    @Test fun recordingsHiddenWhenOff() = assertFalse(Tab.RECORDINGS in visibleTabs(false))
    @Test fun recordingsBeforeSettingsWhenOn() =
        assertEquals(listOf(Tab.SEARCH, Tab.LIVE, Tab.VOD, Tab.RECORDINGS, Tab.SETTINGS), visibleTabs(true))
    @Test fun radioOnlyWithStations() {
        assertFalse(Tab.RADIO in visibleTabs(true))
        try { radioTabOn = true; assertEquals(listOf(Tab.SEARCH, Tab.LIVE, Tab.RADIO, Tab.VOD, Tab.SETTINGS), visibleTabs(false)) } finally { radioTabOn = false }
    }
    @Test fun moviesAndTvShowsShareOneEntry() {
        assertEquals(listOf(Tab.VOD, Tab.VOD, Tab.VOD, Tab.LIVE), listOf(Tab.MOVIES.menu, Tab.SERIES.menu, Tab.VOD.menu, Tab.LIVE.menu))
        assertEquals(Tab.SERIES, vodTab(org.imdtv.iptvtv.data.model.Kind.SERIES)); assertEquals(Tab.MOVIES, vodTab(org.imdtv.iptvtv.data.model.Kind.MOVIE))
        try { vodTabsOn = false; assertFalse(Tab.VOD in visibleTabs(true)) } finally { vodTabsOn = true }
    }

    @Test fun simpleModeKeepsToWatching() {
        simpleMode = true
        try {
            assertEquals(listOf(Tab.SEARCH, Tab.LIVE, Tab.VOD, Tab.SETTINGS), visibleTabs(true, true))
            assertEquals(true, org.imdtv.iptvtv.ui.settings.SettingsGroup.SYSTEM in org.imdtv.iptvtv.ui.settings.settingsGroups(true)) // where it is switched off again
        } finally { simpleMode = false }
    }
}
