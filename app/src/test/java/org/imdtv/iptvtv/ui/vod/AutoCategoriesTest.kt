package org.imdtv.iptvtv.ui.vod

import kotlinx.coroutines.launch
import org.imdtv.iptvtv.data.addons.TmdbTitleEntity
import org.imdtv.iptvtv.data.db.TitleRow
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoCategoriesTest {
    private fun e(key: String, genres: String, pop: Double) = key to TmdbTitleEntity(key, genres, pop, 0)

    @Test fun oncePerTitleAcrossPlaylists() {
        val rows = listOf(TitleRow(1, 1, "Alien (1979)", null, 0), TitleRow(2, 2, "Alien [1979]", null, 0))
        assertEquals(listOf(1L), genreIndex(rows, mapOf(e("MOVIE|alien|1979", "27,878", 50.0)), false)[27])
    }

    @Test fun mostPopularFirstAndNoGenreLeftOut() {
        val rows = listOf(TitleRow(1, 1, "Small", 2001, 0), TitleRow(2, 1, "Big", 2002, 0), TitleRow(3, 1, "Unknown", 2003, 0))
        val cache = mapOf(e("MOVIE|small|2001", "27", 5.0), e("MOVIE|big|2002", "27", 50.0), e("MOVIE|unknown|2003", "", 0.0))
        val idx = genreIndex(rows, cache, false)
        assertEquals(listOf(2L, 1L), idx[27])
        assertEquals(setOf(27), idx.keys)
    }

    @Test fun aTitleWithoutYearMatchesByName() {
        val rows = listOf(TitleRow(1, 1, "Alien", null, 0))
        assertEquals(listOf(1L), genreIndex(rows, mapOf(e("MOVIE|alien|1979", "27", 50.0)), false)[27])
    }

    @Test fun scopeActiveOnly() {
        val rows = listOf(TitleRow(1, 1, "Alien (1979)", null, 0))
        assertEquals(mapOf(27 to listOf(1L)), genreIndex(rows, mapOf(e("MOVIE|alien|1979", "27", 50.0)), false))
    }

    @Test fun trendingOrderAndMissingTitlesSkipped() {
        val rows = listOf(TitleRow(10, 1, "A", 2025, 0), TitleRow(11, 1, "B", null, 0))
        assertEquals(listOf(11L, 10L), trendingIds(rows, listOf("MOVIE|b|2026", "MOVIE|x|2020", "MOVIE|a|2025"), false))
    }

    @Test fun copyInTheTvsLanguageFirst() {
        val rows = listOf("ES - Inception (2010)", "8K - Inception (2010)", "EN - Inception (2010)", "4K-DE-DV - Inception (2010)").mapIndexed { i, n -> TitleRow(i.toLong(), 1, n, null, 0) }
        assertEquals(2L, titleIndex(rows, false, "English").values.single())
        assertEquals(3L, titleIndex(rows, false, "German").values.single())
        assertEquals(1L, titleIndex(rows, false, "French").values.single())
        assertEquals(0L, titleIndex(rows.take(1), false, "English").values.single())
    }

    @Test fun newValuesComeLessAndLess() = kotlinx.coroutines.test.runTest {
        val version = kotlinx.coroutines.flow.MutableStateFlow(0)
        val at = ArrayList<Long>()
        backgroundScope.launch { version.lessAndLess().collect { at += testScheduler.currentTime / 60_000 } }
        backgroundScope.launch { while (true) { kotlinx.coroutines.delay(12_000); version.value++ } } // a batch every 12 s
        testScheduler.advanceTimeBy(130 * 60_000L)
        assertEquals(listOf(0L, 1, 3, 7, 15, 31, 61, 91, 121), at)
    }
}
