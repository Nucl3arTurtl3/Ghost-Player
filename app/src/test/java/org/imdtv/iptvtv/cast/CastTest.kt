package org.imdtv.iptvtv.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.imdtv.iptvtv.data.source.StreamRequest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** A Chromecast as far as its language goes: plays what it is told by fetching it, and says how it gets on. */
internal class PretendChromecast : AutoCloseable {
    private val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val server = HandshakeCertificates.Builder().heldCertificate(cert).build().sslContext().serverSocketFactory.createServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val port get() = server.localPort
    val orders = LinkedBlockingQueue<String>(); val loads = LinkedBlockingQueue<Map<String, String?>>()
    @Volatile private var line: java.net.Socket? = null
    @Volatile var ask = 0; @Volatile var refuses = false
    init { Thread { while (!server.isClosed) { val c = runCatching { server.accept() }.getOrNull() ?: break; line = c; Thread { runCatching { talk(c) } }.start() } }.start() }

    @Synchronized private fun say(about: String, from: String, text: String) { line!!.getOutputStream().run { write(CastLink.Message(from, "sender-ghost", about, text).bytes()); flush() } }
    private fun home(request: Int, app: Boolean) = say(CastLink.RECEIVER, CastLink.HOME, """{"type":"RECEIVER_STATUS","requestId":$request,"status":{"volume":{"level":0.4,"muted":false},"applications":[${if (app) """{"appId":"CC1AD845","sessionId":"s1","transportId":"web-1"}""" else ""}]}}""")
    fun media(state: String, at: Double, request: Int = 0, more: String = "", length: String = "") = say(CastLink.MEDIA, "web-1", """{"type":"MEDIA_STATUS","requestId":$request,"status":[{"mediaSessionId":7,"playerState":"$state","currentTime":$at$more${if (length.isEmpty()) "" else ""","media":{"duration":$length}"""}}]}""")
    fun takeOver() = home(0, false)
    private fun talk(c: java.net.Socket) {
        val i = DataInputStream(c.getInputStream())
        while (true) {
            val m = CastLink.Message.read(ByteArray(i.readInt()).also(i::readFully)); val j = Json.parseToJsonElement(m.text).jsonObject; val type = j["type"]!!.jsonPrimitive.content; val id = j["requestId"]?.jsonPrimitive?.int ?: 0
            when (type) {
                "CONNECT" -> Unit; "PING" -> say("urn:x-cast:com.google.cast.tp.heartbeat", m.to, """{"type":"PONG"}""")
                "GET_STATUS" -> if (m.to == CastLink.HOME) home(id, false)
                "LAUNCH" -> home(id, true)
                "LOAD" -> { ask = id; val x = j["media"]!!.jsonObject; fun t(k: String) = x[k]?.jsonPrimitive?.contentOrNull
                    loads += mapOf("url" to t("contentId"), "type" to t("contentType"), "kind" to t("streamType"), "at" to j["currentTime"]!!.jsonPrimitive.content, "title" to x["metadata"]!!.jsonObject["title"]!!.jsonPrimitive.content)
                    if (refuses) say(CastLink.MEDIA, "web-1", """{"type":"LOAD_FAILED","requestId":$id}""") else media("BUFFERING", 0.0, id) }
                else -> orders += type + (j["currentTime"]?.jsonPrimitive?.content?.let { " $it" } ?: "") + (j["volume"]?.jsonObject?.get("level")?.jsonPrimitive?.content?.let { " $it" } ?: "")
            }
        }
    }
    override fun close() { runCatching { server.close() }; runCatching { line?.close() } }
}

class CastTest {
    /** What Android's test library leaves behind for the next tests can't greet anyone on a computer's Java. */
    private val aside = java.security.Security.getProviders().withIndex().filter { it.value.javaClass.name.startsWith("org.conscrypt") }.onEach { java.security.Security.removeProvider(it.value.name) }
    private val web = MockWebServer(); private val http = OkHttpClient(); private val dir = Files.createTempDirectory("cast").toFile()
    private val screen = Executors.newSingleThreadExecutor().asCoroutineDispatcher(); private val scope = CoroutineScope(SupervisorJob() + screen)
    private val tv = PretendChromecast(); private val device = CastDevice("1", "Living Room", "Chromecast", "127.0.0.1", tv.port)
    private val caster = Caster(scope, { http }, { InetAddress.getLoopbackAddress() }, dir)
    private fun on(f: () -> Unit) = runBlocking { withContext(screen) { f() } }
    private fun until(what: String, f: () -> Boolean) { val end = System.nanoTime() + 15_000_000_000L; while (!f()) { if (System.nanoTime() > end) throw AssertionError("not $what: ${caster.now.value}"); Thread.sleep(20) } }
    private fun get(url: String, range: String? = null) = http.newCall(Request.Builder().url(url).apply { range?.let { header("Range", it) } }.build()).execute()
    @After fun close() { aside.forEach { java.security.Security.insertProviderAt(it.value, it.index + 1) }; on { caster.stop() }; scope.cancel(); tv.close(); web.close(); dir.deleteRecursively() }

    /** [seconds] of a channel: tables, a key picture each [every] seconds and 40 packets a second. */
    private fun ts(seconds: Int, every: Int = 2, from: Int = 0, kind: Int = 0x1B): ByteArray {
        val b = Buffer()
        fun packet(pid: Int, body: ByteArray, start: Boolean = true, key: Boolean = false) { val p = ByteArray(188) { -1 }; p[0] = 0x47; p[1] = ((if (start) 0x40 else 0) or (pid shr 8)).toByte(); p[2] = pid.toByte()
            if (key) { p[3] = 0x30; p[4] = 1; p[5] = 0x40; body.copyInto(p, 6) } else { p[3] = 0x10; body.copyInto(p, 4) }; b.write(p) }
        fun tables() { packet(0, byteArrayOf(0, 0, 0xB0.toByte(), 13, 0, 1, 0xC1.toByte(), 0, 0, 0, 1, 0xE1.toByte(), 0, 0, 0, 0, 0)); packet(0x100, byteArrayOf(0, 2, 0xB0.toByte(), 18, 0, 1, 0xC1.toByte(), 0, 0, 0xE1.toByte(), 1, 0xF0.toByte(), 0, kind.toByte(), 0xE1.toByte(), 1, 0xF0.toByte(), 0, 0, 0, 0, 0)) }
        for (s in from until from + seconds) { tables(); for (f in 0 until 40) { val t = s * 90_000L + f * 2_250 + 90_000
            packet(0x101, byteArrayOf(0, 0, 1, 0xE0.toByte(), 0, 0, 0x80.toByte(), 0x80.toByte(), 5, (0x21 or (t shr 29).toInt().and(14)).toByte(), (t shr 22).toByte(), (t shr 14).toInt().or(1).toByte(), (t shr 7).toByte(), (t shl 1).toInt().or(1).toByte()), key = f == 0 && s % every == 0) } }
        return b.readByteArray()
    }

    @Test fun aStreamIsCutAtItsKeyPictures() {
        val all = ts(20); val pieces = ArrayList<TsCutter.Piece>(); val got = Buffer()
        val c = TsCutter(bytes = { b, i, n -> got.write(b, i, n) }) { pieces += it }
        var i = 0; val r = java.util.Random(1); while (i < all.size) { val n = minOf(1 + r.nextInt(700), all.size - i); c.add(all, i, n); i += n }; c.finish()
        assertEquals(listOf(4_000L, 4_000, 4_000, 4_000), pieces.take(4).map { it.ms }); assertEquals(5, pieces.size); assertTrue(pieces.last().ms in 3_900..4_000)
        for ((a, b) in pieces.zipWithNext()) assertEquals(a.to, b.from)
        for (p in pieces) { assertEquals(0x47, all[p.from.toInt()].toInt()); assertEquals(0x40, all[p.from.toInt() + 5].toInt()); assertEquals(2 * 188, p.tables.size) }
        assertArrayEquals(all.copyOfRange(pieces[0].from.toInt(), all.size), got.readByteArray())
    }

    @Test fun aFilmPlaysSeeksAndKeepsItsPlace() {
        val film = ByteArray(300_000) { (it % 251).toByte() }
        web.dispatcher = object : Dispatcher() { override fun dispatch(r: RecordedRequest): MockResponse { val from = r.getHeader("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toInt()
            return MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(film, from ?: 0, film.size - (from ?: 0))).apply { if (from != null) { setResponseCode(206); setHeader("Content-Range", "bytes $from-${film.size - 1}/${film.size}") } } } }
        val places = java.util.Collections.synchronizedList(ArrayList<Pair<Long, Long>>()); var over = false
        on { caster.cast(device, CastItem("A Film", "2024", null, CastSource.Web(StreamRequest(web.url("/movie/user/secret/5.mp4").toString(), mapOf("User-Agent" to "Ghost")), false), 60_000, moved = { a, b -> places += a to b }, ended = { over = true })) }
        val l = tv.loads.poll(10, TimeUnit.SECONDS)!!
        assertEquals("video/mp4", l["type"]); assertEquals("60.0", l["at"]); assertEquals("A Film", l["title"]); assertTrue("secret" !in l["url"]!! && ":${web.port}" !in l["url"]!!)
        get(l["url"]!!, "bytes=1000-").use { assertEquals(206, it.code); assertEquals("*", it.header("Access-Control-Allow-Origin")); assertArrayEquals(film.copyOfRange(1000, film.size), it.body!!.bytes()) }
        assertEquals("Ghost", web.takeRequest().getHeader("User-Agent"))
        assertEquals(403, get(l["url"]!!.replaceAfterLast(":${l["url"]!!.substringAfterLast(':').substringBefore('/')}/", "wrong/film/1")).use { it.code })
        tv.media("PLAYING", 61.0, tv.ask, length = "7200.0"); until("playing") { caster.now.value?.play == CastPlay.PLAYING }
        caster.now.value!!.let { assertTrue(it.position in 61_000..65_000); assertEquals(7_200_000, it.length); assertEquals(.4f, it.volume) }
        on { caster.toggle() }; assertEquals("PAUSE", order()); tv.media("PAUSED", 70.0); until("paused") { caster.now.value?.play == CastPlay.PAUSED }; until("told") { 70_000L to 7_200_000L in places }
        on { caster.seek(600_000) }; assertEquals("SEEK 600.0", order()); on { caster.volume(.5f) }; assertEquals("SET_VOLUME 0.5", order())
        tv.media("IDLE", 0.0, more = ""","idleReason":"FINISHED""""); until("over") { over }; assertEquals(7_200_000L to 7_200_000L, places.last())
    }
    private fun order(): String { while (true) { val o = tv.orders.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("no order"); if (o != "GET_STATUS") return o } }

    @Test fun aChannelComesInPiecesAndGoesOnAfterADrop() {
        web.enqueue(MockResponse().setBody(Buffer().write(ts(13)))); web.enqueue(MockResponse().setBody(Buffer().write(ts(200, from = 500))).throttleBody(200_000, 100, TimeUnit.MILLISECONDS))
        on { caster.cast(device, CastItem("News", null, null, CastSource.Web(StreamRequest(web.url("/live/1.ts").toString(), emptyMap()), true))) }
        val l = tv.loads.poll(20, TimeUnit.SECONDS)!!; assertEquals(CastLink.HLS to "LIVE", l["type"] to l["kind"])
        fun list() = get(l["url"]!!).use { it.body!!.string() }
        val first = list(); assertTrue(first, "#EXTINF:4.000," in first && "ENDLIST" !in first)
        val piece = get(l["url"]!!.replace("list.m3u8", first.lines().first { it.endsWith(".ts") })).use { assertEquals("video/mp2t", it.header("Content-Type")); it.body!!.bytes() }
        assertEquals(0, piece.size % 188); assertEquals(0, piece[1].toInt() and 0x1F or piece[2].toInt())
        val seen = StringBuilder(first); until("on after the drop") { list().also { seen.append(it) }; "DISCONTINUITY" in seen }
        on { caster.stop() }; assertNull(caster.now.value); until("gone") { runCatching { get(l["url"]!!).close() }.isFailure }
    }

    @Test fun anHlsListLeadsHereAndNowhereElse() {
        web.dispatcher = object : Dispatcher() { override fun dispatch(r: RecordedRequest) = if (r.path!!.startsWith("/a/list")) MockResponse().setBody("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n#EXTINF:4,\nseg/1.ts?t=9\n") else MockResponse().setBody(r.path!!) }
        on { caster.cast(device, CastItem("News", null, null, CastSource.Web(StreamRequest(web.url("/a/list.m3u8?u=me").toString(), emptyMap()), true))) }
        val t = get(tv.loads.poll(10, TimeUnit.SECONDS)!!["url"]!!).use { it.body!!.string() }; assertTrue(t, ":${web.port}" !in t)
        assertEquals("/a/seg/1.ts?t=9", get(t.lines().first { it.startsWith("http") }).use { it.body!!.string() }); assertEquals("/a/k.key", get(Regex("URI=\"(.*?)\"").find(t)!!.groupValues[1]).use { it.body!!.string() })
    }

    @Test fun aRecordingIsLookedThroughAndCanBeSought() {
        val f = java.io.File(dir, "rec.ts").apply { writeBytes(ts(60)) }
        on { caster.cast(device, CastItem("Rec", null, null, CastSource.Saved(castFile(f)), 20_000)) }
        val l = tv.loads.poll(10, TimeUnit.SECONDS)!!; assertEquals("20.0", l["at"]); val t = get(l["url"]!!).use { it.body!!.string() }
        assertTrue(t, "ENDLIST" in t && "VOD" in t); assertEquals(15, t.lines().count { it.endsWith(".ts") }); assertEquals(60.0, Regex("EXTINF:([\\d.]+)").findAll(t).sumOf { it.groupValues[1].toDouble() }, .1)
    }

    @Test fun saysWhatIsWrong() {
        web.enqueue(MockResponse().setBody(Buffer().write(ts(60, kind = 2)))); on { caster.cast(device, CastItem("Old", null, null, CastSource.Web(StreamRequest(web.url("/1.ts").toString(), emptyMap()), true))) }
        until("too old") { caster.now.value?.trouble == CastTrouble.KIND }
        web.enqueue(MockResponse().setResponseCode(403)); on { caster.cast(device, CastItem("No", null, null, CastSource.Web(StreamRequest(web.url("/2.ts").toString(), emptyMap()), true))) }
        until("nothing") { caster.now.value?.trouble == CastTrouble.NOTHING }
        tv.refuses = true; web.enqueue(MockResponse().setHeader("Content-Type", "video/mp4").setBody("x".repeat(2000))); on { caster.cast(device, CastItem("F", null, null, CastSource.Web(StreamRequest(web.url("/3.mp4").toString(), emptyMap()), false))) }
        until("refused") { caster.now.value?.trouble == CastTrouble.KIND && caster.now.value?.item?.title == "F" }
        on { caster.cast(device.copy(host = "127.0.0.1", port = 1, id = "2", name = "Gone").let { it.copy(host = "localhost") }, CastItem("X", null, null, CastSource.Web(StreamRequest(web.url("/4.mp4").toString(), emptyMap()), false))) }
        until("away") { caster.now.value?.trouble == CastTrouble.AWAY }
    }
    @Test fun someoneElseTakesItOver() {
        web.enqueue(MockResponse().setBody("x".repeat(2000))); on { caster.cast(device, CastItem("F", null, null, CastSource.Web(StreamRequest(web.url("/3.mp4").toString(), emptyMap()), false))) }
        tv.loads.poll(10, TimeUnit.SECONDS)!!; tv.takeOver(); until("let go") { caster.now.value == null }
    }
}

class MdnsTest {
    private fun name(s: List<String>) = s.fold(ByteArray(0)) { a, l -> a + l.length.toByte() + l.toByteArray() } + 0
    private fun row(of: ByteArray, kind: Int, body: ByteArray) = of + byteArrayOf(0, kind.toByte(), 0x80.toByte(), 1, 0, 0, 0, 120, (body.size shr 8).toByte(), body.size.toByte()) + body
    @Test fun findsAChromecast() {
        val type = listOf("_googlecast", "_tcp", "local"); val one = listOf("Chromecast-abc") + type; val host = listOf("abc", "local")
        val txt = listOf("id=abc", "fn=Living Room", "md=Chromecast", "ca=4101").fold(ByteArray(0)) { a, l -> a + l.length.toByte() + l.toByteArray() }
        val answer = byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 3) + row(name(type), 12, byteArrayOf(14) + "Chromecast-abc".toByteArray() + byteArrayOf(0xC0.toByte(), 12)) +
            row(name(one), 16, txt) + row(name(one), 33, byteArrayOf(0, 0, 0, 0, 0x1F, 0x49) + name(host)) + row(name(host), 1, byteArrayOf(192.toByte(), 168.toByte(), 1, 9))
        java.net.DatagramSocket(0, InetAddress.getLoopbackAddress()).use { s ->
            Thread { runCatching { val p = java.net.DatagramPacket(ByteArray(500), 500); s.receive(p); s.send(java.net.DatagramPacket(ByteArray(3), 3, p.socketAddress)); s.send(java.net.DatagramPacket(answer, answer.size, p.socketAddress)) } }.start()
            val l = Caster.shown(Mdns.find("_googlecast._tcp", InetAddress.getLoopbackAddress(), 1_500, java.net.InetSocketAddress(s.localAddress, s.localPort)))
            assertEquals(listOf(CastDevice("abc", "Living Room", "Chromecast", "192.168.1.9", 8009)), l)
        }
    }
    @Test fun speakersAndNonsenseAreLeftOut() {
        assertEquals(emptyList<CastDevice>(), Caster.shown(listOf(AtHome("x", "1.2.3.4", 8009, mapOf("ca" to "4100")))))
        val r = java.util.Random(3); repeat(3_000) { val b = ByteArray(r.nextInt(200)).also(r::nextBytes); runCatching { Mdns.read(b, b.size, "_x._tcp.local", Mdns.Found()) }.exceptionOrNull()?.let { assertTrue("$it", it is java.io.IOException || it is IndexOutOfBoundsException) } }
    }
}
