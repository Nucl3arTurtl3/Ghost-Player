package org.imdtv.iptvtv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.Call
import okhttp3.OkHttpClient

/** ExoPlayer's web requests over [client], which goes through a playlist's VPN ([org.imdtv.iptvtv.data.vpn.Vpns.client]). */
@OptIn(UnstableApi::class)
internal class TunnelSources(private val client: OkHttpClient, headers: Map<String, String>, private val listener: TransferListener?) : HttpDataSource.Factory {
    // Without one OkHttp gives its own name, which some panels refuse; this is what the player sends without a VPN.
    private val agent = headers["User-Agent"] ?: System.getProperty("http.agent") ?: "Android"
    private var others = headers - "User-Agent"

    override fun setDefaultRequestProperties(properties: Map<String, String>) = apply { others = properties }
    override fun createDataSource(): HttpDataSource = Source(client, agent, others, listener)

    /** Closing one half-way ends its connection at once, also when another thread is waiting for its next bytes: accounts allow few. */
    private class Source private constructor(private val calls: Calls, private val inner: HttpDataSource) : HttpDataSource by inner {
        constructor(client: OkHttpClient, agent: String, headers: Map<String, String>, listener: TransferListener?) : this(Calls(client), agent, headers, listener)
        private constructor(calls: Calls, agent: String, headers: Map<String, String>, listener: TransferListener?) :
            this(calls, OkHttpDataSource.Factory(calls).setUserAgent(agent).setDefaultRequestProperties(headers).setTransferListener(listener).createDataSource())
        @Volatile private var ended = false
        private val busy = Any() // OkHttp's streams may not be closed in the middle of a read
        override fun open(spec: DataSpec): Long = synchronized(busy) { ended = false; calls.last = null; inner.open(spec) }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = synchronized(busy) { inner.read(buffer, offset, length).also { if (it == C.RESULT_END_OF_INPUT) ended = true } }
        override fun close() { if (!ended) calls.last?.cancel(); synchronized(busy) { inner.close() } } // the cancelled read ends at once
    }

    private class Calls(private val client: OkHttpClient) : Call.Factory {
        @Volatile var last: Call? = null
        override fun newCall(request: okhttp3.Request) = client.newCall(request).also { last = it }
    }
}

/**
 * ExoPlayer's web requests without a VPN. As ever ([usual]), but over the app's own client ([own]) when that knows better: a DNS service was
 * picked or the playlist has a backup address ([better]), or the usual way didn't find the server.
 */
@OptIn(UnstableApi::class)
internal class DirectSources(private val usual: HttpDataSource.Factory, private val own: HttpDataSource.Factory, private val better: (String) -> Boolean) : HttpDataSource.Factory {
    override fun setDefaultRequestProperties(properties: Map<String, String>) = apply { usual.setDefaultRequestProperties(properties); own.setDefaultRequestProperties(properties) }
    override fun createDataSource(): HttpDataSource = Source(usual.createDataSource(), own.createDataSource(), better)

    private class Source(private val usual: HttpDataSource, private val own: HttpDataSource, private val better: (String) -> Boolean) : HttpDataSource {
        @Volatile private var used = usual
        override fun open(spec: DataSpec): Long {
            used = if (better(spec.uri.toString())) own else usual
            if (used === own) return own.open(spec)
            return try { usual.open(spec) } catch (e: HttpDataSource.HttpDataSourceException) {
                // Refused: an internet company's block may lead to the device itself, where nothing listens.
                if (generateSequence<Throwable>(e) { it.cause }.none { it is java.net.UnknownHostException || it is java.net.ConnectException }) throw e
                runCatching { usual.close() }
                used = own
                try { own.open(spec) } catch (again: HttpDataSource.HttpDataSourceException) {
                    if (again is HttpDataSource.InvalidResponseCodeException) throw again
                    throw e // the player knows what to make of it
                }
            }
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = used.read(buffer, offset, length)
        override fun close() = used.close()
        override fun getUri() = used.uri
        override fun getResponseCode() = used.responseCode
        override fun getResponseHeaders(): Map<String, List<String>> = used.responseHeaders
        override fun addTransferListener(listener: TransferListener) { usual.addTransferListener(listener); own.addTransferListener(listener) }
        override fun setRequestProperty(name: String, value: String) { usual.setRequestProperty(name, value); own.setRequestProperty(name, value) }
        override fun clearRequestProperty(name: String) { usual.clearRequestProperty(name); own.clearRequestProperty(name) }
        override fun clearAllRequestProperties() { usual.clearAllRequestProperties(); own.clearAllRequestProperties() }
    }
}

/** How the players reach servers: the app's web client, name lookup and backup addresses. */
class PlayerWeb(val client: okhttp3.OkHttpClient, val names: org.imdtv.iptvtv.data.net.Names, private val backupsOf: () -> org.imdtv.iptvtv.data.net.Backups) {
    val backups get() = backupsOf() // reads the playlists the first time: not on the main thread
    private val proxy by lazy { NameProxy(names.provider) }
    /** The proxy libmpv needs for [url]: none when its own lookup finds the server just as well. */
    fun proxyFor(url: String): String = if (isWeb(url) && names.differs(url.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':'))) proxy.url else ""
}

internal fun isWeb(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)

/** An address of a kind that would go past a VPN: a stream over something other than the web. The box's own files and shares may. */
internal fun leavesTunnel(url: String): Boolean {
    val scheme = url.substringBefore(':', "").takeIf { "://" in url || it.length in 3..5 }?.lowercase() ?: return false
    return scheme.isNotEmpty() && '/' !in scheme && scheme !in setOf("http", "https", "file", "content", "smb", "data", "asset", "timeshift", "hlsshift")
}
