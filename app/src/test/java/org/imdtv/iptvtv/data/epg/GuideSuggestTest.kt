package org.imdtv.iptvtv.data.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class GuideSuggestTest {
    private fun e(id: String, vararg names: String) = GuideEntry(1, id, names.toList())
    private val all = listOf(e("ESPN.us", "ESPN"), e("ESPN2.us", "ESPN2"), e("ESPNU.us", "ESPNU"), e("TSN1.ca", "TSN 1"), e("TSN2.ca", "TSN 2"), e("BBCOne.uk", "BBC One London"),
        e("SkySportsNews.uk", "Sky Sports News"), e("SkySportsNews.de", "Sky Sports News"), e("cnn.ca", "CNN"), e("cnn.us", "CNN"), e("nat.us", "National Geographic Wild"))
    private val s = GuideSuggester(all)
    private fun best(n: String, country: String? = null) = s.suggest(n, country).firstOrNull()?.entry?.xmltvId

    @Test fun findsTheRightOneDespiteTagsSpacingAndTypos() {
        assertEquals("ESPN2.us", best("US: ESPN 2 FHD"))
        assertEquals("ESPN.us", best("AM | US: ESPN ᴴᴰ"))
        assertEquals("TSN1.ca", best("[CA] TSN1"))
        assertEquals("BBCOne.uk", best("UK| BBC 1"))
        assertEquals("nat.us", best("National Geografic Wild 4K"))
        assertEquals("SkySportsNews.uk", best("UK: SkySports News"))
    }

    @Test fun theCountryDecidesBetweenNamesakes() {
        assertEquals("SkySportsNews.de", best("Sky Sports News HD", "DE")); assertEquals("cnn.ca", best("CNN", "CA")); assertEquals("cnn.us", best("US: CNN", "CA"))
    }

    @Test fun nothingForAStranger() { assertEquals(null, best("Zebra Kanal")); assertEquals(null, best("HD")); assertEquals(null, best("")) }

    @Test fun onlySureOnesAreLinkedWithoutALook() {
        fun sure(n: String, live: Set<String> = emptySet(), c: String? = null) = GuideSuggester.isSure(GuideSuggester(all) { it.xmltvId in live }.suggest(n, c)) { it.xmltvId in live }
        assertTrue(sure("US: ESPN 2"))
        assertTrue(sure("UK: Sky Sports News"))
        assertFalse(sure("Sky Sports News"))                          // two countries, nothing to tell them apart
        assertTrue(sure("CNN", setOf("cnn.us")))                      // the same name twice, one with programmes
        assertFalse(sure("TSN 3")); assertFalse(sure("Zebra Kanal"))
    }

    @Test fun distances() {
        assertEquals(1, GuideSuggester.distance("sport", "sports", 2)); assertEquals(2, GuideSuggester.distance("abc", "xyz", 1)); assertEquals(0, GuideSuggester.distance("a", "a", 0))
    }

    @Test fun aBigGuideIsQuick() {
        val words = listOf("sport", "news", "cinema", "kids", "music", "family", "action", "world", "nature", "comedy")
        val many = (0 until 40_000).map { i -> e("id$i.us", "${words[i % 10]} ${words[i / 10 % 10]} channel $i") }
        val t = System.nanoTime()
        val big = GuideSuggester(many)
        repeat(1_000) { big.suggest("US: ${words[it % 10]} ${words[it / 10 % 10]} chanel ${it * 37} HD") }
        assertTrue("took ${(System.nanoTime() - t) / 1_000_000} ms", System.nanoTime() - t < 20_000_000_000L)
    }

    @Test fun freeGuideList() {
        val html = """<a href="../">../</a>
            <a href="epg_ripper_ALL_SOURCES1.xml.gz">epg_ripper_ALL_SOURCES1.xml.gz</a>   27-Dec-2026 05:00   209715200
            <a href="epg_ripper_BEIN1.xml.gz">epg_ripper_BEIN1.xml.gz</a>   27-Dec-2026 05:00   1048576
            <a href="epg_ripper_BR2.xml.gz">epg_ripper_BR2.xml.gz</a>   27-Dec-2026 05:00   500
            <a href="epg_ripper_DUMMY_CHANNELS.xml.gz">epg_ripper_DUMMY_CHANNELS.xml.gz</a>   27-Dec-2026 05:00   500
            <a href="epg_ripper_UK1.xml.gz">epg_ripper_UK1.xml.gz</a>   27-Dec-2026 05:00   9000000
            <a href="epg_ripper_UK1.txt">epg_ripper_UK1.txt</a>
            <a href="epg_ripper_US_LOCALS1.xml.gz">epg_ripper_US_LOCALS1.xml.gz</a>   27-Dec-2026 05:00   70000000
            <a href="epg_ripper_ZZTOP_TV1.xml.gz">epg_ripper_ZZTOP_TV1.xml.gz</a>"""
        val l = FreeGuide.parse(html)
        assertEquals(listOf("beIN", "Brazil 2", "United Kingdom", "Zztop TV"), l.map { it.name(Locale.ENGLISH) }) // US locals: too big
        assertEquals(listOf(null, "BR", "GB", null), l.map { it.country }); assertEquals(listOf(1048576L, 500L, 9000000L, null), l.map { it.bytes })
        assertEquals("https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz", l[2].url)
    }

    @Test fun aGuideThatRunsOutIsFetchedInTime() {
        val h = 3_600_000L; val t = 1_000 * h
        assertEquals(null, GuideRunsOut.endsAt(emptyList(), t)); assertEquals(null, GuideRunsOut.endsAt(listOf(t, t + 60_000), t)) // event channels only
        val end = GuideRunsOut.endsAt(List(30) { t + 10 * h } + List(10) { t + 48 * h } + t, t)!!
        assertEquals(t + 10 * h, end)
        assertEquals(t + 48 * h, GuideRunsOut.endsAt(List(5) { t + 6 * h } + List(95) { t + 48 * h }, t)) // a few short ones don't count
        assertEquals(t + 9 * h, GuideRunsOut.earlyAt(end, t, t + 12 * h, null))
        assertEquals(null, GuideRunsOut.earlyAt(end, t, t + 6 * h, null))            // the normal update comes first
        assertEquals(null, GuideRunsOut.earlyAt(end, t, t + 12 * h, tried = end))    // tried, nothing later
        assertEquals(t + 9 * h, GuideRunsOut.earlyAt(end, t, t + 12 * h, tried = t)) // the last early one did help
        assertEquals(t + h, GuideRunsOut.earlyAt(t + h, t, t + 12 * h, null))        // not every few minutes
    }
}
