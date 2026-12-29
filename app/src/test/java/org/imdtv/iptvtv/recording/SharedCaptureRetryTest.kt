package org.imdtv.iptvtv.recording

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class SharedCaptureRetryTest {
    /** A connection that was over before the recording had joined it left the channel stuck: the next try waited for ever (GitHub, 29 Dec). */
    @Test fun aChannelRefusedAtOnceCanBeTriedAgain() = runBlocking {
        val shared = SharedCapture(StreamCapture(OkHttpClient())); val opened = AtomicInteger(); val tries = 500
        val done = withTimeoutOrNull(45_000) { withContext(Dispatchers.IO) {
            (1L..8L).map { ch -> async { repeat(tries) {
                assertEquals(CaptureEnd.NoLink("no"), shared.capture(ch, ByteArrayOutputStream(), Long.MAX_VALUE, { null }, {}) { opened.incrementAndGet(); throw java.io.IOException("no") })
            } } }.awaitAll()
        } }
        assertNotNull("stuck after ${opened.get()} connections", done)
        assertEquals("one connection a try", 8 * tries, opened.get())
    }
}
