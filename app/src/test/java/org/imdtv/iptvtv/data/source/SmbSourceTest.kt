package org.imdtv.iptvtv.data.source

import org.imdtv.iptvtv.data.model.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmbSourceTest {
    @Test fun addressesInEveryShape() {
        assertEquals(Triple("172.16.0.253", "claude", ""), parseShareAddress("""172.16.0.253\claude"""))
        assertEquals(Triple("nas", "Media", "Films/HD"), parseShareAddress("""\\nas\Media\Films\HD\"""))
        assertEquals(Triple("nas", "Media", "Films"), parseShareAddress("smb://nas/Media/Films/"))
        assertEquals(Triple("nas", "Media", ""), parseShareAddress("nas/Media"))
        assertNull(parseShareAddress("nas"))
        assertNull(parseShareAddress(""))
    }

    @Test fun movieTitlesAndYears() {
        assertEquals("Test Pattern" to 2024, movieTitle("Test Pattern (2024)"))
        assertEquals("Another Film" to 2019, movieTitle("Another.Film.2019.1080p"))
        assertEquals("Blade Runner 2049" to 2017, movieTitle("Blade Runner 2049 (2017)"))
        assertEquals("2012" to null, movieTitle("2012"))
        assertEquals("Home Video" to null, movieTitle("Home_Video.720p.x264"))
    }

    @Test fun foldersBecomeCategoriesAndEpisodesGroupIntoShows() {
        val lib = classifyShare(listOf(
            ShareFile("Movies/Test Pattern (2024).mkv", 5), ShareFile("Movies/Another.Film.2019.1080p.mkv", 6),
            ShareFile("Movies/poster.jpg", 1), ShareFile("Movies/.hidden.mkv", 1),
            ShareFile("TV Shows/Test Show/Season 1/Test Show S01E02 The Second One.mp4", 8),
            ShareFile("TV Shows/Test Show/Season 1/Test Show S01E01.mp4", 7),
            ShareFile("TV Shows/Other.Show.1x03.mkv", 9), ShareFile("loose.mp4", 3),
        ))
        assertEquals(listOf("Test Pattern", "Another Film", "loose"), lib.movies.map { it.title })
        assertEquals(listOf("Movies", "Movies", ""), lib.movies.map { it.category })
        assertEquals(listOf("TV Shows/Test Show", "TV Shows/Other Show"), lib.series.map { it.id })
        val show = lib.series.first()
        assertEquals(listOf(1 to 1, 1 to 2), show.episodes.map { it.season to it.number })
        assertEquals(listOf("1", "The Second One"), show.episodes.map { it.title })
        assertEquals(8L, show.added)
        assertEquals(listOf(Triple("Movies", "Movies", Kind.MOVIE), Triple("", "claude", Kind.MOVIE), Triple("TV Shows", "TV Shows", Kind.SERIES)),
            lib.categories("claude"))
    }

    @Test fun aCategoryFolderThatIsTheShow() {
        val s = classifyShare(listOf(ShareFile("Test Show/Season 2/S02E05.mkv", null))).series.single()
        assertEquals("Test Show", s.name)
        assertEquals(2 to 5, s.episodes.single().let { it.season to it.number })
    }

    /** Reddit, 27 Dec: each episode in its own release folder made each episode a show. */
    @Test fun aFolderPerEpisodeIsNotAShow() {
        fun shows(vararg paths: String) = classifyShare(paths.map { ShareFile(it, null) }).series.associate { it.id to it.episodes.map { e -> e.season to e.number } }
        assertEquals(mapOf("SERIEN/LOL Last One Laughing Germany" to listOf(1 to 1, 1 to 2, 2 to 1)), shows(
            "SERIEN/LOL.Last.One.Laughing.Germany.S01E01.German.1080p.WEB.x264-GRP/lol-s01e01.mkv",
            "SERIEN/LOL.Last.One.Laughing.Germany.S01E02.German.1080p.WEB.x264-GRP/lol-s01e02.mkv",
            "SERIEN/LOL.Last.One.Laughing.Germany.S02.German.1080p.WEB.x264-GRP/lol-s02e01.mkv"))
        // The show's own folder still names it, whatever is under it.
        assertEquals(mapOf("TV/Test Show" to listOf(1 to 1, 1 to 2)), shows("TV/Test Show/Test.Show.S01E01.720p/a.s01e01.mkv", "TV/Test Show/Season 1/Test.Show.S01E02.720p/a.s01e02.mkv"))
        // The share opened at the series folder itself.
        assertEquals(mapOf("/Test Show" to listOf(1 to 1, 1 to 2)), shows("Test.Show.S01E01.720p/a.s01e01.mkv", "Test.Show.S01E02.720p/a.s01e02.mkv"))
        // A folder that is nothing but the number: the file's own name.
        assertEquals(mapOf("TV/Test Show" to listOf(1 to 3)), shows("TV/S01E03/Test.Show.S01E03.mkv"))
        // A show whose name only looks like a season stays whole.
        assertEquals(mapOf("TV/Area S4 Stories" to listOf(1 to 1)), shows("TV/Area S4 Stories/S01E01.mkv"))
    }
}
