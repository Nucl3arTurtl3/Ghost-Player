package tv.ghostcable.desktop

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.source.StreamRequest
import org.imdtv.iptvtv.data.source.UiMessage
import org.imdtv.iptvtv.data.vpn.VpnException
import org.imdtv.iptvtv.data.vpn.Vpns
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** What the Android app says about [e], in English. */
fun said(e: UiMessage): String? = e.resId?.let { words(it).format(*e.args.toTypedArray()) }

/** A list of texts on disk, each through [Vault]: VPN files hold keys. */
class LockedFile(private val file: File) : SharedPreferences {
    private var kept: Map<String, String> = if (!file.exists()) emptyMap() else runCatching { Json.decodeFromString<Map<String, String>>(file.readText()) }.getOrElse { log("VPN list unreadable: ${it.javaClass.simpleName}"); emptyMap() }
    override val all: Map<String, String> @Synchronized get() = kept.mapValues { Vault.open(it.value) }
    @Synchronized override fun getString(key: String, default: String?) = kept[key]?.let(Vault::open) ?: default
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, String?>()
        override fun putString(key: String, value: String?) = apply { changes[key] = value }
        override fun remove(key: String) = apply { changes[key] = null }
        override fun commit(): Boolean = synchronized(this@LockedFile) {
            kept = kept + changes.filterValues { it != null }.mapValues { Vault.lock(it.value!!) } - changes.filterValues { it == null }.keys
            runCatching { writeSafely(file) { it.writeText(Json.encodeToString(kept)) } }.onFailure { log("VPN list not saved: $it") }.isSuccess
        }
    }
}

private object NoAndroid : Context() { override fun getString(id: Int, vararg args: Any) = words(id).format(*args) }

/** The VPN programs beside the app (wireguard/ and openvpn/, see build.gradle.kts); OpenVPN's is only made for Linux. */
private val programs = File(System.getProperty("ghost.vpn") ?: (System.getProperty("compose.application.resources.dir") ?: "/none") + "/vpn")
private val openVpnProgram = File(programs, "ghost-openvpn")
val OPENVPN get() = openVpnProgram.canExecute()

/** The Android app's own VPNs (see [Vpns]): each playlist may have one, and then reaches its servers through it or not at all. */
val vpns by lazy { Vpns(NoAndroid, providerHttp, File(programs, if (WINDOWS) "ghost-vpn.exe" else "ghost-vpn"), openVpnProgram, LockedFile(File(dataDir, "vpns.json"))) }

/** Saves a VPN file; says at once what can't work here. */
fun addVpn(file: String, name: String, user: String = "", pass: String = ""): org.imdtv.iptvtv.data.vpn.Vpn {
    if (!OPENVPN && org.imdtv.iptvtv.data.vpn.OpenVpnConfig.looksLikeIt(file)) throw IOException("This is an OpenVPN file. On $SYSTEM the app takes WireGuard files (.conf) only. Most VPNs give you one of those too.")
    return vpns.add(file, name, user, pass)
}

/**
 * VLC makes connections of its own, and for https and HLS not even through a proxy. So for a playlist with a VPN it is only ever given
 * addresses on this computer, which lead here; what it asks for is fetched inside the VPN. The links in an HLS playlist are turned the
 * same way, so nothing VLC can read leads around the VPN. Servers whose names only the app's own lookup finds go the same way. Only this computer reaches it, and only with the word in its links.
 */
internal class Relay(private val client: (String) -> OkHttpClient) {
    private data class From(val vpn: String, val headers: Map<String, String>)
    private val froms = CopyOnWriteArrayList<From>()
    private val word = ByteArray(16).also(java.security.SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val server by lazy {
        ServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))).also { s ->
            thread(name = "relay", isDaemon = true) { while (true) { val c = try { s.accept() } catch (e: IOException) { break }; thread(name = "relay", isDaemon = true) { c.use { runCatching { serve(it) } } } } }
        }
    }

    fun url(r: StreamRequest): String { val f = From(r.vpnId, r.headers); froms.addIfAbsent(f); return url(froms.indexOf(f), r.url) }
    private fun url(from: Int, url: String): String {
        // The end of the name stays: VLC goes by it.
        val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/').filter { it.isLetterOrDigit() && it.code < 128 || it in "._-" }.takeLast(60).ifEmpty { "stream" }
        return "http://127.0.0.1:${server.localPort}/$word/$from/${Base64.getUrlEncoder().withoutPadding().encodeToString(url.toByteArray())}/$name"
    }

    private fun serve(c: Socket) {
        c.soTimeout = 15_000
        val lines = generateSequence { line(c) }.takeWhile { it.isNotEmpty() }.take(100).toList(); c.soTimeout = 0
        val (method, path) = lines.firstOrNull()?.split(' ')?.takeIf { it.size == 3 } ?: return
        val parts = path.split('/'); val from = parts.getOrNull(2)?.toIntOrNull()?.let(froms::getOrNull)
        val out = c.getOutputStream().buffered(1 shl 16)
        if (parts.size < 5 || parts[1] != word || from == null || method != "GET" && method != "HEAD") return say(out, "403 Forbidden")
        val sent = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val ask = Request.Builder().url(String(Base64.getUrlDecoder().decode(parts[3]))).method(method, null).header("Accept-Encoding", "identity")
        for (k in listOf("User-Agent", "Range", "Icy-MetaData")) sent[k.lowercase()]?.let { ask.header(k, it) }
        from.headers.forEach { (k, v) -> ask.header(k, v) }
        val call = client(from.vpn).newCall(ask.build())
        val answer = try { call.execute() } catch (e: IOException) { log("VPN: ${e.javaClass.simpleName} ${if (e is VpnException || e is javax.net.ssl.SSLException) e.message else ""}"); return say(out, "502 Bad Gateway") }
        try { answer.use { pass(it, parts[2].toInt(), out, method == "HEAD") } } finally { call.cancel() }
    }

    private fun pass(a: Response, from: Int, out: OutputStream, headOnly: Boolean) {
        val body = a.body!!.source()
        val start = if (headOnly || !a.isSuccessful) "" else { body.request(START); body.buffer.snapshot(minOf(body.buffer.size, START).toInt()).utf8().trimStart('\uFEFF', ' ', '\r', '\n') }
        // Its links can stand in too many places to be sure of them all.
        if (start.startsWith("<") && "<MPD" in start) return say(out, "415 Unsupported Media Type")
        if (start.startsWith("#EXTM3U")) {
            if (!body.request(1)) return
            val text = turned(a.body!!.string(), a.request.url) { url(from, it) }.toByteArray()
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n".toByteArray()); out.write(text); out.flush(); return
        }
        out.write("HTTP/1.1 ${a.code} ${a.message.ifEmpty { "OK" }}\r\n".toByteArray())
        for ((k, v) in a.headers) if (k.lowercase() in PASSED || k.startsWith("icy-", true)) out.write("$k: $v\r\n".toByteArray(Charsets.ISO_8859_1))
        out.write("Connection: close\r\n\r\n".toByteArray()); out.flush()
        if (headOnly) return
        val b = ByteArray(1 shl 16)
        while (true) { val n = body.read(b); if (n < 0) break; out.write(b, 0, n); out.flush() }
    }
    private fun say(out: OutputStream, what: String) { out.write("HTTP/1.1 $what\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush() }
    private fun line(c: Socket): String? { val s = StringBuilder(); val i = c.getInputStream(); while (s.length < 16_384) { val b = i.read(); if (b < 0) return null; if (b == '\n'.code) break; if (b != '\r'.code) s.append(b.toChar()) }; return s.toString() }

    companion object {
        private const val START = 1024L
        private val PASSED = setOf("content-type", "content-length", "content-range", "accept-ranges")
        private val LINK = Regex("""URI="([^"]*)"""")
        /** HLS [text] that came from [at], its every link through [to]. One that isn't a web link leads nowhere. */
        internal fun turned(text: String, at: HttpUrl, to: (String) -> String): String {
            fun link(l: String) = if (l.startsWith("data:")) l else at.resolve(l)?.let { to(it.toString()) } ?: "http://127.0.0.1:1/"
            return text.lines().joinToString("\n") { l -> val s = l.trim()
                if (s.isEmpty()) "" else if (s.startsWith("#")) LINK.replace(s) { "URI=\"${link(it.groupValues[1])}\"" } else link(s) }
        }
    }
}
/** What a playlist with a VPN can't play through it. */
fun notThroughVpn() = VpnException("Not a web link", R.string.vpn_only_web)
