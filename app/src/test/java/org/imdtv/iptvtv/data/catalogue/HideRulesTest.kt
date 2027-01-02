package org.imdtv.iptvtv.data.catalogue

import org.junit.Assert.*
import org.junit.Test

class HideRulesTest {
    private val all = listOf("a", "b", "c")
    @Test fun aTapHidesAndShows() {
        val s = Shown(true, emptySet<String>()).tapped("a", all)
        assertFalse(s.isOn("a")); assertTrue(s.isOn("b")); assertTrue(s.tapped("a", all).isOn("a"))
    }
    @Test fun oneChannelOfAHiddenCategoryComesBackAlone() {
        val s = Shown(false, setOf("a")); assertTrue(all.none(s::isOn))
        assertEquals(listOf("a"), all.filter(s.tapped("a", all)::isOn)); assertEquals(listOf("b"), all.filter(s.tapped("b", all)::isOn))
    }
}
