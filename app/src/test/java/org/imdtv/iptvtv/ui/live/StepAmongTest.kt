package org.imdtv.iptvtv.ui.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StepAmongTest {
    @Test fun stepsOverNonPeers() {
        // b and d are peers of c; x is hidden/other placement and is stepped over.
        val all = listOf("a", "b", "x", "c", "d")
        val peer = { s: String -> s in setOf("b", "c", "d") }
        assertEquals(listOf("a", "c", "b", "x", "d"), stepAmong(all, "c", -1, peer))
        assertEquals(listOf("a", "b", "x", "d", "c"), stepAmong(all, "c", 1, peer))
        assertEquals(listOf("a", "x", "c", "b", "d"), stepAmong(all, "b", 1, peer))
    }

    @Test fun staysAtTheEnds() {
        val peer = { _: String -> true }
        assertNull(stepAmong(listOf("a", "b"), "a", -1, peer))
        assertNull(stepAmong(listOf("a", "b"), "b", 1, peer))
        assertNull(stepAmong(listOf("a"), "a", 1, peer))
        assertEquals(listOf("b", "a"), stepAmong(listOf("a", "b"), "b", -1, peer))
    }

    /** #290: a lone category moves on to the next part of the list; with others there it steps past them first, whichever playlist they're from. */
    @Test fun yourCategoryMovesPastTheEndOfItsPart() {
        fun g(id: Long, at: org.imdtv.iptvtv.data.db.GroupPlacement, playlist: Long = 1) = org.imdtv.iptvtv.data.db.CustomGroupEntity(id, playlist, "$id", 0, at)
        val top = org.imdtv.iptvtv.data.db.GroupPlacement.TOP; val normal = org.imdtv.iptvtv.data.db.GroupPlacement.NORMAL; val bottom = org.imdtv.iptvtv.data.db.GroupPlacement.BOTTOM
        fun move(all: List<org.imdtv.iptvtv.data.db.CustomGroupEntity>, id: Long, by: Int) = moveGroupIn(all, id, by) { it.id != 9L }.map { it.id to it.placement }
        assertEquals(listOf(1L to top), move(listOf(g(1, normal)), 1, -1))
        assertEquals(listOf(1L to bottom), move(listOf(g(1, normal)), 1, 1))
        assertEquals(listOf(1L to top), move(listOf(g(1, top)), 1, -1)) // the very top: stays
        assertEquals(listOf(2L to normal, 1L to normal), move(listOf(g(1, normal), g(2, normal, playlist = 2)), 2, -1))
        assertEquals(listOf(9L to normal, 1L to top), move(listOf(g(9, normal), g(1, normal)), 1, -1)) // 9 is empty, so not shown
        assertEquals(listOf(1L to normal, 2L to normal), move(listOf(g(1, normal), g(2, normal)), 1, 0))
    }
}
