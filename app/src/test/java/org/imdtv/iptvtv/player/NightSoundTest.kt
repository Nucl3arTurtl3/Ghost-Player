package org.imdtv.iptvtv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class NightSoundTest {
    private val rate = 48_000
    private fun tone(db: Double, seconds: Double) = ShortArray((rate * seconds).toInt() * 2) { i -> (sin((i / 2) * 2 * Math.PI * 440 / rate) * 32767 * Math.pow(10.0, db / 20)).toInt().toShort() }
    private fun db(s: ShortArray, from: Int, to: Int) = 20 * log10(sqrt((from until to).sumOf { s[it].toDouble() * s[it] } / (to - from)) / 32767 * sqrt(2.0))

    @Test fun voicesComeUpAndBangsGoDown() {
        val s = tone(-38.0, 2.0) + tone(-3.0, 2.0) + tone(-38.0, 3.0); val n = NightLevel(rate, 2); n.work(s, s.size)
        val quiet = db(s, rate * 3, rate * 4); val loud = db(s, rate * 7, rate * 8); val after = db(s, rate * 13, rate * 14)
        assertTrue("$quiet", quiet in -28.0..-24.0); assertTrue("$loud", loud in -16.0..-10.0); assertEquals(quiet, after, 1.0)
    }
    @Test fun aBangIsNeverBrokenOff() { // full loudness after silence: no sample goes round
        val s = tone(-45.0, 1.0) + tone(0.0, .5); NightLevel(rate, 2).work(s, s.size)
        for (i in 2 until s.size step 2) assertTrue(abs(s[i] - s[i - 2]) < 9_000)
        assertTrue(s.maxOf { abs(it.toInt()) } <= 32_001)
    }
    @Test fun silenceStaysSilent() { assertEquals(1.0, NightLevel.gainFor(0.0), 0.0); assertEquals(1.0, NightLevel.gainFor(32768.0 * 32768 * Math.pow(10.0, -6.5)), .01) }
    @Test fun aStereoSecondIsCheap() {
        val s = tone(-30.0, 60.0); val t = System.nanoTime(); NightLevel(rate, 2).work(s, s.size); val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("a minute took $ms ms", ms < 1_500)
    }
}
