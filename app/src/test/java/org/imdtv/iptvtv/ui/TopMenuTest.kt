package org.imdtv.iptvtv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.imdtv.iptvtv.ui.Tab.*

class TopMenuTest {
    private val defaultKeys = DEFAULT_TOP_ORDER.map { it.name }

    @Test fun emptyMeansDefault() = assertEquals(DEFAULT_TOP_ORDER, topMenuOrder(emptyList()))

    @Test fun resolvesOldAndNewKeys() =
        assertEquals(listOf(HOME, SETTINGS, LIVE, RADIO, VOD, RECORDINGS, SPORTS, SEARCH), topMenuOrder(listOf("SETTINGS", "GONE", "LIVE")))

    @Test fun homeJoinsASavedOrderFirst() =
        assertEquals(listOf(HOME, SETTINGS, LIVE, RADIO, VOD, RECORDINGS, SPORTS, SEARCH), topMenuOrder(listOf("SETTINGS", "LIVE", "MOVIES", "SERIES", "RECORDINGS", "SPORTS", "SEARCH")))

    @Test fun homeAndSettingsNeverHideLiveCan() =
        assertEquals(listOf(HOME, SETTINGS), topMenuTabs(emptyList(), Tab.entries.map { it.name }.toSet(), Tab.entries))

    @Test fun otherThemesNeverShowHome() = assertFalse(HOME in visibleTabs(recordingOn = true, sportsOn = true))

    @Test fun featureOffHidesWithoutLosingOrder() {
        val saved = listOf("RECORDINGS", "HOME", "LIVE", "MOVIES", "SERIES", "SPORTS", "SEARCH", "SETTINGS")
        assertFalse(RECORDINGS in topMenuTabs(saved, emptySet(), Tab.entries - RECORDINGS))
        assertEquals(RECORDINGS, topMenuOrder(saved).first())
    }

    @Test fun moveTabSwapsWithTheTabAtThatPosition() {
        assertEquals(listOf("HOME", "RADIO", "LIVE"), moveTab(emptyList(), RADIO, 1).take(3))
        val toFirst = moveTab(emptyList(), SETTINGS, 0)
        assertEquals("SETTINGS", toFirst.first()); assertEquals("HOME", toFirst.last())
        assertEquals(defaultKeys, moveTab(emptyList(), HOME, 0))
        assertEquals(defaultKeys, moveTab(emptyList(), HOME, 99))
    }

    /** Menus set up in 1.17 or before had Movies and Series. */
    @Test fun anOldMenuKeepsItsPlaceAndNothingGetsLost() {
        assertEquals(listOf(HOME, VOD, LIVE), topMenuOrder(listOf("HOME", "SERIES", "LIVE", "MOVIES")).filter { it in setOf(HOME, VOD, LIVE) })
        assertEquals("only once", 1, topMenuOrder(listOf("HOME", "SERIES", "LIVE", "MOVIES")).count { it == VOD })
        assertFalse("one of the two was still shown", tabHidden(setOf("MOVIES"), VOD))
        assertTrue(tabHidden(setOf("MOVIES", "SERIES"), VOD))
        assertEquals(setOf("SEARCH"), hideTab(setOf("MOVIES", "SERIES", "SEARCH"), VOD, false))
        assertTrue(tabHidden(hideTab(emptySet(), VOD, true), VOD))
        assertFalse(VOD in topMenuTabs(emptyList(), setOf("VOD"), visibleTabs(true)))
    }

    @Test fun cleanTabNameRules() {
        assertNull(cleanTabName("  "))
        assertEquals("TV Guide", cleanTabName(" TV Guide "))
        assertEquals(24, cleanTabName("x".repeat(40))!!.length)
        assertEquals("a b", cleanTabName("a\nb"))
    }
}
