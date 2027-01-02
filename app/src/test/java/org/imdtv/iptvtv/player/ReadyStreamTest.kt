package org.imdtv.iptvtv.player

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReadyStreamTest {
    private val film = File("../desktop/ci/sample.ts").readBytes() // a key picture every 2 s, 20 s
    private val server = MockWebServer()
    @After fun stop() { runCatching { server.shutdown() } }

    private fun pid(b: ByteArray, i: Int) = (b[i + 1].toInt() and 0x1F shl 8) or (b[i + 2].toInt() and 0xFF)
    private fun key(b: ByteArray, i: Int) = b[i + 3].toInt() and 0x20 != 0 && b[i + 4].toInt() and 0xFF > 0 && b[i + 5].toInt() and 0x40 != 0
    private fun KeyStart.feed(b: ByteArray, upTo: Int, step: Int) { var i = 0; while (i < upTo) { val n = minOf(step, upTo - i); add(b.copyOfRange(i, i + n), n); i += n } }

    @Test fun whatIsKeptStartsWithTheTablesAndAKeyPicture() {
        for (step in listOf(188, 1000, 32 * 1024)) for (part in listOf(.3, .55, .8)) {
            val k = KeyStart(1_500, 24 shl 20, clock = { 0 })
            val upTo = (film.size * part).toInt()
            k.feed(film, upTo, step)
            assertTrue(k.ready)
            val b = k.take()
            assertEquals(0, pid(b, 0))
            val video = (0 until b.size - 188 step 188).first { pid(b, it) == 0x100 }
            assertTrue("$step $part", key(b, video))
            // no more than one key picture's distance above what was asked for, and nothing missing at the end
            assertTrue("${b.size}", b.size < film.size * 5 / 20)
            assertArrayEquals(film.copyOfRange(upTo - 1000, upTo), b.copyOfRange(b.size - 1000, b.size))
        }
    }

    @Test fun untilThereIsEnoughEverythingIsKept() {
        val k = KeyStart(1_500, 24 shl 20, clock = { 0 })
        val few = film.size / 25
        k.feed(film, few, 5000)
        assertFalse(k.ready)
        assertArrayEquals(film.copyOf(few), k.take())
    }

    @Test fun whatArrivesAfterwardsIsHandedOverOnce() {
        val k = KeyStart(1_500, 24 shl 20, clock = { 0 })
        k.feed(film, 1_000_000, 7000); k.take()
        k.add(film.copyOfRange(1_000_000, 1_000_500), 500)
        assertArrayEquals(film.copyOfRange(1_000_000, 1_000_500), k.rest())
        assertEquals(0, k.rest().size)
    }

    @Test fun itNeverKeepsMoreThanItMay() {
        val k = KeyStart(60_000, 400_000, clock = { 0 })
        var i = 0
        while (i < film.size) { val n = minOf(9000, film.size - i); k.add(film.copyOfRange(i, i + n), n); i += n; assertTrue(k.size <= 400_000) }
        val b = k.take() // still something to start from
        assertEquals(0, pid(b, 0)); assertTrue(key(b, (0 until b.size - 188 step 188).first { pid(b, it) == 0x100 }))
    }

    @Test fun aStreamCutInTheMiddleOfAPacketAndNoiseAreNoTrouble() {
        val k = KeyStart(1_500, 24 shl 20, clock = { 0 })
        val odd = film.copyOfRange(77, 900_000) + ByteArray(333) { 0x47 } + film.copyOfRange(900_001, 1_500_000)
        k.feed(odd, odd.size, 4096)
        assertTrue(k.ready)
        val junk = KeyStart(1_500, 100_000, clock = { 0 })
        junk.feed(ByteArray(500_000) { (it * 31).toByte() }, 500_000, 3000)
        assertTrue(junk.size <= 100_000); assertFalse(junk.ready)
    }

    // --- the connection ---

    private fun source() = DefaultHttpDataSource.Factory().createDataSource()
    private fun spec() = DataSpec(android.net.Uri.parse(server.url("/live/1.ts").toString()))
    private fun until(what: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!what()) { check(System.nanoTime() < end) { "never" }; Thread.sleep(10) } }
    private fun FromReady.all(): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(20_000); while (true) { val n = read(b, 0, b.size); if (n == C.RESULT_END_OF_INPUT) return o.toByteArray(); o.write(b, 0, n) } }

    @Test fun theStreamGoesOnWithoutAGapWhenItIsTaken() {
        server.enqueue(MockResponse().setBody(Buffer().write(film)).throttleBody(300_000, 100, TimeUnit.MILLISECONDS))
        val r = ReadyStream(source(), spec(), 1_500, 24 shl 20) { }
        until { r.ready }
        val f = FromReady(r, source())
        f.open(spec())
        val got = f.all()
        val tail = got.copyOfRange(got.size - 1_000_000, got.size)
        assertArrayEquals(film.copyOfRange(film.size - 1_000_000, film.size), tail)
        assertEquals(1, server.requestCount)
        assertEquals(0, pid(got, 0))
        f.close()
        // Opened again (the connection was lost): the usual way.
        server.enqueue(MockResponse().setBody("again"))
        f.open(spec()); assertEquals("again", String(f.all())); f.close()
        assertEquals(2, server.requestCount)
    }

    @Test fun aConnectionStillBeingMadeIsWaitedFor() {
        // At a pace: one that is over before it is taken is rightly asked for again.
        server.enqueue(MockResponse().setBody(Buffer().write(film)).throttleBody(300_000, 100, TimeUnit.MILLISECONDS).setHeadersDelay(400, TimeUnit.MILLISECONDS))
        val f = FromReady(ReadyStream(source(), spec(), 1_500, 24 shl 20) { }, source())
        f.open(spec())
        val got = f.all()
        assertArrayEquals(film.copyOfRange(film.size - 1_000_000, film.size), got.copyOfRange(got.size - 1_000_000, got.size))
        assertEquals(1, server.requestCount)
    }

    @Test fun aRefusedConnectionFallsBackToTheUsualOne() {
        server.enqueue(MockResponse().setResponseCode(403)); server.enqueue(MockResponse().setBody("usual"))
        var why: Exception? = null
        val r = ReadyStream(source(), spec(), 1_500, 24 shl 20) { why = it }
        until { why != null }
        assertFalse(r.ready); assertNull(r.take())
        val f = FromReady(r, source())
        f.open(spec()); assertEquals("usual", String(f.all()))
    }

    @Test fun lettingGoClosesItWithoutACall() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        var said = false
        val r = ReadyStream(source(), spec(), 1_500, 24 shl 20) { said = true }
        until { server.requestCount == 1 }
        val waits = Thread { runCatching { r.take() } }.apply { start() }
        r.close(); waits.join(3_000)
        assertFalse(waits.isAlive); Thread.sleep(200); assertFalse(said)
    }
}
