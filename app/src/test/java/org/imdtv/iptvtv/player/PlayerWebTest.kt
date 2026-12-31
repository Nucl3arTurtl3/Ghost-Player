package org.imdtv.iptvtv.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerWebTest {
    private val server = MockWebServer()
    private val dns = object : Dns { override fun lookup(hostname: String) = if (hostname == "tv.provider.invalid") listOf(InetAddress.getLoopbackAddress()) else throw UnknownHostException(hostname) }
    @After fun stop() = server.shutdown()

    private fun sources(better: Boolean) = DirectSources(DefaultHttpDataSource.Factory().setUserAgent("usual"),
        TunnelSources(OkHttpClient.Builder().dns(dns).build(), mapOf("User-Agent" to "own", "X-A" to "1"), null)) { better }
    private fun HttpDataSource.all(url: String): String {
        open(DataSpec(Uri.parse(url))); val b = ByteArray(64); val out = StringBuilder()
        while (true) { val n = read(b, 0, b.size); if (n == C.RESULT_END_OF_INPUT) break; out.append(String(b, 0, n)) }
        return out.toString().also { close() }
    }

    @Test fun exoPlayerTakesTheAppsLookupWhenItsOwnFindsNothing() {
        repeat(3) { server.enqueue(MockResponse().setBody("picture")) }
        assertEquals("picture", sources(false).createDataSource().all("http://tv.provider.invalid:${server.port}/1.ts"))
        assertEquals("own", server.takeRequest().getHeader("User-Agent"))
        assertEquals("picture", sources(false).createDataSource().all("http://127.0.0.1:${server.port}/1.ts"))
        assertEquals("usual", server.takeRequest().getHeader("User-Agent"))
        assertEquals("picture", sources(true).createDataSource().all("http://tv.provider.invalid:${server.port}/1.ts"))
        assertEquals("1", server.takeRequest().getHeader("X-A"))
        val e = assertThrows(HttpDataSource.HttpDataSourceException::class.java) { sources(false).createDataSource().all("http://other.invalid/1.ts") }
        assertEquals(UnknownHostException::class.java, e.cause!!.javaClass)
    }

    @Test fun libmpvsProxyFindsServersWithTheAppsLookup() {
        val at = NameProxy(dns).url
        val (user, password) = at.substringAfter("//").substringBefore('@').split(':')
        fun client(secret: String?) = OkHttpClient.Builder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", at.substringAfterLast(':').toInt())))
            .proxyAuthenticator { _, r -> if (secret == null || r.request.header("Proxy-Authorization") != null) null else r.request.newBuilder().header("Proxy-Authorization", Credentials.basic(user, secret)).build() }
        fun OkHttpClient.get(url: String) = newCall(Request.Builder().url(url).header("User-Agent", "me").build()).execute().use { it.code to it.body!!.string() }
        server.enqueue(MockResponse().setBody("one")); server.enqueue(MockResponse().setBody("two"))
        val mine = client(password).build()
        assertEquals(200 to "one", mine.get("http://tv.provider.invalid:${server.port}/a/b.ts?c=d"))
        val r = server.takeRequest()
        assertEquals("GET /a/b.ts?c=d HTTP/1.1", r.requestLine); assertEquals("me", r.getHeader("User-Agent")); assertNull(r.getHeader("Proxy-Authorization"))
        assertEquals("tv.provider.invalid:${server.port}", r.getHeader("Host"))
        assertEquals(200 to "two", mine.get("http://tv.provider.invalid:${server.port}"))
        assertEquals(502, mine.get("http://other.invalid/").first)
        assertEquals("nobody without the password", 407, client(null).build().get("http://tv.provider.invalid:${server.port}/").first)
        assertEquals(407, client("wrong").build().get("http://tv.provider.invalid:${server.port}/").first)
        assertEquals(2, server.requestCount)
    }

    @Test fun libmpvsProxyPassesHttpsThrough() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("tv.provider.invalid").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        server.enqueue(MockResponse().setBody("safe"))
        val at = NameProxy(dns).url; val (user, password) = at.substringAfter("//").substringBefore('@').split(':')
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val http = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", at.substringAfterLast(':').toInt())))
            .proxyAuthenticator { _, r -> r.request.newBuilder().header("Proxy-Authorization", Credentials.basic(user, password)).build() }.build()
        assertEquals("safe", http.newCall(Request.Builder().url("https://tv.provider.invalid:${server.port}/").build()).execute().use { it.body!!.string() })
    }
}
