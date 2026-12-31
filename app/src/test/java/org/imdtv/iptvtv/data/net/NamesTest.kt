package org.imdtv.iptvtv.data.net

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.imdtv.iptvtv.data.settings.DnsChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NamesTest {
    /** What a service knows; null = it answers with an error. */
    private class Service(var known: Map<String, String>?) {
        val server = MockWebServer().apply { dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.requestUrl!!.queryParameter("name"); val type = request.requestUrl!!.queryParameter("type")!!
                val k = known ?: return MockResponse().setResponseCode(503)
                val at = k[name]?.takeIf { (':' in it) == (type == "28") }
                val rows = listOf("""{"name":"$name","type":5,"TTL":9,"data":"alias.test."}""") + listOfNotNull(at?.let { """{"name":"$name","type":$type,"TTL":300,"data":"$it"}""" })
                return MockResponse().setBody("""{"Status":${if (name in k) 0 else 3}${if (name in k) ""","Answer":[${rows.joinToString()}]""" else ""}}""")
            }
        } }
        val url get() = server.url("/dns-query")
    }
    private val cloudflare = Service(mapOf("tv.provider.com" to "203.0.113.5", "six.provider.com" to "2001:db8::5"))
    private val google = Service(mapOf("tv.provider.com" to "203.0.113.8", "only.google.com" to "203.0.113.9"))
    private var choice = DnsChoice.AUTO
    private var clock = 1_000_000L
    private val device = mutableMapOf("known.provider.com" to "198.51.100.1", "blocked.provider.com" to "127.0.0.1", "nas.local" to "192.168.1.5")
    private val system = object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName(device[hostname] ?: throw UnknownHostException(hostname))) }
    private val names by lazy { Names({ choice }, system, linkedMapOf(DnsChoice.CLOUDFLARE to listOf(cloudflare.url), DnsChoice.GOOGLE to listOf(google.url)), { clock }) }

    @After fun stop() { cloudflare.server.shutdown(); google.server.shutdown() }

    private fun Dns.at(host: String) = lookup(host).single().hostAddress
    private fun asked() = cloudflare.server.requestCount + google.server.requestCount

    @Test fun automaticAsksAnotherOnlyForAProvidersServerItCantFind() {
        assertEquals("198.51.100.1", names.provider.at("known.provider.com"))
        assertThrows(UnknownHostException::class.java) { names.app.lookup("tv.provider.com") }
        assertEquals("127.0.0.1", names.app.at("blocked.provider.com"))
        assertEquals("the device is enough", 0, asked())
        assertEquals("203.0.113.5", names.provider.at("tv.provider.com"))
        assertEquals("remembered", 1, asked().also { names.provider.lookup("tv.provider.com") })
        assertEquals("tv.provider.com", names.provider.lookup("tv.provider.com").single().hostName)
        assertEquals("2001:db8:0:0:0:0:0:5", names.provider.at("six.provider.com"))
        assertThrows(UnknownHostException::class.java) { names.provider.lookup("nowhere.provider.com") }
    }

    @Test fun aBlockThatLeadsToTheDeviceItselfIsNotFound() {
        cloudflare.known = mapOf("blocked.provider.com" to "203.0.113.7")
        assertEquals("203.0.113.7", names.provider.at("blocked.provider.com"))
    }

    @Test fun googleWhenCloudflareIsSilentAndThatIsRemembered() {
        cloudflare.known = null
        assertEquals("203.0.113.8", names.provider.at("tv.provider.com"))
        assertEquals("203.0.113.9", names.provider.at("only.google.com"))
        assertEquals(1, cloudflare.server.requestCount)
        clock += 61_000; cloudflare.known = mapOf("late.provider.com" to "203.0.113.6")
        assertEquals("203.0.113.6", names.provider.at("late.provider.com"))
    }

    @Test fun aPickedServiceIsAskedForEverythingButTheHomeNetwork() {
        choice = DnsChoice.GOOGLE; device["tv.provider.com"] = "198.51.100.2"
        assertEquals("203.0.113.8", names.app.at("tv.provider.com"))
        assertEquals("the device's after all", "198.51.100.1", names.app.at("known.provider.com"))
        val before = asked()
        assertEquals("192.168.1.5", names.app.at("nas.local"))
        assertThrows(UnknownHostException::class.java) { names.app.lookup("nas") }
        device["192.168.1.9"] = "192.168.1.9"; assertEquals("192.168.1.9", names.app.at("192.168.1.9"))
        assertEquals(before, asked()); assertEquals(0, cloudflare.server.requestCount)
        choice = DnsChoice.DEVICE; names.forget()
        assertEquals("198.51.100.2", names.provider.at("tv.provider.com"))
    }

    @Test fun libmpvIsOnlyHelpedWhenNeeded() {
        assertFalse(names.differs("known.provider.com")); assertFalse(names.differs("nas.local")); assertFalse(names.differs("nowhere.provider.com"))
        assertTrue(names.differs("tv.provider.com"))
        choice = DnsChoice.DEVICE; assertFalse(names.differs("tv.provider.com"))
        choice = DnsChoice.CLOUDFLARE; assertTrue(names.differs("known.provider.com")); assertFalse(names.differs("10.0.0.2"))
    }
}
