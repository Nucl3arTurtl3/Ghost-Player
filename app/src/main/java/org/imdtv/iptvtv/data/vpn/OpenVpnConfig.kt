package org.imdtv.iptvtv.data.vpn

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.imdtv.iptvtv.R

/** One line or `<block>` of an OpenVPN file. */
private class Line(val words: List<String>, val raw: String, val body: String? = null) { val name = words.first().lowercase() }

/**
 * An OpenVPN file (.ovpn) made ready for OpenVPN's own client (openvpn/main.cpp). Only the lines that say how to connect are passed on: what
 * is about the computer it was made for (scripts, logs, users, routes to add) is left out, and never run.
 */
class OpenVpnConfig private constructor(
    private val lines: List<Line>, override val server: String,
    /** The server asks for a user name and password. */ override val login: Boolean,
    /** What the file itself holds of it. */ val user: String, val pass: String,
) : VpnFile {
    /** The same file is the same VPN on every device. Says nothing about what is in it. */
    override val id: String = java.security.MessageDigest.getInstance("SHA-256").digest(lines.joinToString("\n") { it.raw + it.body.orEmpty() }.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    /** What the engine reads (wireguard/ovpn.go). [resolve] gives each server's address; one of them found is enough. */
    fun engineJson(user: String, pass: String, program: String, resolve: (String) -> String): JsonObject {
        val found = HashMap<String, String?>(); var why: VpnException? = null
        fun address(host: String) = found.getOrPut(host) {
            if (found.size >= MAX_NAMES && found.values.any { it != null }) null else try { resolve(host) } catch (e: VpnException) { why = e; null }
        }
        // `remote` may also be inside a <connection>.
        fun put(words: List<String>): String? = address(words[1])?.let { (listOf("remote", it) + words.drop(2)).joinToString(" ") }
        val out = lines.mapNotNull { l ->
            when {
                l.name == "remote" -> put(l.words)
                l.name == "connection" -> {
                    val inner = l.body!!.lines().map { words(it) }.filter { it.isNotEmpty() }
                    val said = inner.mapNotNull { if (it.first().lowercase() == "remote" && it.size > 1) put(it) else if (it.first().lowercase() in KEEP) it.joinToString(" ") { w -> quoted(w) } else null }
                    if (said.none { it.startsWith("remote ") }) null else "<connection>\n${said.joinToString("\n")}\n</connection>"
                }
                l.body != null -> "<${l.name}>\n${l.body}\n</${l.name}>"
                else -> l.words.joinToString(" ") { quoted(it) }
            }
        }
        if (found.values.none { it != null }) throw why ?: VpnException("No server", R.string.vpn_bad_file)
        return buildJsonObject { putJsonObject("openvpn") { put("profile", out.joinToString("\n", postfix = "\n")); put("user", user); put("pass", pass); put("program", program) } }
    }

    companion object {
        private const val MAX_NAMES = 6
        private val FILES = setOf("ca", "cert", "key", "tls-auth", "tls-crypt", "tls-crypt-v2", "extra-certs", "pkcs12", "crl-verify")
        /** What says how to connect. */
        private val KEEP = FILES + setOf("client", "tls-client", "pull", "dev", "dev-type", "proto", "port", "rport", "remote", "remote-random", "server-poll-timeout", "nobind", "float", "connection",
            "cipher", "data-ciphers", "data-ciphers-fallback", "ncp-ciphers", "auth", "tls-cipher", "tls-ciphersuites", "tls-groups", "tls-version-min", "tls-cert-profile", "key-direction",
            "remote-cert-tls", "remote-cert-ku", "remote-cert-eku", "ns-cert-type", "verify-x509-name", "peer-fingerprint", "verify-peer-cert",
            "tun-mtu", "mssfix", "comp-lzo", "compress", "allow-compression", "reneg-sec", "hand-window", "tran-window", "explicit-exit-notify", "auth-user-pass", "auth-nocache",
            "pull-filter", "route-nopull", "redirect-gateway", "dhcp-option", "dns", "client-cert-not-required")
        /** Without these the connection wouldn't be what the file asks for. */
        private val CANNOT = setOf("secret", "fragment", "http-proxy", "socks-proxy", "static-challenge", "tls-verify", "verify-hash", "cryptoapicert", "pkcs11-id", "pkcs11-providers", "scramble")

        fun looksLikeIt(text: String) = text.lineSequence().any { val w = it.trim().lowercase(); w.startsWith("remote ") || w.startsWith("remote\t") || w == "<connection>" || w == "client" || w == "<ca>" }

        /** As OpenVPN reads a line: words, "in quotes" or 'so', a backslash before a character that counts as itself; the rest after # or ; is a remark. */
        private fun words(line: String): List<String> {
            val out = ArrayList<String>(); var w: StringBuilder? = null; var quote = ' '; var i = 0
            while (i < line.length) {
                val c = line[i++]
                when {
                    c == '\\' && quote != '\'' && i < line.length -> w = (w ?: StringBuilder()).append(line[i++])
                    quote != ' ' -> if (c == quote) quote = ' ' else w!!.append(c)
                    c == '"' || c == '\'' -> { quote = c; w = w ?: StringBuilder() }
                    c.isWhitespace() -> { w?.let { out += it.toString() }; w = null }
                    w == null && (c == '#' || c == ';') -> return out
                    else -> w = (w ?: StringBuilder()).append(c)
                }
            }
            w?.let { out += it.toString() }
            return out
        }
        private fun quoted(w: String) = if (w.isNotEmpty() && w.none { it.isWhitespace() || it in "\"'\\#;" }) w else "\"" + w.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        private fun read(text: String): List<Line> {
            val out = ArrayList<Line>(); val all = text.removePrefix("\uFEFF").lines().iterator()
            while (all.hasNext()) {
                val raw = all.next().trim()
                val block = BLOCK.matchEntire(raw)?.groupValues?.get(1)
                if (block == null) { words(raw).takeIf { it.isNotEmpty() }?.let { out += Line(listOf(it.first().removePrefix("--")) + it.drop(1), raw) }; continue }
                val body = ArrayList<String>(); var ended = false
                while (all.hasNext()) { val l = all.next().trim(); if (l.equals("</$block>", ignoreCase = true)) { ended = true; break }; body += l }
                if (!ended) throw VpnException("<$block> doesn't end", R.string.vpn_bad_file)
                out += Line(listOf(block), raw, body.joinToString("\n").trim('\n'))
            }
            return out
        }
        private val BLOCK = Regex("<([a-zA-Z0-9-]+)>")

        /** Throws [VpnException] with the reason when [text] can't be used. */
        fun parse(text: String): OpenVpnConfig {
            val all = read(text)
            fun has(name: String) = all.any { it.name == name }
            fun one(name: String) = all.lastOrNull { it.name == name }
            (all.firstOrNull { it.name in CANNOT } ?: all.firstOrNull { it.name == "dev-type" && it.words.getOrNull(1) == "tap" || it.name == "dev" && !has("dev-type") && it.words.getOrNull(1).orEmpty().startsWith("tap") })
                ?.let { throw VpnException("${it.name} can't be used", R.string.vpn_ovpn_option, listOf(if (it.name.startsWith("dev")) "dev tap" else it.name)) }
            // "[inline]": the same as a block, as OpenVPN itself writes it.
            all.filter { it.name in FILES && it.body == null && it.words.getOrNull(1) != "[inline]" }.takeIf { it.isNotEmpty() }
                ?.let { l -> throw VpnException("Needs other files", R.string.vpn_ovpn_files, listOf(l.map { it.words.getOrNull(1) ?: it.name }.distinct().joinToString(", "))) }
            if (one("pkcs12") != null) throw VpnException("pkcs12 can't be used", R.string.vpn_ovpn_option, listOf("pkcs12"))
            one("key")?.body?.let { if ("ENCRYPTED" in it) throw VpnException("The key has a password", R.string.vpn_ovpn_locked) }
            val inner = all.filter { it.name == "connection" }.flatMap { it.body.orEmpty().lines().map(::words) }.filter { it.isNotEmpty() }
            inner.firstOrNull { it.first().lowercase() in CANNOT }?.let { throw VpnException("${it.first()} can't be used", R.string.vpn_ovpn_option, listOf(it.first())) }
            val server = (all.map { it.words } + inner).firstOrNull { it.first().lowercase() == "remote" && it.size > 1 }?.get(1)
            val trust = has("ca") || has("peer-fingerprint")
            if (server == null || !trust || has("cert") != has("key")) throw VpnException("The OpenVPN file isn't complete", R.string.vpn_bad_file)

            val login = one("auth-user-pass")
            val own = login?.body?.lines().orEmpty()
            val kept = all.filter { l -> l.name in KEEP && !(l.name in FILES && l.body == null) && l.name != "auth-user-pass" && l.name != "client-cert-not-required" && !(l.name == "remote" && l.words.size < 2) }.toMutableList()
            fun say(vararg w: String) { kept += Line(w.toList(), w.joinToString(" ")) }
            if (!has("client")) say("client")
            if (login != null) say("auth-user-pass")
            if (!has("cert")) say("setenv", "CLIENT_CERT", "0") // the password alone
            return OpenVpnConfig(kept, server, login != null, own.getOrNull(0).orEmpty(), own.getOrNull(1).orEmpty())
        }
    }
}
