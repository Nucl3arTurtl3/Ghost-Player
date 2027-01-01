package org.imdtv.iptvtv.data.vpn

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okio.ByteString.Companion.decodeBase64
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.source.UiMessage

/** Why a playlist's VPN can't be used; [resId] is what the screen says. An IOException: a VPN that is down is a connection that failed. */
class VpnException(message: String, @androidx.annotation.StringRes override val resId: Int, override val args: List<Any> = emptyList()) : java.io.IOException(message), UiMessage

/** What a VPN provider hands out: a [WireGuardConfig] or an [OpenVpnConfig]. */
interface VpnFile {
    /** The same file is the same VPN on every device, so a backup's playlists find theirs. Says nothing about its keys. */
    val id: String
    val server: String
    /** The server asks for a user name and password too. */
    val login: Boolean get() = false

    companion object {
        /** Throws [VpnException] with the reason when [text] can't be used. Its name says nothing: what is in it does. */
        fun parse(text: String): VpnFile = if (OpenVpnConfig.looksLikeIt(text)) OpenVpnConfig.parse(text) else WireGuardConfig.parse(text)
    }
}

/** One `[Peer]` of a WireGuard file: a server and what goes to it. */
data class WireGuardPeer(val publicKey: String, val presharedKey: String, val host: String, val port: Int, val allowedIps: List<String>, val keepalive: Int)

/** A WireGuard file (`[Interface]` and `[Peer]`), as VPN providers hand them out. Adapted from VesperTV's playlist_wireguard.dart (see NOTICE). */
data class WireGuardConfig(val privateKey: String, val addresses: List<String>, val dns: List<String>, val mtu: Int, val peers: List<WireGuardPeer>) : VpnFile {
    override val server: String get() = peers.first().host

    override val id: String get() = java.security.MessageDigest.getInstance("SHA-256").digest("$privateKey ${peers.first().publicKey}".toByteArray())
        .take(8).joinToString("") { "%02x".format(it) }

    /** What the engine reads (wireguard/main.go). It finds no names by itself on Android: [resolve] gives each server's address. */
    fun engineJson(resolve: (String) -> String): JsonObject = buildJsonObject {
        put("private_key", privateKey)
        putJsonArray("addresses") { addresses.forEach { add(it) } }
        putJsonArray("dns") { dns.forEach { add(it) } }
        put("mtu", mtu)
        putJsonArray("peers") {
            peers.forEach { p -> addJsonObject {
                put("public_key", p.publicKey); put("preshared_key", p.presharedKey)
                val ip = resolve(p.host)
                put("endpoint", if (':' in ip) "[$ip]:${p.port}" else "$ip:${p.port}")
                putJsonArray("allowed_ips") { p.allowedIps.forEach { add(it) } }
                put("keepalive", p.keepalive)
            } }
        }
    }

    companion object {
        private val IP = Regex("""[0-9.]+|[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*""")
        /** AmneziaWG's own settings: a plain WireGuard server can't be reached with them, nor its servers without. */
        private val AMNEZIA = setOf("jc", "jmin", "jmax", "s1", "s2", "h1", "h2", "h3", "h4")

        private fun list(v: String) = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        private fun isKey(v: String) = v.length == 44 && v.decodeBase64()?.size == 32
        private fun endpoint(v: String): Pair<String, Int>? {
            val at = v.lastIndexOf(':')
            val port = v.substring(at + 1).toIntOrNull()?.takeIf { at > 0 && it in 1..65535 } ?: return null
            val host = v.substring(0, at)
            return if (host.startsWith("[") && host.endsWith("]")) host.substring(1, host.length - 1) to port else if (':' in host) null else host to port
        }

        /** Throws [VpnException] with the reason when [text] can't be used. */
        fun parse(text: String): WireGuardConfig {
            val face = HashMap<String, String>()
            val peers = ArrayList<HashMap<String, String>>()
            var part: HashMap<String, String>? = null
            text.removePrefix("\uFEFF").lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() && !it.startsWith(";") }.forEach { line ->
                if (line.startsWith("[")) part = when (line.lowercase()) { "[interface]" -> face; "[peer]" -> HashMap<String, String>().also { peers += it }; else -> null }
                else if ('=' in line) part?.let { p ->
                    // A key ends in "=": only the first one parts the name from the value. Address, DNS and AllowedIPs may come in several lines.
                    val name = line.substringBefore('=').trim().lowercase(); val value = line.substringAfter('=').trim()
                    p[name] = if (name in setOf("address", "dns", "allowedips") && name in p) "${p[name]},$value" else value
                }
            }
            val key = face["privatekey"]
            if (key == null || peers.isEmpty()) throw VpnException("Not a WireGuard file", R.string.vpn_bad_file)
            if (AMNEZIA.any { it in face }) throw VpnException("An AmneziaWG file", R.string.vpn_bad_amnezia)
            val servers = peers.filter { !it["endpoint"].isNullOrEmpty() }.map { p ->
                val (host, port) = endpoint(p.getValue("endpoint")) ?: throw VpnException("Endpoint isn't server:port", R.string.vpn_bad_file)
                WireGuardPeer(p["publickey"].orEmpty(), p["presharedkey"].orEmpty(), host, port, list(p["allowedips"].orEmpty()), p["persistentkeepalive"]?.toIntOrNull() ?: 0)
            }
            val addresses = list(face["address"].orEmpty())
            if (servers.isEmpty() || addresses.isEmpty() || servers.any { it.allowedIps.isEmpty() }) throw VpnException("The WireGuard file isn't complete", R.string.vpn_bad_file)
            if (!isKey(key) || servers.any { !isKey(it.publicKey) || it.presharedKey.isNotEmpty() && !isKey(it.presharedKey) }) throw VpnException("A key isn't valid", R.string.vpn_bad_key)
            // DNS may also name search domains.
            return WireGuardConfig(key, addresses, list(face["dns"].orEmpty()).filter(IP::matches), face["mtu"]?.toIntOrNull()?.takeIf { it in 576..9000 } ?: 0, servers)
        }
    }
}
