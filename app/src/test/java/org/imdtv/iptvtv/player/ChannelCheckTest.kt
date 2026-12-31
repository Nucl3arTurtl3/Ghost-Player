package org.imdtv.iptvtv.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.imdtv.iptvtv.data.db.ChannelCheckEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.StreamState
import org.imdtv.iptvtv.data.db.StreamState.*
import org.imdtv.iptvtv.data.db.learned
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelCheckTest {
    private val saved = LinkedHashMap<Long, StreamState>()
    private var sees = true
    private fun ch(id: Int, host: String = "h") = ChannelEntity(id = id.toLong(), providerId = 1, categoryId = null, remoteId = "$id", name = "C$id", logo = null, number = null, tvgId = null, streamUrl = "http://$host/$id")
    private fun TestScope.check(blocked: (ChannelEntity) -> CheckPhase? = { null }, probe: suspend (ChannelEntity) -> Probed?) =
        ChannelCheck(backgroundScope, probe, { saved[it.channelId] = it.state }, { blocked(it) }, { sees }, { sees = true }, now = { 5 })
    private val dead = Probed(DEAD); private val gone = Probed(DEAD, trouble = Trouble.NO_ANSWER); private val good = Probed(OK, 1080, 50, sawPicture = true)
    private fun ChannelCheck.go(list: List<ChannelEntity>) { ask("All", list); start() }
    private val ChannelCheck.r get() = run.value!!
    private fun TestScope.settle() { advanceTimeBy(600_000); testScheduler.runCurrent() }

    @Test fun marksEachAndLeavesLockedOnesOut() = runTest {
        val k = check { when (it.id) { 1L -> good; 2L -> dead; 3L -> null; else -> Probed(BLACK, 720) } }
        k.ask("UK", (1..4).map(::ch)); settle(); assertEquals("asks first", CheckPhase.ASKING, k.r.phase); assertTrue(saved.isEmpty())
        k.start(); settle()
        assertEquals(mapOf(1L to OK, 2L to DEAD, 4L to BLACK), saved.toMap()); assertEquals(1, k.r.skipped); assertEquals(CheckPhase.DONE, k.r.phase)
        assertEquals("the latest first", listOf(4L, 2L, 1L), k.r.done.map { it.first.id })
    }

    @Test fun aServerThatGoesDownMarksNothingAfterIt() = runTest {
        var up = true; var asked = 0
        val k = check { asked++; if (it.id == 4L) up = false; if (up) good else gone }
        k.go((1..60).map(::ch)); settle()
        assertEquals(CheckPhase.SERVER, k.r.phase); assertEquals(setOf(1L, 2L, 3L), saved.keys); assertEquals(3, k.r.done.size)
        assertEquals("three good, eight that didn't answer, one good one again", 12, asked)
    }

    @Test fun deadOnesAmongGoodOnesAreMarkedHoweverMany() = runTest {
        val k = check { if (it.id == 1L || it.id == 30L) good else gone }
        k.go((1..30).map(::ch)); settle()
        assertEquals(CheckPhase.DONE, k.r.phase); assertEquals(30, saved.size); assertEquals(28, saved.values.count { it == DEAD })
    }

    @Test fun channelsOfManyServersAreEachTheirOwn() = runTest {
        val k = check { gone }
        k.go((1..20).map { ch(it, "h$it") }); settle()
        assertEquals(CheckPhase.DONE, k.r.phase); assertEquals(20, saved.size)
    }

    @Test fun aRefusalIsTriedOnceMore() = runTest {
        val tries = HashMap<Long, Int>()
        val k = check { val n = tries.merge(it.id, 1, Int::plus)!!; if (it.id == 1L && n == 2) good else Probed(DEAD, trouble = Trouble.REFUSED) }
        k.go(listOf(ch(1), ch(2))); settle()
        assertEquals(mapOf(1L to 2, 2L to 2), tries); assertEquals(mapOf(1L to OK, 2L to DEAD), saved.toMap())
    }

    @Test fun blackCountsOnlyOnADeviceThatCanSee() = runTest {
        sees = false
        val dark = Probed(BLACK, 1080)
        val a = check { if (it.id == 3L) good else dark }
        a.go((1..3).map(::ch)); settle(); assertEquals(listOf(BLACK, BLACK, OK), (1L..3).map(saved::get)); assertTrue(sees)
        sees = false; saved.clear()
        val b = check { if (it.id == 3L) Probed(BLACK) else dark }
        b.go((1..3).map(::ch)); settle(); assertEquals("its size is all that is sure; sound without a picture is sure too", listOf(OK, OK, BLACK), (1L..3).map(saved::get))
    }

    @Test fun stopsForARecordingOrWithoutTheInternet() = runTest {
        val k = check(blocked = { if (it.id == 3L) CheckPhase.BUSY else null }) { good }
        k.go((1..9).map(::ch)); settle(); assertEquals(CheckPhase.BUSY, k.r.phase); assertEquals(2, saved.size)
        saved.clear(); var net = true
        val o = check(blocked = { if (net) null else CheckPhase.OFFLINE }) { if (it.id == 2L) net = false; if (net) good else dead }
        o.go((1..9).map(::ch)); settle(); assertEquals(CheckPhase.OFFLINE, o.r.phase); assertEquals("the one open when it went says nothing", setOf(1L), saved.keys)
    }

    @Test fun stoppedKeepsWhatItFound() = runTest {
        val k = check { kotlinx.coroutines.delay(1_000); good }
        k.go((1..9).map(::ch)); advanceTimeBy(4_000); k.stop(); settle()
        assertEquals(CheckPhase.DONE, k.r.phase); assertEquals(saved.size, k.r.done.size); assertTrue(saved.size in 1..3)
        k.close(); assertNull(k.run.value)
    }

    @Test fun watchingSaysMoreButASlowLineDoesNotSayLess() {
        fun old(s: StreamState, h: Int, at: Long = 0) = ChannelCheckEntity(1, s, h, 0, at)
        assertEquals(720, learned(null, 1, 720, 50, 9)!!.height)
        assertNull(learned(old(OK, 1080), 1, 480, 50, 9)); assertNull(learned(old(OK, 1080), 1, 1080, 50, 9)); assertEquals(2160, learned(old(OK, 1080), 1, 2160, 50, 9)!!.height)
        assertEquals(OK, learned(old(DEAD, 0), 1, 480, 25, 9)!!.state); assertEquals("a week later it may really be smaller", 480, learned(old(OK, 1080), 1, 480, 50, 8 * 24 * 3_600_000L)!!.height)
    }

    @Test fun blackAndNot() {
        assertTrue(allBlack(IntArray(9) { 0xFF101010.toInt() })); assertFalse(allBlack(IntArray(9) { if (it == 4) 0xFF3080C0.toInt() else 0xFF000000.toInt() }))
    }
}
