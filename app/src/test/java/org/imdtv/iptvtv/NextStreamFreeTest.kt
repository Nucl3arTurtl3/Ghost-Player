package org.imdtv.iptvtv

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Get the Next Channel Ready never takes a stream the login doesn't have. */
@RunWith(RobolectricTestRunner::class)
@Config(application = IptvApp::class, sdk = [34])
class NextStreamFreeTest {
    private val c get() = ApplicationProvider.getApplicationContext<IptvApp>().container
    private val server = MockWebServer()
    private var id = 0L
    @After fun stop() { runCatching { server.shutdown() } }

    private fun free(max: Int?, active: Int, watching: Boolean = true, kept: Int? = null): Boolean = runBlocking {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) =
            if (max == null) MockResponse().setResponseCode(500) else MockResponse().setBody("""{"user_info":{"auth":1,"status":"Active","max_connections":"$max","active_cons":"$active"},"server_info":{}}""") }
        c.streamFree(ProviderEntity(id = ++id, type = ProviderType.XTREAM, name = "p", url = server.url("/").toString().trimEnd('/'), username = "u", password = "p", userAgent = null, streamFormat = org.imdtv.iptvtv.data.model.StreamFormat.TS, epgOverrideUrls = emptyList(), lastSync = null, maxConnections = kept), watching)
    }

    @Test fun oneStreamIsForTheChannelPlaying() { assertFalse(free(1, 1)); assertFalse(free(1, 0)) }
    @Test fun twoStreamsLeaveOneFree() { assertTrue(free(2, 1)); assertTrue(free(2, 0)) }
    @Test fun anotherDevicesStreamCounts() { assertFalse(free(2, 2)); assertTrue(free(3, 2)) }
    @Test fun aProviderThatDoesntAnswerGoesByWhatItSaidLast() { assertFalse(free(null, 0, kept = 1)); assertTrue(free(null, 0, kept = 2)); assertTrue(free(null, 0)) }
    @Test fun noneWhileMultiWatchPlays() { c.tilesPlaying = 2; try { assertFalse(free(5, 1)) } finally { c.tilesPlaying = 0 } }
}
