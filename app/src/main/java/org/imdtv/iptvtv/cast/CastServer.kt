package org.imdtv.iptvtv.cast

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.imdtv.iptvtv.data.source.StreamRequest
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64

/** A file of the app's own: a recording or download, wherever it is kept. */
interface CastFile { val name: String; val size: Long; fun open(from: Long): InputStream }
fun castFile(f: File) = object : CastFile {
    override val name get() = f.name; override val size get() = f.length()
    override fun open(from: Long) = f.inputStream().also { i -> var n = from; while (n > 0) { val s = i.skip(n); if (s <= 0) break; n -= s } }.buffered(1 shl 16)
}

/** What to cast. */
sealed interface CastSource { class Web(val request: StreamRequest, val live: Boolean) : CastSource; class Saved(val file: CastFile) : CastSource }

/** This can't be shown on a Chromecast, whatever is tried. */
class CantCast(val old: Boolean) : IOException(if (old) "an older kind of picture" else "nothing to play")

/**
 * What a Chromecast gets its film or channel from: this device, on the home network. So the provider's address and login never leave it, a
 * VPN goes on working, and a channel's endless stream arrives in the pieces a Chromecast wants. One thing at a time; only links with
 * the secret word in them are answered.
 */
internal class CastServer(private val client: (String) -> OkHttpClient, private val lan: InetAddress, private val cache: File, private val log: (String) -> Unit = {}) {
    /** [hls]: in pieces. */ class Ready(val url: String, val type: String, val hls: Boolean)

    private val socket = ServerSocket(0, 50, lan)
    private val word = ByteArray(16).also(java.security.SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val home = "http://${lan.hostAddress}:${socket.localPort}/$word"
    @Volatile private var source: CastSource? = null
    @Volatile private var pieces: Pieces? = null
    @Volatile private var turn = 0
    /** The Chromecast (or anyone with the word) asked for something at this time. */ @Volatile var asked = 0L; private set

    init { daemon("cast-server") { while (!socket.isClosed) { val c = try { socket.accept() } catch (e: IOException) { break }; daemon("cast-request") { c.use { runCatching { serve(it) } } } } } }
    private fun daemon(name: String, f: () -> Unit) = Thread(f, name).apply { isDaemon = true; start() }

    /** Lets go of the last thing and gets [s] ready. Blocks: a channel needs its first pieces. */
    fun ready(s: CastSource): Ready {
        stop(); source = s; val t = ++turn
        return when (s) {
            is CastSource.Web -> {
                val a = ask(s.request, null, null); var mine = true
                try {
                    if (!a.isSuccessful) throw IOException("The provider answered ${a.code}")
                    val body = a.body!!.source(); body.request(3 * TsCutter.TS + 1L)
                    val start = body.buffer.snapshot(minOf(body.buffer.size, 3 * TsCutter.TS + 1L).toInt())
                    when {
                        start.utf8().trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U") -> Ready(link(s.request.url, "list.m3u8"), CastLink.HLS, true)
                        start.size > TsCutter.TS && start[0] == SYNC && start[TsCutter.TS] == SYNC -> { mine = false
                            hls(Pieces(cache, log, s.live) { first -> if (first) a else ask(s.request, null, null).also { if (!it.isSuccessful) { it.close(); throw IOException("${it.code}") } } }, t) }
                        else -> Ready("$home/film/$t", typeOf(s.request.url.substringBefore('?'), a.header("Content-Type")), false)
                    }
                } finally { if (mine) a.close() }
            }
            is CastSource.Saved -> {
                val b = ByteArray(TsCutter.TS + 1); val n = s.file.open(0).use { i -> var n = 0; while (n < b.size) { val x = i.read(b, n, b.size - n); if (x < 0) break; n += x }; n }
                if (n == b.size && b[0] == SYNC && b[TsCutter.TS] == SYNC) hls(Pieces(s.file, log), t) else Ready("$home/film/$t", typeOf(s.file.name, null), false)
            }
        }
    }
    private fun hls(p: Pieces, t: Int): Ready { pieces = p; p.settle(); return Ready("$home/live/$t/list.m3u8", CastLink.HLS, true) }

    fun stop() { source = null; pieces?.close(); pieces = null }
    fun close() { stop(); runCatching { socket.close() } }
    /** Still right: this device has the same address. */ fun on(a: InetAddress) = a == lan && !socket.isClosed

    private var art: Pair<String, String>? = null
    fun picture(url: String, vpn: String): String? = url.takeIf { it.startsWith("http") }?.let { art = it to vpn; "$home/art/${Integer.toHexString(it.hashCode())}" }

    private fun ask(r: StreamRequest, range: String?, url: String?): Response {
        val q = Request.Builder().url(url ?: r.url).header("Accept-Encoding", "identity"); r.headers.forEach { (k, v) -> q.header(k, v) }; range?.let { q.header("Range", it) }
        return client(r.vpnId).newCall(q.build()).execute()
    }
    private fun link(url: String, name: String) = "$home/link/${Base64.getUrlEncoder().withoutPadding().encodeToString(url.toByteArray())}/$name"

    private fun serve(c: Socket) {
        c.soTimeout = 15_000
        val lines = generateSequence { line(c) }.takeWhile { it.isNotEmpty() }.take(100).toList()
        val (method, path) = lines.firstOrNull()?.split(' ')?.takeIf { it.size == 3 } ?: return
        val parts = path.substringBefore('?').split('/'); val out = c.getOutputStream().buffered(1 shl 16); val s = source
        if (parts.getOrNull(1) != word) return say(out, "403 Forbidden")
        if (method == "OPTIONS") return say(out, "204 No Content")
        if (s == null || method != "GET" && method != "HEAD") return say(out, "404 Not Found")
        asked = System.currentTimeMillis()
        val range = lines.firstOrNull { it.startsWith("range:", true) }?.substringAfter(':')?.trim(); val head = method == "HEAD"
        when (parts.getOrNull(2)) {
            "film" -> if (parts.getOrNull(3) != "$turn") say(out, "404 Not Found") else if (s is CastSource.Saved) file(s.file, range, out, head) else web(s as CastSource.Web, null, range, out, head)
            "link" -> if (s is CastSource.Web) web(s, String(Base64.getUrlDecoder().decode(parts[3])), range, out, head) else say(out, "404 Not Found")
            "art" -> { val (u, vpn) = art ?: return say(out, "404 Not Found")
                val b = runCatching { client(vpn).newCall(Request.Builder().url(u).build()).execute().use { a -> if (a.isSuccessful) (a.header("Content-Type") ?: "image/jpeg") to a.body!!.bytes() else null } }.getOrNull() ?: return say(out, "404 Not Found")
                head(out, "200 OK", b.first, b.second.size.toLong()); if (!head) out.write(b.second); out.flush() }
            "live" -> { val p = pieces?.takeIf { parts.getOrNull(3) == "$turn" } ?: return say(out, "404 Not Found"); val what = parts.getOrNull(4).orEmpty()
                if (what == "list.m3u8") text(out, p.list(), head) else what.removeSuffix(".ts").toIntOrNull()?.let { n -> p.piece(n) { size, write -> head(out, "200 OK", "video/mp2t", size); if (!head) write(out); out.flush() } } ?: say(out, "404 Not Found") }
            else -> say(out, "404 Not Found")
        }
    }

    private fun web(s: CastSource.Web, url: String?, range: String?, out: OutputStream, headOnly: Boolean) {
        val a = try { ask(s.request, range, url) } catch (e: IOException) { log("cast: ${e.javaClass.simpleName}"); return say(out, "502 Bad Gateway") }
        a.use {
            val body = a.body!!.source(); body.request(1024)
            if (a.isSuccessful && body.buffer.snapshot(minOf(body.buffer.size, 1024).toInt()).utf8().trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) return text(out, turned(a.body!!.string(), a.request.url), headOnly)
            val b = StringBuilder("HTTP/1.1 ${a.code} ${a.message.ifEmpty { "OK" }}\r\n$OPEN")
            val name = a.request.url.encodedPath; val said = a.header("Content-Type")
            b.append("Content-Type: ${if (url != null) pieceType(name, said) else typeOf(name, said)}\r\n")
            for (k in listOf("Content-Length", "Content-Range", "Accept-Ranges")) a.header(k)?.let { b.append("$k: $it\r\n") }
            out.write(b.append("Connection: close\r\n\r\n").toString().toByteArray()); out.flush(); if (headOnly) return
            copy(body.inputStream(), out, Long.MAX_VALUE)
        }
    }

    private fun file(f: CastFile, range: String?, out: OutputStream, headOnly: Boolean) {
        val size = f.size; val m = range?.let { Regex("bytes=(\\d*)-(\\d*)").find(it)?.groupValues }
        val from = m?.let { it[1].toLongOrNull() ?: (size - (it[2].toLongOrNull() ?: 0)).coerceAtLeast(0) } ?: 0
        val to = m?.takeIf { it[1].isNotEmpty() }?.get(2)?.toLongOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
        if (from > to) return say(out, "416 Range Not Satisfiable")
        out.write(("HTTP/1.1 ${if (m == null) "200 OK" else "206 Partial Content"}\r\n${OPEN}Content-Type: ${typeOf(f.name, null)}\r\nContent-Length: ${to - from + 1}\r\nAccept-Ranges: bytes\r\n" + (if (m == null) "" else "Content-Range: bytes $from-$to/$size\r\n") + "Connection: close\r\n\r\n").toByteArray())
        if (!headOnly) f.open(from).use { copy(it, out, to - from + 1) }; out.flush()
    }

    private fun text(out: OutputStream, t: String, headOnly: Boolean) { val b = t.toByteArray(); head(out, "200 OK", CastLink.HLS, b.size.toLong()); if (!headOnly) out.write(b); out.flush() }
    private fun head(out: OutputStream, what: String, type: String, size: Long) = out.write("HTTP/1.1 $what\r\n${OPEN}Content-Type: $type\r\nContent-Length: $size\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
    private fun say(out: OutputStream, what: String) { out.write("HTTP/1.1 $what\r\n${OPEN}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush() }
    private fun line(c: Socket): String? { val s = StringBuilder(); val i = c.getInputStream(); while (s.length < 16_384) { val b = i.read(); if (b < 0) return null; if (b == '\n'.code) break; if (b != '\r'.code) s.append(b.toChar()) }; return s.toString() }

    /** An HLS list with its every link leading here. */
    private fun turned(text: String, at: HttpUrl): String {
        fun to(l: String, name: String) = if (l.startsWith("data:")) l else at.resolve(l)?.let { link(it.toString(), name + "." + it.encodedPath.substringAfterLast('.', "ts").filter(Char::isLetterOrDigit).take(5)) } ?: "about:blank"
        return text.lines().joinToString("\n") { l -> val s = l.trim(); if (s.isEmpty()) "" else if (s.startsWith("#")) LINK.replace(s) { "URI=\"${to(it.groupValues[1], "part")}\"" } else to(s, "part") }
    }

    companion object {
        private const val SYNC = 0x47.toByte()
        private val LINK = Regex("""URI="([^"]*)"""")
        /** Chromecasts only take HLS from a server that says any page may have it. */
        private const val OPEN = "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, HEAD, OPTIONS\r\nAccess-Control-Allow-Headers: Content-Type, Accept-Encoding, Range\r\nAccess-Control-Expose-Headers: Content-Length, Content-Range\r\n"
        private fun copy(i: InputStream, o: OutputStream, most: Long) { val b = ByteArray(1 shl 16); var left = most; while (left > 0) { val n = i.read(b, 0, minOf(b.size.toLong(), left).toInt()); if (n < 0) break; o.write(b, 0, n); left -= n }; o.flush() }
        internal fun typeOf(name: String, said: String?): String = when (name.substringAfterLast('.').lowercase()) {
            "mp4", "m4v", "mov" -> "video/mp4"; "mkv" -> "video/x-matroska"; "webm" -> "video/webm"; "mp3" -> "audio/mpeg"; "aac" -> "audio/aac"; "m4a" -> "audio/mp4"
            else -> said?.substringBefore(';')?.trim()?.takeIf { it.startsWith("video/") || it.startsWith("audio/") } ?: "video/mp4"
        }
        private fun pieceType(name: String, said: String?) = when (name.substringAfterLast('.').lowercase()) { "ts" -> "video/mp2t"; "m4s", "mp4" -> "video/mp4"; "aac" -> "audio/aac"; "vtt" -> "text/vtt"; else -> said?.substringBefore(';') ?: "video/mp2t" }
    }
}

/** A channel's stream or a .ts file, as the pieces of an HLS list. */
internal class Pieces private constructor(private val log: (String) -> Unit, private val saved: CastFile?, private val dir: File?, private val live: Boolean) {
    private class One(val number: Int, val ms: Long, val tables: ByteArray, val from: Long, val size: Long, val file: File?, /** The stream began anew before it. */ val anew: Boolean)
    private val lock = Object()
    private val list = ArrayList<One>(); private var made = 0
    private var over = false; private var closed = false; private var wrong: IOException? = null
    private var wanted = 0 // the latest piece asked for
    @Volatile private var answer: Response? = null

    /** From the provider: kept in files of [dir], the newest few. */
    constructor(dir: File, log: (String) -> Unit, live: Boolean, connect: (first: Boolean) -> Response) : this(log, null, dir.apply { deleteRecursively(); mkdirs() }, live) { start { stream(connect) } }
    /** A file here: only where each piece begins is kept. */
    constructor(file: CastFile, log: (String) -> Unit) : this(log, file, null, false) { start { file(file) } }
    private fun start(f: () -> Unit) { Thread({ try { f() } catch (e: IOException) { synchronized(lock) { if (wrong == null) wrong = e } } finally { synchronized(lock) { over = true; lock.notifyAll() } } }, "cast-pieces").apply { isDaemon = true }.start() }

    private fun file(f: CastFile) {
        val cut = TsCutter(bytes = { _, _, _ -> }) { p -> add(One(0, p.ms, p.tables, p.from, p.to - p.from, null, false)) }
        val b = ByteArray(1 shl 18)
        f.open(0).use { i -> while (!closed) { val n = i.read(b); if (n < 0) break; cut.add(b, 0, n); if (cut.picture in TsCutter.TOO_OLD) throw CantCast(true) } }
        cut.finish()
    }

    private fun stream(connect: (Boolean) -> Response) {
        var out: RandomAccessFile? = null; var open = File(dir, "open"); var n = 0; var anew = false
        val cut = TsCutter(bytes = { b, i, size -> (out ?: run { open = File(dir, "${n++}.ts"); RandomAccessFile(open, "rw").also { out = it } }).write(b, i, size) }) { p ->
            out?.close(); out = null; add(One(0, p.ms, p.tables, 0, open.length(), open, anew)); anew = false }
        var first = true; var tries = 0; val b = ByteArray(1 shl 16)
        try { while (!closed) {
            var got = 0L
            try { connect(first).also { answer = it }.use { a -> val i = a.body!!.byteStream(); while (!closed) { val x = i.read(b); if (x < 0) break; got += x; cut.add(b, 0, x); if (cut.picture in TsCutter.TOO_OLD) throw CantCast(true); if (!live) keepPace() } } }
            catch (e: CantCast) { throw e } catch (e: IOException) { if (closed) break; log("cast: ${e.javaClass.simpleName}") }
            if (!live && got > 0 || closed) break // a film is over
            first = false; cut.anew(); out?.close(); out = null; anew = true
            tries = if (got > 2_000_000) 0 else tries + 1; if (tries > 6) throw IOException("The channel stopped sending")
            Thread.sleep(minOf(tries * 1_000L, 5_000L))
        } } finally { if (!closed) cut.finish(); out?.close() }
    }
    /** A film comes faster than it plays: not far ahead, or the device fills up. */
    private fun keepPace() = synchronized(lock) { while (!closed && made - wanted > 8) lock.wait(1_000) }

    private fun add(o: One) = synchronized(lock) {
        if (o.size <= 0) return
        list += One(made++, o.ms, o.tables, o.from, o.size, o.file, o.anew)
        while (dir != null && list.size > KEPT) { if (!live && list[0].number >= wanted - 2) break; list.removeAt(0).file?.delete() }
        lock.notifyAll()
    }

    /** Until it can begin: three pieces, or a file's list to its end (a long one goes on being looked through while it plays). */
    fun settle() = synchronized(lock) {
        val end = System.nanoTime() + (if (saved != null) 25 else 40) * 1_000_000_000L
        while (!over && !closed && (saved != null || list.size < 3)) { val left = (end - System.nanoTime()) / 1_000_000; if (left <= 0) break; lock.wait(left) }
        // What was cut before it was recognised doesn't count.
        (wrong as? CantCast)?.let { throw it }
        if (list.isEmpty()) throw wrong ?: CantCast(false)
    }

    fun list(): String = synchronized(lock) {
        val shown = if (live) list.takeLast(6) else list
        buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:${(shown.maxOf { it.ms } + 999) / 1000}\n#EXT-X-MEDIA-SEQUENCE:${shown.first().number}\n")
            if (saved != null) append("#EXT-X-PLAYLIST-TYPE:${if (over) "VOD" else "EVENT"}\n")
            for (o in shown) { if (o.anew) append("#EXT-X-DISCONTINUITY\n"); append("#EXTINF:%.3f,\n".format(java.util.Locale.ROOT, o.ms / 1000.0)).append("${o.number}.ts\n") }
            if (over) append("#EXT-X-ENDLIST\n")
        }
    }

    /** [give] gets the piece's size and what writes it; null = it isn't there any more. */
    fun piece(n: Int, give: (Long, (OutputStream) -> Unit) -> Unit): Unit? {
        val o = synchronized(lock) { wanted = maxOf(wanted, n); lock.notifyAll(); list.find { it.number == n } } ?: return null
        val i = try { o.file?.inputStream() ?: saved!!.open(o.from) } catch (e: IOException) { return null }
        i.use { give(o.tables.size + o.size) { out -> out.write(o.tables); val b = ByteArray(1 shl 16); var left = o.size; while (left > 0) { val x = i.read(b, 0, minOf(b.size.toLong(), left).toInt()); if (x < 0) break; out.write(b, 0, x); left -= x } } }
        return Unit
    }
    /** How long a file is, once it was looked through. */
    val length: Long get() = synchronized(lock) { if (saved != null && over) list.sumOf { it.ms } else 0 }

    fun close() { closed = true; synchronized(lock) { lock.notifyAll(); list.clear() }; runCatching { answer?.close() }; dir?.deleteRecursively() }

    private companion object { const val KEPT = 12 }
}
