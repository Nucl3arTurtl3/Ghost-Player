package org.imdtv.iptvtv.data.vpn

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.security.Secrets

/** A saved VPN, as the screens show it; its keys stay in [Vpns]. [login]: an OpenVPN one that asks for a user name and password. */
data class Vpn(val id: String, val name: String, val server: String, val openVpn: Boolean = false, val login: Boolean = false)

/** [Vpns.check]'s answer: the address websites see, null when the VPN connects but doesn't lead to the open internet. */
data class VpnCheck(val address: String?, val country: String?)

/**
 * The VPNs a playlist can go through. Each runs as a program of its own (wireguard/, libghost_wg.so) that speaks WireGuard, or
 * OpenVPN with a second program (openvpn/, libghost_ovpn.so), and offers one password-protected proxy on this device, so Android's VPN permission isn't needed and no other app is touched. It is started by the first
 * connection and ends by itself when unused.
 *
 * Whatever goes wrong, a playlist with a VPN gets an error here, never a direct connection: its client's sockets can only reach the proxy, and
 * the addresses its names "resolve" to lead nowhere. The files are kept on this device only, encrypted, in no backup and no sync.
 */
class Vpns(
    private val context: Context, private val http: OkHttpClient,
    private val engine: File = File(context.applicationInfo.nativeLibraryDir, "libghost_wg.so"),
    private val openVpn: File = File(context.applicationInfo.nativeLibraryDir, "libghost_ovpn.so"),
    private val prefs: SharedPreferences = context.getSharedPreferences("vpns", Context.MODE_PRIVATE),
    /** The VPN server's own name is the only one looked up outside the tunnel. */
    private val resolve: (String) -> InetAddress = { host -> InetAddress.getAllByName(host).let { all -> all.firstOrNull { it is java.net.Inet4Address } ?: all.first() } },
) {
    private class Engine(val process: Process, val port: Int, val token: String) {
        val since = System.nanoTime()
        val alive get() = runCatching { process.exitValue() }.isFailure // isAlive needs API 26
        val password get() = okhttp3.Credentials.basic(USER, token)
        /** Its input ends: an OpenVPN server is told, so the account's place there is free at once. Then, in any case, it is stopped. */
        fun end() { runCatching { process.outputStream.close() }; Thread({ runCatching { Thread.sleep(3000) }; process.destroy() }, "vpn").apply { isDaemon = true; start() } }
    }

    private val running = ConcurrentHashMap<String, Engine>()
    @androidx.annotation.VisibleForTesting internal fun programs() = running.values.map { it.process }
    private val locks = ConcurrentHashMap<String, Any>()
    private val clients = ConcurrentHashMap<String, OkHttpClient>()

    /** Each VPN's own open connections, whichever client made them. */
    private val pools = ConcurrentHashMap<String, ConnectionPool>()

    private val _list = MutableStateFlow(read())
    val list: StateFlow<List<Vpn>> = _list

    private fun read(): List<Vpn> = prefs.all.mapNotNull { (id, v) ->
        runCatching { Json.parseToJsonElement(v as String).jsonObject.let { o ->
            fun s(k: String) = o[k]?.jsonPrimitive?.content
            Vpn(id, s("name")!!, s("server")!!, s("kind") == "openvpn", s("login") == "true")
        } }.getOrNull()
    }.sortedBy { it.name.lowercase() }

    /**
     * Saves a WireGuard or OpenVPN file and returns its VPN; throws [VpnException] when it is neither. The same file again only takes the new
     * name, and the new [user] and [pass] when there are some.
     */
    fun add(file: String, name: String = "", user: String = "", pass: String = ""): Vpn {
        val config = VpnFile.parse(file)
        val vpn = Vpn(config.id, name.trim().removeSuffix(".conf").removeSuffix(".ovpn").ifEmpty { config.server }, config.server, config is OpenVpnConfig, config.login)
        val before = saved(vpn.id)
        write(vpn.id, buildJsonObject {
            put("name", vpn.name); put("server", vpn.server); put("file", Secrets.encrypt(file))
            if (vpn.openVpn) put("kind", "openvpn")
            if (vpn.login) {
                put("login", true)
                val (u, p) = if (user.isNotEmpty() || pass.isNotEmpty()) user to pass else (config as OpenVpnConfig).let { it.user to it.pass }
                if (u.isNotEmpty()) { put("user", Secrets.encrypt(u)); put("pass", Secrets.encrypt(p)) } else listOf("user", "pass").forEach { k -> before?.get(k)?.let { put(k, it) } }
            }
        })
        stop(vpn.id)
        return vpn
    }

    /** The user name saved for VPN [id], "" when it has none yet. */
    fun user(id: String): String = saved(id)?.let { secret(it, "user") }.orEmpty()

    /** Saves the login of VPN [id]; null = as it was. The next connection uses it. True when both parts are there now. */
    fun login(id: String, user: String? = null, pass: String? = null): Boolean {
        if (user == null && pass == null) return saved(id)?.let { !secret(it, "user").isNullOrEmpty() && !secret(it, "pass").isNullOrEmpty() } ?: false
        val o = JsonObject((saved(id) ?: return false).let { o -> o + listOfNotNull(user?.let { "user" to it }, pass?.let { "pass" to it }).associate { (k, v) -> k to JsonPrimitive(Secrets.encrypt(v)) } })
        write(id, o)
        stop(id)
        return !secret(o, "user").isNullOrEmpty() && !secret(o, "pass").isNullOrEmpty()
    }

    private fun write(id: String, o: JsonObject) { prefs.edit().putString(id, o.toString()).commit(); _list.value = read() }
    private fun saved(id: String): JsonObject? = prefs.getString(id, null)?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
    private fun secret(o: JsonObject, key: String) = runCatching { Secrets.decrypt(o.getValue(key).jsonPrimitive.content) }.getOrNull()

    fun remove(id: String) {
        prefs.edit().remove(id).commit()
        _list.value = read()
        stop(id)
    }

    private fun stop(id: String) {
        synchronized(lock(id)) { running.remove(id)?.end() }
        pools[id]?.evictAll() // the program takes a moment to end: nothing more goes over what was left open to it
    }

    private fun lock(id: String) = locks.getOrPut(id) { Any() }

    /** What VPN [id]'s program is told. */
    private fun config(id: String): JsonObject {
        val o = saved(id)
        val file = o?.let { secret(it, "file") }?.let(VpnFile::parse) ?: throw VpnException("The playlist's VPN isn't on this device", R.string.vpn_missing)
        val find = { host: String -> try { resolve(host).hostAddress!!.substringBefore('%') } catch (e: IOException) { throw VpnException("The VPN server's name isn't found", R.string.vpn_down) } }
        return when (file) {
            is WireGuardConfig -> file.engineJson(find)
            is OpenVpnConfig -> {
                if (!openVpn.canExecute()) throw VpnException("No OpenVPN program for this processor", R.string.vpn_not_here)
                val user = secret(o, "user").orEmpty()
                if (file.login && user.isEmpty()) throw VpnException("No user name yet", R.string.vpn_need_login)
                file.engineJson(user, secret(o, "pass").orEmpty(), openVpn.path, find)
            }
            else -> error("no such kind")
        }
    }

    /** Playlist traffic for VPN [id]; "" = no VPN, the client as it is. */
    fun client(id: String): OkHttpClient = if (id.isEmpty()) http else clients.getOrPut(id) { through(id, http) }

    /** [base] with every connection made inside VPN [id]. */
    fun through(id: String, base: OkHttpClient): OkHttpClient {
        require(id.isNotEmpty())
        return base.newBuilder().proxy(Proxy.NO_PROXY).dns(TunnelDns()).connectionPool(pools.getOrPut(id) { ConnectionPool() })
            .socketFactory(object : SocketFactory() {
                override fun createSocket(): Socket = TunnelSocket(id)
                override fun createSocket(host: String, port: Int) = throw UnsupportedOperationException()
                override fun createSocket(host: String, port: Int, from: InetAddress?, fromPort: Int) = throw UnsupportedOperationException()
                override fun createSocket(host: InetAddress, port: Int) = throw UnsupportedOperationException()
                override fun createSocket(host: InetAddress, port: Int, from: InetAddress?, fromPort: Int) = throw UnsupportedOperationException()
            }).build()
    }

    /** VPN [id]'s proxy with its password, for libmpv. Starts it: not on the main thread. */
    fun proxyUrl(id: String): String = engine(id).let { "http://$USER:${it.token}@127.0.0.1:${it.port}" }

    /** Hands the name on as it is, with an address set aside for documentation: the tunnel looks names up itself. */
    private class TunnelDns : Dns { // a class, not one object: OkHttp shares connections between clients with the same Dns
        override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(hostname, byteArrayOf(192.toByte(), 0, 2, 1)))
    }

    /** A connection to the engine's proxy, which connects on inside the tunnel; from there on a plain socket. */
    private inner class TunnelSocket(private val id: String) : Socket() {
        override fun connect(endpoint: SocketAddress) = connect(endpoint, 0)
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val to = endpoint as InetSocketAddress
            val host = to.hostString.let { if (':' in it) "[$it]" else it } // hostString: never a lookup
            val e = engine(id)
            super.connect(InetSocketAddress(LOOPBACK, e.port), timeout)
            val wait = soTimeout
            soTimeout = ANSWER_MS
            getOutputStream().apply { write("CONNECT $host:${to.port} HTTP/1.1\r\nProxy-Authorization: ${e.password}\r\n\r\n".toByteArray()); flush() }
            val head = StringBuilder()
            // Byte by byte: what follows the empty line is the server's.
            val input = getInputStream()
            while (!head.endsWith("\r\n\r\n") && head.length < 4096) head.append(input.read().also { if (it < 0) throw IOException("The VPN closed the connection") }.toChar())
            if (!head.startsWith("HTTP/1.1 200")) { close(); throw refused(id, e, REASON.find(head)?.groupValues?.get(1)) }
            soTimeout = wait
        }
    }

    private fun refused(id: String, e: Engine, reason: String?): VpnException {
        // Its server may have moved, or the engine lost its way: a new start next time. Not one that has only just begun.
        if (reason in TRY_AGAIN && System.nanoTime() - e.since > RESTART_NS) synchronized(lock(id)) { if (running.remove(id, e)) e.end() }
        return when (reason) {
            "no_host" -> VpnException("The server doesn't answer through the VPN", R.string.vpn_no_host)
            "no_dns" -> VpnException("The VPN file has no DNS", R.string.vpn_no_dns)
            "bad_login" -> VpnException("The VPN refuses the login", R.string.vpn_bad_login)
            "refused", "bad_profile" -> VpnException("The VPN's server and its file don't fit: $reason", R.string.vpn_refused)
            else -> VpnException("The VPN doesn't connect", R.string.vpn_down)
        }
    }

    /** VPN [id]'s program, started when it isn't running. Waits for it: not on the main thread. */
    private fun engine(id: String): Engine {
        running[id]?.takeIf { it.alive }?.let { return it }
        return synchronized(lock(id)) {
            running[id]?.takeIf { it.alive } ?: start(id).also { running[id] = it }
        }
    }

    private fun start(id: String): Engine {
        if (!engine.canExecute()) throw VpnException("No VPN program for this processor", R.string.vpn_not_here)
        val json = config(id)
        val p = ProcessBuilder(engine.path).apply { environment()["GODEBUG"] = "madvdontneed=1" }.start() // gives freed memory back at once
        thread { p.errorStream.bufferedReader().forEachLine { Log.i(TAG, it) } } // holds no names and no keys
        val answer = CompletableFuture<String>()
        thread { answer.complete(runCatching { p.inputStream.bufferedReader().readLine() }.getOrNull().orEmpty()) }
        runCatching { p.outputStream.write("$json\n".toByteArray()); p.outputStream.flush() } // stays open: the program ends with it
        val said = runCatching { answer.get(START_S, TimeUnit.SECONDS) }.getOrDefault("").split(' ')
        val port = said.getOrNull(1)?.toIntOrNull()
        if (said[0] != "READY" || said.size != 4 || said[3] != PROTOCOL || port == null) {
            Log.w(TAG, "not started: ${said.joinToString(" ")}")
            p.destroy()
            throw VpnException("The VPN program didn't start", R.string.vpn_down)
        }
        return Engine(p, port, said[2])
    }

    private fun thread(work: () -> Unit) = Thread({ runCatching(work) }, "vpn").apply { isDaemon = true; start() }

    /** Connects and asks a website which address it sees; throws [VpnException] when the VPN doesn't connect. */
    suspend fun check(id: String): VpnCheck = withContext(Dispatchers.IO) {
        try {
            client(id).newBuilder().callTimeout(25, TimeUnit.SECONDS).build().newCall(Request.Builder().url(TRACE).build()).execute().use { r ->
                val said = r.body!!.string().lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
                VpnCheck(said["ip"], said["loc"])
            }
        } catch (e: IOException) {
            if (status(id).getValue("handshake").jsonPrimitive.long == 0L) throw e as? VpnException ?: VpnException("The VPN doesn't connect", R.string.vpn_down)
            VpnCheck(null, null)
        }
    }

    private fun status(id: String): JsonObject {
        val e = engine(id)
        return Socket().use { s ->
            s.soTimeout = ANSWER_MS
            s.connect(InetSocketAddress(LOOPBACK, e.port), ANSWER_MS)
            s.getOutputStream().apply { write("GET /status HTTP/1.1\r\nProxy-Authorization: ${e.password}\r\n\r\n".toByteArray()); flush() }
            Json.parseToJsonElement(s.getInputStream().bufferedReader().readText().substringAfter("\r\n\r\n")).jsonObject
        }
    }

    private companion object {
        const val TAG = "IptvVpn"
        const val USER = "tv"
        const val PROTOCOL = "2"
        const val START_S = 15L
        const val ANSWER_MS = 20_000 // the engine gives up after 15 s
        const val RESTART_NS = 30_000_000_000L
        /** A new program may do better: a server that moved, or a login refused because the account was in use elsewhere. */
        val TRY_AGAIN = setOf("no_vpn", "bad_login", "refused")
        /** Cloudflare's own page that says who is asking, by address: works without the VPN's DNS. */
        const val TRACE = "https://1.1.1.1/cdn-cgi/trace"
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val REASON = Regex("X-Reason: (\\w+)")
    }
}
