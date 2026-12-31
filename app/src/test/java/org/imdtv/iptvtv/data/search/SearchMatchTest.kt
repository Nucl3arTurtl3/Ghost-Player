package org.imdtv.iptvtv.data.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchMatchTest {
    @Test fun foldMatchesSmallLetters() {
        assertTrue(matchesAll(foldForSearch("UK: SKY ᴴᴰ ³⁸⁴⁰ᴾ"), queryWords("hd 3840p")))
        assertFalse(matchesAll(foldForSearch("Télé"), queryWords("tele")))
    }

    @Test fun wordsAnyOrder() {
        assertTrue(matchesAll(foldForSearch("4K-TOP - A Minecraft Movie (2025)"), queryWords("minecraft 4k")))
        assertFalse(matchesAll(foldForSearch("4K-TOP - A Minecraft Movie (2025)"), queryWords("minecraft 8k")))
    }

    @Test fun blankQueryReturnsNothing() {
        assertTrue(queryWords("   ").isEmpty())
        assertTrue(queryWords("").isEmpty())
        assertEquals(listOf("b"), queryWords(" B "))
    }

    @Test fun rankStartsWithFirst() {
        val hits = listOf("Sky News", "BBC Sky", "Sky Atlantic").map { Hit(it, foldForSearch(it)) }
        assertEquals(listOf("Sky Atlantic", "Sky News", "BBC Sky"), rank(hits, queryWords("sky")))
    }

    @Test fun rankByNumberOnTie() {
        val hits = listOf(Hit("two", "bbc one", 2), Hit("none", "bbc one", null), Hit("one", "bbc one", 1))
        assertEquals(listOf("one", "two", "none"), rank(hits, queryWords("bbc")))
    }

    @Test fun everyPlaylistGetsPlacesInTheResults() {
        val a = List(90) { "a$it" }; val b = List(80) { "b$it" }; val c = listOf("c0", "c1")
        val r = share(listOf(a, b, c), 50)
        assertEquals(listOf(24, 24, 2), listOf("a", "b", "c").map { k -> r.count { it.startsWith(k) } }) // what c leaves goes to the others
        assertEquals("a0", r.first())
        assertEquals(a.take(50), share(listOf(a), 50)); assertEquals(c, share(listOf(c, emptyList()), 50))
    }

    private fun finds(q: String, name: String) = matchesLoose(looseForSearch(name), looseWords(q))
    @Test fun looseFindsItHoweverItIsWritten() {
        for ((q, name) in listOf("spiderman" to "EN - Spider-Man: No Way Home (2021)", "spider man" to "Spiderman 2", "spider-man" to "Spider Man", "spiderm" to "Spider-Man",
            "pokemon" to "Pokémon", "télé" to "Tele 5", "tele" to "Télé", "oceans eleven" to "Ocean’s Eleven", "ocean's" to "Oceans Twelve", "mash" to "M*A*S*H", "swat" to "S.W.A.T. (2017)", "walle" to "WALL·E",
            "xmen" to "X-Men: Apocalypse", "x-men" to "XMen", "fast and furious" to "Fast & Furious 9", "fast & furious" to "Fast and Furious", "strasse" to "Straße", "canal+" to "Canal+ Sport", "uk" to "U.K. News",
            "man spider" to "Spider-Man", "hd 3840p" to "UK: SKY ᴴᴰ ³⁸⁴⁰ᴾ", "матрица" to "Матрица 4K", "進撃" to "進撃の巨人"))
            assertTrue("$q → $name (${looseForSearch(name)})", finds(q, name))
    }
    @Test fun looseDoesNotRunWild() {
        for ((q, name) in listOf("hero" to "The Rocky Road", "ab" to "A Boy", "spiderman" to "Spider Woman", "canal+" to "Canal 5", "ant" to "Pan Tau", "batman" to "The Bat Mansion Is Here".replace("Mansion", "Cave")))
            assertFalse("$q → $name", finds(q, name))
        assertTrue(looseWords(" - ? ").isEmpty())
    }
    @Test fun looseRanksRunTogetherNamesFirstToo() {
        val hits = listOf("The Amazing Spider-Man", "Spider-Man 2", "Spiderman").map { Hit(it, looseForSearch(it)) }
        assertEquals(listOf("Spider-Man 2", "Spiderman", "The Amazing Spider-Man"), rankLoose(hits, looseWords("spiderman")))
    }
}
