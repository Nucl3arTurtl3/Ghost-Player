package org.imdtv.iptvtv.ui.sports

import org.junit.Assert.assertEquals
import org.junit.Test

class GameEditTest {
    @Test fun addingAndTakingOffUndoEachOther() {
        val e = GameEdit().toggled(5, shown = false, found = false) // the user's own
        assertEquals(GameEdit(listOf(5)), e)
        assertEquals(GameEdit(), e.toggled(5, shown = true, found = false))
        val off = GameEdit().toggled(7, shown = true, found = true) // one the guide found
        assertEquals(GameEdit(removed = listOf(7)), off)
        assertEquals(GameEdit(), off.toggled(7, shown = false, found = true))
    }

    @Test fun keptAsText() = listOf(GameEdit(), GameEdit(listOf(1, 2)), GameEdit(listOf(1), listOf(3, 4))).forEach { assertEquals(it, GameEdit.parse(it.toString())) }
}
