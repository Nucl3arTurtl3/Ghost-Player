package org.imdtv.iptvtv.data.net

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.imdtv.iptvtv.data.model.StreamFormat
import org.imdtv.iptvtv.data.net.Backups.Companion.backupAddress
import org.imdtv.iptvtv.data.source.XtreamSource
import org.imdtv.iptvtv.data.source.xtreamJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupsTest {
    private companion object { val refused: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet() }
    /** As the phone or TV says it of a server that is gone. */
    private object Sockets : javax.net.SocketFactory() {
        override fun createSocket() = object : Socket() {
            override fun connect(to: java.net.SocketAddress, timeout: Int) { if ((to as InetSocketAddress).port in refused) throw java.net.ConnectException("Connection refused"); super.connect(to, timeout) }
        }
        override fun createSocket(host: String, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: String, port: Int, from: java.net.InetAddress, fromPort: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: java.net.InetAddress, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: java.net.InetAddress, port: Int, from: java.net.InetAddress, fromPort: Int) = throw UnsupportedOperationException()
    }
    private class Panel(val name: String) {
        var code = 200
        val server = MockWebServer().apply { dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(code).setBody(when (request.requestUrl!!.queryParameter("action")) {
                "get_live_categories" -> """[{"category_id":"1","category_name":"$name"}]"""
                else -> if ("player_api" in request.path!!) """{"user_info":{"auth":1}}""" else name })
        } }
        val url = server.url("/").toString().trimEnd('/')
        /** Nothing answers here any more. Another test running now could be given the port and answer, so the client is refused before it gets there. */
        fun gone() { refused += server.port; server.shutdown() }
        fun close() { runCatching { server.shutdown() } }
    }
    private val main = Panel("main"); private val spare = Panel("spare")
    private var clock = 1_000_000L
    private val backups = Backups { clock }
    private val http = OkHttpClient.Builder().socketFactory(Sockets).connectTimeout(15, TimeUnit.SECONDS).retryOnConnectionFailure(false).addInterceptor(backups).build()
    private fun playlist(url: String = main.url, backup: String = spare.url, id: Long = 1, type: ProviderType = ProviderType.XTREAM) =
        ProviderEntity(id, "p", type, url, "u", "p", null, StreamFormat.TS, emptyList(), null, backupUrl = backup)
    private fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { "${it.code} ${it.body!!.string()}" }

    @After fun stop() { main.close(); spare.close(); refused.clear() }

    @Test fun theBackupIsAskedWhenTheMainAddressIsGoneAndFirstForAWhile() {
        backups.set(listOf(playlist()))
        assertEquals("200 main", get("${main.url}/live/u/p/1.ts")); assertEquals(0, spare.server.requestCount)
        assertEquals("${main.url}/a", backups.now("${main.url}/a"))
        val mainUrl = main.url; main.gone()
        assertEquals("200 spare", get("$mainUrl/live/u/p/1.ts"))
        assertEquals("/live/u/p/1.ts", spare.server.takeRequest().path)
        assertEquals("${spare.url}/a?b=c", backups.now("$mainUrl/a?b=c"))
        backups.set(listOf(playlist(mainUrl))) // another change to the playlists: still known
        assertEquals("${spare.url}/a", backups.now("$mainUrl/a"))
        clock += Backups.DOWN_MS + 1
        assertEquals("$mainUrl/a", backups.now("$mainUrl/a"))
    }

    @Test fun aServerThatAnswersIsLeftInCharge() {
        backups.set(listOf(playlist())); main.code = 403
        assertEquals("403 main", get("${main.url}/x")); assertEquals(0, spare.server.requestCount)
        main.code = 522 // the guard in front of it says it's gone
        assertEquals("200 spare", get("${main.url}/x"))
        clock += Backups.DOWN_MS + 1; spare.code = 401
        assertEquals("a backup that refuses doesn't count", "522 main", get("${main.url}/x"))
        assertEquals("${main.url}/a", backups.now("${main.url}/a"))
        backups.note(playlist(backup = "")); assertTrue("an older copy of it changes nothing", backups.has(main.url))
        backups.set(listOf(playlist(backup = ""))); backups.note(playlist()); assertFalse(backups.has(main.url))
        spare.code = 200; assertEquals("522 main", get("${main.url}/x"))
    }

    @Test fun bothGoneIsTheMainAddressesError() {
        backups.set(listOf(playlist("http://main.test", "http://spare.test")))
        val asked = mutableListOf<String>()
        val lost = http.newBuilder().dns(object : okhttp3.Dns { override fun lookup(hostname: String): List<java.net.InetAddress> { asked += hostname; throw java.net.UnknownHostException(hostname) } }).build()
        val e = assertThrows(IOException::class.java) { lost.newCall(Request.Builder().url("http://main.test/x").build()).execute() }
        assertEquals("main.test", e.message); assertEquals(listOf("main.test", "spare.test"), asked)
        assertEquals("http://main.test/a", backups.now("http://main.test/a"))
    }

    @Test fun mainAgainWhenTheBackupGoesToo() {
        backups.set(listOf(playlist())); main.code = 521
        assertEquals("200 spare", get("${main.url}/x"))
        main.code = 200; spare.gone()
        assertEquals("200 main", get("${main.url}/x"))
        assertEquals("${main.url}/a", backups.now("${main.url}/a"))
        assertEquals("a link that names the backup", "200 main", get("${spare.url}/x"))
    }

    @Test fun whatWasSentIsOnlySentAgainWhenItNeverArrived() {
        backups.set(listOf(playlist())); main.gone()
        val post = Request.Builder().url("${main.url}/x").post("hello".toRequestBody()).build()
        assertEquals("spare", http.newCall(post).execute().use { it.body!!.string() })
        assertEquals("hello", spare.server.takeRequest().body.readUtf8())
    }

    @Test fun aLoginLoadsFromItsBackup() = runBlocking {
        backups.note(playlist()); main.gone()
        assertEquals("spare", XtreamSource(main.url, "u", "p", StreamFormat.TS, http, xtreamJson(), null).liveCategories().single().name)
    }

    @Test fun knockingFindsTheOneThatAnswers() {
        backups.set(listOf(playlist()))
        assertEquals("${main.url}/a", backups.knock("${main.url}/a", http))
        assertEquals("http://elsewhere.test/a", backups.knock("http://elsewhere.test/a", http))
        main.gone()
        assertEquals("${spare.url}/a", backups.knock("${main.url}/a", http))
        assertEquals("${spare.url}/a", backups.now("${main.url}/a"))
    }

    @Test fun addresses() {
        fun swap(url: String, from: String, to: String, exact: Boolean = true) = Backups.swap(url.toHttpUrl(), from.toHttpUrl(), to.toHttpUrl(), exact)?.toString()
        assertEquals("https://b.com/live/%7Bu%7D/1.ts?x=1", swap("http://a.com:8080/live/%7Bu%7D/1.ts?x=1", "http://a.com:8080", "https://b.com"))
        assertEquals("http://b.com/tv/player_api.php", swap("http://a.com/c/player_api.php", "http://a.com/c", "http://b.com/tv"))
        assertNull(swap("http://a.com/cat", "http://a.com/c", "http://b.com")); assertNull(swap("http://a.com:81/x", "http://a.com", "http://b.com"))
        assertEquals("http://b.com:81/x", swap("http://a.com:81/x", "http://a.com", "http://b.com:8080", exact = false))
        assertNull(swap("http://a.com:81/x", "http://a.com", "http://a.com:8080", exact = false))
        val x = ProviderType.XTREAM; val m = ProviderType.M3U
        assertEquals("http://b.com:8080", backupAddress(x, " b.com:8080/ ")); assertEquals("https://b.com/tv", backupAddress(x, "https://b.com/tv/player_api.php?username=u&password=p"))
        assertEquals("no login is kept", "http://b.com", backupAddress(m, "http://b.com/get.php?username=u&password=p"))
        assertNull(backupAddress(x, "")); assertNull(backupAddress(x, "not an address")); assertNull(backupAddress(m, "content://list"))
    }
}
