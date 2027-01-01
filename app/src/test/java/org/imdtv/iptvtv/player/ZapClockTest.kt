package org.imdtv.iptvtv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZapClockTest {
    private var t = 100L
    private val z = ZapClock { t }

    @Test fun eachPartIsTimed() {
        z.start(50); t = 450; z.firstBytes(); t = 500; z.firstBytes()
        t = 1_450; assertNull(z.plays())
        t = 1_550; assertEquals(ZapTime(1_500, 400, 1_000, 100, false), z.picture())
        t = 9_000; assertNull(z.picture()); assertNull(z.plays()) // one answer for each
        assertEquals(1_500L, z.average)
    }

    @Test fun thePictureMayComeFirst() {
        z.start(); t = 200; z.firstBytes(); t = 700; assertNull(z.picture())
        t = 1_100; assertEquals(ZapTime(1_000, 100, 900, 0, false), z.plays())
    }

    @Test fun oneOpenedBeforehandSaysSo() {
        z.start(); z.ready(); t = 300; z.plays(); assertEquals(true, z.picture()!!.ready)
    }

    @Test fun afterACancelNothingIsSaid() { z.start(); z.cancel(); z.plays(); assertNull(z.picture()); assertNull(z.average) }
}
