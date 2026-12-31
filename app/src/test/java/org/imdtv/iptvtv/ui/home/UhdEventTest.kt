package org.imdtv.iptvtv.ui.home

import org.imdtv.iptvtv.data.db.PopularRow
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.data.sports.Game
import org.imdtv.iptvtv.data.sports.GameState
import org.imdtv.iptvtv.data.sports.Side
import org.imdtv.iptvtv.data.sports.leagueById
import org.junit.Assert.assertEquals
import org.junit.Test

class UhdEventTest {
    private fun p(title: String, desc: String? = null) = GuideProgramme(title, desc, null, 0, 1)
    private fun row(id: Long, name: String) = PopularRow(id, name, "GB")
    private fun side(name: String) = Side(name, name, name, name, null, null)
    private val playing = listOf(Game("1", leagueById("soccer/eng.2")!!, "EFL", null, 0, GameState.IN, "", side("Arsenal"), side("Everton"), emptyList()))
    private val rows = listOf(row(1, "UK: Sky Sports Main Event HD"), row(2, "UK: TNT Sports Ultimate UHD"), row(3, "UK: Sky Sports Main Event UHD"),
        row(4, "UK: Sky Sports Golf UHD"), row(5, "UK: Sky Sports Main Event FHD"), row(6, "UHD EVENT 01: Arsenal v Everton"), row(7, "UHD EVENT 02: Leeds v Hull"))

    private fun find(card: GuideProgramme, now: Map<Long, GuideProgramme>, games: List<Game> = playing, id: Long = 1) =
        uhdEvents(id, rows.first { it.id == id }.name, card, rows, { now[it] }, games)

    @Test fun nameFirstThenTheSameGame() = assertEquals(listOf(3L, 2L, 6L),
        find(p("Live: Arsenal v Everton"), mapOf(2L to p("PL Football", "Arsenal vs Everton from the Emirates."), 4L to p("Live Golf"))))

    @Test fun nameAloneIsEnough() = assertEquals(listOf(3L), find(p("Live Darts"), emptyMap(), emptyList()))

    @Test fun sameFixtureWithoutSportsHub() = assertEquals(listOf(3L, 2L, 6L),
        find(p("Live: Arsenal v Everton"), mapOf(2L to p("LIVE Arsenal v Everton")), emptyList()))

    @Test fun aGenericTitleNeedsTheSameDescription() {
        assertEquals(listOf(3L), find(p("Live Golf", "Day one"), mapOf(4L to p("Live Golf", "The Masters")), emptyList()))
        assertEquals(listOf(3L), find(p("Live Golf"), mapOf(4L to p("Live Golf")), emptyList()))
        assertEquals(listOf(3L, 4L), find(p("Live Golf", "Day one"), mapOf(4L to p("Live Golf", "Day one")), emptyList()))
    }

    @Test fun neverHighlightsAGoalsShowOrAnotherGame() = assertEquals(listOf(3L, 6L), find(p("Live: Arsenal v Everton"), mapOf(
        2L to p("Arsenal v Everton Highlights"), 4L to p("Goals Show", "Arsenal v Everton, Leeds v Hull and Fulham v Stoke"))))

    @Test fun aUhdCardHasNothingBetter() = assertEquals(emptyList<Long>(), find(p("Live: Arsenal v Everton"), emptyMap(), id = 3))
}
