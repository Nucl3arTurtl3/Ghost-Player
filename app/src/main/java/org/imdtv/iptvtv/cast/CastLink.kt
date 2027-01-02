package org.imdtv.iptvtv.cast

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.addJsonObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** What a Chromecast is to play: a link on this device (see [CastServer]). */
class CastLoad(val url: String, val type: String, val live: Boolean, val title: String, val line: String?, val picture: String?, val startMs: Long)

enum class CastPlay { LOADING, PLAYING, PAUSED, ENDED, FAILED }

/**
 * The line to one Chromecast, in its own language (Cast V2): short messages over an encrypted connection. It plays through the player
 * every Chromecast has, so nothing needs registering with Google. [told] is called on this line's own thread.
 */
class CastLink(private val host: String, private val port: Int, private val told: (Event) -> Unit) {
    sealed interface Event {
        /** [length] 0 = live, or not known. */ data class Media(val play: CastPlay, val atMs: Long, val length: Long) : Event
        data class Volume(val level: Float, val muted: Boolean) : Event
        /** The line is gone; [why] null = something else took the Chromecast over, or it was stopped there. */ data class Gone(val why: String?) : Event
    }

    private var socket: SSLSocket? = null
    private var session: String? = null; private var player: String? = null
    private var media: Int? = null
    private var ask = 0
    private var waiting: CastLoad? = null
    /** The request the last LOAD went out with: older news isn't about it. */ private var loaded = -1
    private var playing = false
    @Volatile private var closed = false
    @Volatile private var heard = 0L
    /** Messages go out one at a time and never on the caller's thread, which may be the screen's. */
    private val out = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "cast-out").apply { isDaemon = true } }

    /** Connects and starts the player; throws when it can't be reached. Blocks. */
    fun open() {
        val s = TLS.socketFactory.createSocket() as SSLSocket
        s.connect(InetSocketAddress(host, port), 6_000); s.soTimeout = 10_000; s.startHandshake(); s.soTimeout = 0
        socket = s; heard = System.nanoTime()
        Thread({ listen(s) }, "cast").apply { isDaemon = true }.start()
        connect(HOME)
        say(HOME, RECEIVER) { put("type", "GET_STATUS") }
        say(HOME, RECEIVER) { put("type", "LAUNCH"); put("appId", PLAYER) }
        out.scheduleWithFixedDelay({
            if (System.nanoTime() - heard > 20_000_000_000L) end("It stopped answering") else { write(HOME, BEAT, """{"type":"PING"}"""); player?.takeIf { media != null }?.let { p -> say(p, MEDIA) { put("type", "GET_STATUS") } } }
        }, 4, 4, java.util.concurrent.TimeUnit.SECONDS)
    }

    @Synchronized fun load(l: CastLoad) {
        val p = player; val s = session
        if (p == null || s == null) { waiting = l; return }
        waiting = null; media = null; playing = false
        loaded = say(p, MEDIA) {
            put("type", "LOAD"); put("sessionId", s); put("autoplay", true); put("currentTime", l.startMs / 1000.0)
            putJsonObject("media") {
                put("contentId", l.url); put("contentType", l.type); put("streamType", if (l.live) "LIVE" else "BUFFERED")
                if (l.type == HLS) { put("hlsSegmentFormat", "ts"); put("hlsVideoSegmentFormat", "mpeg2_ts") }
                putJsonObject("metadata") { put("metadataType", 0); put("title", l.title); l.line?.let { put("subtitle", it) }; l.picture?.let { u -> putJsonArray("images") { addJsonObject { put("url", u) } } } }
            }
        }
    }
    fun play() = order("PLAY"); fun pause() = order("PAUSE")
    fun seek(ms: Long) = order("SEEK") { put("currentTime", ms / 1000.0) }
    fun volume(level: Float) { say(HOME, RECEIVER) { put("type", "SET_VOLUME"); putJsonObject("volume") { put("level", level.coerceIn(0f, 1f)) } } }
    /** Ends the player there and the line. */
    fun close() { session?.let { s -> say(HOME, RECEIVER) { put("type", "STOP"); put("sessionId", s) } }; end(null, quiet = true) }

    @Synchronized private fun order(what: String, more: JsonObjectBuilder.() -> Unit = {}) { val p = player ?: return; val m = media ?: return; say(p, MEDIA) { put("type", what); put("mediaSessionId", m); more() } }

    private fun end(why: String?, quiet: Boolean = false) {
        synchronized(this) { if (closed) return; closed = true }
        out.execute { runCatching { socket?.close() } }; out.shutdown()
        if (!quiet) told(Event.Gone(why))
    }

    private fun listen(s: SSLSocket) {
        try {
            val i = DataInputStream(s.inputStream.buffered())
            while (!closed) {
                val n = i.readInt(); if (n !in 0..(1 shl 20)) throw IOException("not a Chromecast")
                val m = Message.read(ByteArray(n).also(i::readFully)); heard = System.nanoTime()
                runCatching { hear(m) }
            }
        } catch (e: IOException) { end(e.message ?: "The line broke") }
    }

    private fun hear(m: Message) {
        val j = Json.parseToJsonElement(m.text).jsonObject
        when (val type = j.text("type")) {
            "PING" -> write(m.from, BEAT, """{"type":"PONG"}""")
            "CLOSE" -> if (m.from == player) end(null)
            "LAUNCH_ERROR" -> end("It didn't start its player")
            "RECEIVER_STATUS" -> receiver(j["status"]!!.jsonObject)
            "MEDIA_STATUS" -> j["status"]?.jsonArray?.lastOrNull()?.jsonObject?.let { status(it, j["requestId"]?.jsonPrimitive?.intOrNull ?: 0) }
            "LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST", "ERROR" -> if (type == "LOAD_FAILED" || type == "ERROR" || j["requestId"]?.jsonPrimitive?.intOrNull == loaded && type != "LOAD_CANCELLED") told(Event.Media(CastPlay.FAILED, 0, 0))
        }
    }
    private fun receiver(s: JsonObject) {
        s["volume"]?.jsonObject?.let { v -> told(Event.Volume(v["level"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: 1f, v["muted"]?.jsonPrimitive?.booleanOrNull ?: false)) }
        val app = s["applications"]?.jsonArray?.map { it.jsonObject }?.find { it.text("appId") == PLAYER }
        if (app == null) { if (session != null) end(null); return }
        val to = app.text("transportId") ?: return
        val next = synchronized(this) { if (player == to) return; player = to; session = app.text("sessionId"); waiting }
        connect(to); next?.let(::load)
    }
    private fun status(s: JsonObject, request: Int) {
        // What played there before this LOAD isn't ours.
        synchronized(this) { val id = s["mediaSessionId"]?.jsonPrimitive?.intOrNull; if (media == null) { if (request != loaded) return; media = id } else if (id != media) return }
        val at = ((s["currentTime"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 1000).toLong()
        val length = s["media"]?.let { it as? JsonObject }?.get("duration")?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0 }?.let { (it * 1000).toLong() } ?: 0
        val play = when (s.text("playerState")) {
            "PLAYING" -> CastPlay.PLAYING.also { playing = true }; "PAUSED" -> CastPlay.PAUSED; "IDLE" -> when (s.text("idleReason")) { "FINISHED" -> CastPlay.ENDED; "ERROR" -> CastPlay.FAILED; "INTERRUPTED" -> return; "CANCELLED" -> return end(null); else -> CastPlay.LOADING }
            else -> CastPlay.LOADING
        }
        told(Event.Media(play, at, length))
    }

    private fun connect(to: String) = write(to, LINE, """{"type":"CONNECT","origin":{}}""")
    private fun say(to: String, about: String, what: JsonObjectBuilder.() -> Unit): Int { val id = synchronized(this) { ++ask }; write(to, about, buildJsonObject { what(); put("requestId", id) }.toString()); return id }
    private fun write(to: String, about: String, text: String) {
        runCatching { out.execute { try { socket?.outputStream?.run { write(Message(ME, to, about, text).bytes()); flush() } } catch (e: IOException) { end(e.message ?: "The line broke") } } } // closed: nothing to say any more
    }

    /** One message, as Google's protobuf has it: a version, from, to, what it is about, and a text. */
    internal class Message(val from: String, val to: String, val about: String, val text: String) {
        fun bytes(): ByteArray {
            val b = ByteArrayOutputStream()
            fun number(n: Int) { var v = n; while (v > 127) { b.write(v and 127 or 128); v = v ushr 7 }; b.write(v) }
            fun string(field: Int, s: String) { val t = s.toByteArray(); b.write(field shl 3 or 2); number(t.size); b.write(t) }
            b.write(byteArrayOf(8, 0)); string(2, from); string(3, to); string(4, about); b.write(byteArrayOf(40, 0)); string(6, text)
            return byteArrayOf((b.size() ushr 24).toByte(), (b.size() ushr 16).toByte(), (b.size() ushr 8).toByte(), b.size().toByte()) + b.toByteArray()
        }
        companion object {
            /** Without the length before it. */
            fun read(b: ByteArray): Message {
                var at = 0; val parts = HashMap<Int, String>()
                fun number(): Int { var v = 0; var by = 0; while (true) { val x = b[at++].toInt(); v = v or (x and 127 shl by); if (x >= 0) return v; by += 7 } }
                while (at < b.size) { val tag = number(); if (tag and 7 == 2) { val n = number(); if (n < 0 || at + n > b.size) throw IOException("cut short"); parts[tag ushr 3] = String(b, at, n); at += n } else if (tag and 7 == 0) number() else throw IOException("not understood") }
                return Message(parts[2].orEmpty(), parts[3].orEmpty(), parts[4].orEmpty(), parts[6] ?: "{}")
            }
        }
    }

    companion object {
        const val HLS = "application/x-mpegurl"
        /** Google's own player, on every Chromecast. */ internal const val PLAYER = "CC1AD845"
        private const val ME = "sender-ghost"; internal const val HOME = "receiver-0"
        private const val LINE = "urn:x-cast:com.google.cast.tp.connection"; private const val BEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        internal const val RECEIVER = "urn:x-cast:com.google.cast.receiver"; internal const val MEDIA = "urn:x-cast:com.google.cast.media"
        private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull
        /** Chromecasts sign for themselves, so there is nobody to check them with. They're only told a link on this device. */
        private val TLS: SSLContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(object : X509TrustManager {
                override fun checkClientTrusted(c: Array<X509Certificate>, t: String) = Unit
                override fun checkServerTrusted(c: Array<X509Certificate>, t: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }), SecureRandom())
        }
    }
}
