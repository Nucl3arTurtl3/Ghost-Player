package org.imdtv.iptvtv.player

import android.util.Base64
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread
import okhttp3.Dns

/**
 * libmpv looks names up itself and can't be told how. When the app's lookup is to be used ([org.imdtv.iptvtv.data.net.Names]), its web
 * requests go through this instead: a proxy inside the app that does nothing but connect them, with names found by [dns].
 * Only this device reaches it, and only with the password in [url].
 */
internal class NameProxy(private val dns: Dns) {
    private val password = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val expected = "Basic " + Base64.encodeToString("$USER:$password".toByteArray(), Base64.NO_WRAP)
    private val server by lazy {
        ServerSocket(0, 50, LOOPBACK).also { s ->
            thread(name = "name-proxy", isDaemon = true) { while (true) { val c = try { s.accept() } catch (e: IOException) { break }; thread(name = "name-proxy", isDaemon = true) { serve(c) } } }
        }
    }
    /** Starts it on first use. */
    val url: String get() = "http://$USER:$password@127.0.0.1:${server.localPort}"

    private fun serve(client: Socket) {
        var far: Socket? = null
        try {
            client.soTimeout = 15_000
            val head = head(client.getInputStream()) ?: return client.close()
            client.soTimeout = 0
            val lines = head.split("\r\n").filter { it.isNotEmpty() }
            val (method, target, version) = lines[0].split(' ', limit = 3)
            fun name(l: String) = l.substringBefore(':').trim().lowercase()
            val out = client.getOutputStream()
            if (lines.none { name(it) == "proxy-authorization" && it.substringAfter(':').trim() == expected })
                return say(client, "407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"ghost\"")
            val tunnel = method == "CONNECT"
            val rest = if (tunnel) target else target.substringAfter("http://", "").ifEmpty { return say(client, "400 Bad Request") }
            val place = rest.substringBefore('/').substringBefore('?').substringAfterLast('@')
            val port = place.substringAfterLast(':').toIntOrNull()?.takeIf { place.endsWith(":$it") && !place.endsWith("]") }
            val host = (if (port == null) place else place.substringBeforeLast(':')).trim('[', ']')
            far = try { connect(host, port ?: 80) } catch (e: IOException) { Log.w("NameProxy", "$host: $e"); return say(client, "502 Bad Gateway") }
            if (tunnel) out.write("HTTP/1.1 200 OK\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            else {
                val path = rest.substring(rest.indexOfAny(charArrayOf('/', '?')).takeIf { it >= 0 } ?: rest.length).let { if (it.startsWith('/')) it else "/$it" }
                // One request per connection: the next one may be for another server.
                val headers = lines.drop(1).filterNot { name(it).startsWith("proxy-") || name(it) == "connection" } + "Connection: close"
                far.getOutputStream().write((listOf("$method $path $version") + headers).joinToString("\r\n", postfix = "\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
            }
            val server = far
            // Either side leaving ends both at once: accounts allow few connections.
            val asked = client.getInputStream(); val asks = server.getOutputStream() // not in the thread: after a quick answer both are closed already
            thread(name = "name-proxy", isDaemon = true) { pass(asked, asks); close(client, server) }
            pass(server.getInputStream(), out)
        } catch (e: Exception) { Log.i("NameProxy", "ended: $e") } finally { close(client, far) }
    }

    private fun connect(host: String, port: Int): Socket {
        var failed: IOException? = null
        for (a in dns.lookup(host).take(3)) {
            val s = Socket()
            try { s.connect(InetSocketAddress(a, port), 10_000); return s } catch (e: IOException) { s.close(); failed = e }
        }
        throw failed ?: java.net.UnknownHostException(host)
    }

    private fun say(client: Socket, status: String) { client.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1)) }

    /** Up to the empty line, byte by byte: what follows belongs to the other side. */
    private fun head(from: InputStream): String? {
        val b = java.io.ByteArrayOutputStream()
        var end = 0
        while (b.size() < 64 * 1024) {
            val c = from.read(); if (c < 0) return null
            b.write(c)
            end = if (c == (if (end % 2 == 0) 13 else 10)) end + 1 else if (c == 13) 1 else 0
            if (end == 4) return b.toString("ISO-8859-1")
        }
        return null
    }

    private fun pass(from: InputStream, to: OutputStream) = try {
        val b = ByteArray(64 * 1024)
        while (true) { val n = from.read(b); if (n < 0) break; to.write(b, 0, n) }
    } catch (e: IOException) { }

    private fun close(vararg s: Socket?) = s.forEach { runCatching { it?.close() } }

    private companion object {
        const val USER = "ghost"
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    }
}
