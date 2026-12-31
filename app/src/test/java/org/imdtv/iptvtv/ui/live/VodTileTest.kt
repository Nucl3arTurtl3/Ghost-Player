package org.imdtv.iptvtv.ui.live

import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.ui.vod.VodItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VodTileTest {
    private val film = VodItem(7, Kind.SERIES, "r", "Show", null, 2020, null, 1, null, 3)

    @Test fun aTileKnowsItsEpisodeAndIsNeverAChannelsId() {
        val t = vodTile(film, "Show S1 E2", "http://x/ep.mkv", "a:b")
        assertTrue(t.id < 0)
        assertEquals(Triple(Kind.SERIES, 7L, "a:b"), t.vodOf())
        assertEquals(3L, t.providerId)
        assertTrue(vodTile(film, "x", "http://x/other.mkv", "").id != t.id)
        assertNull(t.copy(id = 5).vodOf())
    }
}
