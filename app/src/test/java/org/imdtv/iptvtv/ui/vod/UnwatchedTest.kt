package org.imdtv.iptvtv.ui.vod

import org.imdtv.iptvtv.data.model.Kind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnwatchedTest {
    @Test fun films() { assertTrue(unwatched(Kind.MOVIE, emptySet(), null)); assertFalse(unwatched(Kind.MOVIE, setOf(""), null)) }

    @Test fun seriesComesBackWithNewEpisodes() {
        assertTrue(unwatched(Kind.SERIES, emptySet(), null))
        assertFalse(unwatched(Kind.SERIES, setOf("1", "2"), null)) // episodes not known yet
        assertFalse(unwatched(Kind.SERIES, setOf("1", "2"), listOf("1", "2")))
        assertTrue(unwatched(Kind.SERIES, setOf("1", "2"), listOf("1", "2", "3")))
    }
}
