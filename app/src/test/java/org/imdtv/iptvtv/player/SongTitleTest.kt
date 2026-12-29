/*
 * From OpenTV (app.opentv.radio.SongTitleTest), Copyright (C) 2026 The OpenTV Contributors, GNU General Public License v3.0 or later.
 */
package org.imdtv.iptvtv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongTitleTest {
    private fun title(title: String?, artist: String? = null) = songTitle(artist, title, "Harbour FM")

    @Test
    fun `the one line most stations send`() {
        assertEquals("The Example Band - A Song", title("The Example Band - A Song"))
        assertEquals("The Example Band - A Song", title("  The Example Band  -\tA Song - "))
        assertEquals("Пример - Песня", title("Пример - Песня"))
    }

    @Test
    fun `artist and title sent apart`() {
        assertEquals("The Example Band - A Song", title("A Song", "The Example Band"))
        assertEquals("The Example Band - A Song", title("The Example Band - A Song", "the example band"))
        assertEquals("The Example Band", title(null, "The Example Band"))
        assertEquals("A Song", title("A Song", ""))
    }

    @Test
    fun `codes left in by the station's software`() {
        assertEquals("Rock & Roll 'Til Late", title("Rock &amp; Roll &#39;Til Late"))
        assertEquals("\"Quoted\" <live>", title("&quot;Quoted&quot; &lt;live&gt;"))
    }

    @Test
    fun `a title wrapped in advertising fields`() {
        assertEquals("The Example Band - A Song", title("""The Example Band - text="A Song" song_spot="M" MediaBaseId="12" itunesTrackId="0""""))
    }

    @Test
    fun `nothing worth showing`() {
        for (empty in listOf(null, "", " ", "-", " - ", "***", "Harbour FM", "harbour fm - HARBOUR FM", "https://harbour.example", "\u0000")) {
            assertNull(title(empty))
        }
        assertNull(title("-", "Harbour FM"))
        assertNull(title("Harbour FM", "Harbour FM"))
    }

    @Test
    fun `a song that merely mentions the station stays`() {
        assertEquals("Harbour FM Breakfast", title("Harbour FM Breakfast"))
    }
}
