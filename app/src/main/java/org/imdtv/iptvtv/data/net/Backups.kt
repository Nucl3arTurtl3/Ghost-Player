package org.imdtv.iptvtv.data.net

import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.imdtv.iptvtv.data.vpn.VpnException

/**
 * The second address some providers give for the same login. A request to a playlist's server that gets no answer is asked of the other
 * address instead, and for [DOWN_MS] that one is asked first. Everything the app asks of a playlist's servers goes through here: lists, guide,
 * streams, recordings, downloads and pictures. Saved links keep the address they came with.
 */
class Backups(private val now: () -> Long = SystemClock::elapsedRealtime) : Interceptor {
    private class End(val at: HttpUrl) { @Volatile var downUntil = 0L }
    private data class Two(val main: String, val backup: String) {
        val ends = main.toHttpUrlOrNull()?.let { m -> backup.toHttpUrlOrNull()?.let { b -> End(m) to End(b) } }
    }
    @Volatile private var pairs: Map<Long, Two> = emptyMap()

    private var known: Set<Long> = emptySet()

    /** The playlists as they are now. */
    @Synchronized fun set(all: List<ProviderEntity>) { pairs = all.mapNotNull { p -> two(p)?.let { p.id to it } }.toMap(); known = all.mapTo(HashSet()) { it.id } }

    /** [p] was just added, and is asked for its lists before the next [set]. One known already is left: [p] may be from before an edit. */
    @Synchronized fun note(p: ProviderEntity) { if (p.id !in known) two(p)?.let { pairs = pairs + (p.id to it) } }

    /** The same as before stays the same object: it knows which address is down. */
    private fun two(p: ProviderEntity): Two? {
        if (p.backupUrl.isEmpty()) return null
        val main = backupAddress(p.type, p.url) ?: return null // the same form: without an M3U's login, for one
        return Two(main, p.backupUrl).let { t -> pairs[p.id]?.takeIf { it == t } ?: t }.takeIf { it.ends != null }
    }

    private class Way(val from: End, val other: End, val url: HttpUrl)
    private fun way(url: HttpUrl): Way? {
        for (exact in listOf(true, false)) for (t in pairs.values) { val (m, b) = t.ends ?: continue
            swap(url, m.at, b.at, exact)?.let { return Way(m, b, it) }
            swap(url, b.at, m.at, exact)?.let { return Way(b, m, it) } // a list loaded from the backup names it in its links
        }
        return null
    }

    fun has(url: String): Boolean = pairs.isNotEmpty() && url.toHttpUrlOrNull()?.let(::way) != null

    /** [url] as it is best asked for now, by what is known without asking. */
    fun now(url: String): String {
        val w = (if (pairs.isEmpty()) null else url.toHttpUrlOrNull()?.let(::way)) ?: return url
        return if (w.from.downUntil > now() && w.other.downUntil <= now()) w.url.toString() else url
    }

    /** [now] for a program that makes its own requests (libmpv): the server is knocked on first. Waits: not on the main thread. */
    fun knock(url: String, client: OkHttpClient): String {
        val w = (if (pairs.isEmpty()) null else url.toHttpUrlOrNull()?.let(::way)) ?: return url
        val asked = now(url)
        if (asked != url || opens(url.toHttpUrlOrNull()!!, client) || !opens(w.url, client)) return asked
        down(w.from, w.other)
        return w.url.toString()
    }

    private fun opens(url: HttpUrl, client: OkHttpClient) = try {
        client.socketFactory.createSocket().use { it.connect(InetSocketAddress(client.dns.lookup(url.host).first(), url.port), CONNECT_MS); true }
    } catch (e: IOException) { false }

    private fun down(end: End, other: End) {
        Log.w(TAG, "${end.at.host} doesn't answer, using ${other.at.host}")
        end.downUntil = now() + DOWN_MS; other.downUntil = 0
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request()
        val w = (if (pairs.isEmpty()) null else way(asked.url)) ?: return chain.proceed(asked)
        val swapped = w.from.downUntil > now() && w.other.downUntil <= now()
        val (first, second) = asked.newBuilder().url(w.url).build().let { if (swapped) it to asked else asked to it }
        // A server that is gone mustn't cost the usual wait each time: there is another one to ask.
        val quick = chain.withConnectTimeout(minOf(chain.connectTimeoutMillis().takeIf { it > 0 } ?: CONNECT_MS, CONNECT_MS), TimeUnit.MILLISECONDS)
        var failed: IOException? = null
        var dead: Response? = null
        try {
            val r = quick.proceed(first)
            if (r.code !in DEAD) return r
            dead = r.newBuilder().body(r.peekBody(64 * 1024L).bytes().toResponseBody(r.body?.contentType())).build()
            r.close()
        } catch (e: IOException) {
            // What isn't a plain question may have been taken in already: only asked again when it never got there.
            if (chain.call().isCanceled() || e is VpnException || asked.method !in setOf("GET", "HEAD") && !neverArrived(e)) throw e
            failed = e
        }
        val answer = try { chain.proceed(second) } catch (e: IOException) { if (chain.call().isCanceled()) throw e; null }
        // A refusal by the other address (one mistyped, say) isn't what went wrong.
        if (answer == null || answer.code >= 400) { answer?.close(); return dead ?: throw failed!! }
        if (swapped) down(w.other, w.from) else down(w.from, w.other)
        return answer
    }

    companion object {
        private const val TAG = "Backups"
        const val DOWN_MS = 5 * 60_000L
        private const val CONNECT_MS = 6_000
        /** Said by the protection in front of a server (Cloudflare) when the server itself is gone. */
        private val DEAD = setOf(521, 522, 523, 530)

        private fun neverArrived(e: IOException) = e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.NoRouteToHostException ||
            e is java.net.SocketTimeoutException && e.message.orEmpty().contains("connect")

        /** [url] with [from]'s address turned into [to]'s; null when it isn't on [from]'s server. Not [exact]: streams of the same server on another port. */
        internal fun swap(url: HttpUrl, from: HttpUrl, to: HttpUrl, exact: Boolean): HttpUrl? {
            if (url.host != from.host) return null
            if (!exact) return if (from.host == to.host) null else url.newBuilder().host(to.host).build()
            if (url.scheme != from.scheme || url.port != from.port) return null
            val at = from.encodedPath.trimEnd('/')
            if (at.isNotEmpty() && url.encodedPath != at && !url.encodedPath.startsWith("$at/")) return null
            return url.newBuilder().scheme(to.scheme).host(to.host).port(to.port).encodedPath(to.encodedPath.trimEnd('/') + url.encodedPath.removePrefix(at).ifEmpty { "/" }).build()
        }

        /** What of a typed address is kept: the server, for Xtream Codes with the folder it is in. No login that came along with it. null = no web address. */
        fun backupAddress(type: ProviderType, typed: String): String? {
            val t = typed.trim().ifEmpty { return null }
            val url = (if ("://" in t) t else "http://$t").toHttpUrlOrNull() ?: return null
            val path = if (type == ProviderType.XTREAM) url.encodedPath.substringBeforeLast("/player_api.php").substringBeforeLast("/get.php").trimEnd('/') else ""
            return HttpUrl.Builder().scheme(url.scheme).host(url.host).port(url.port).build().toString().trimEnd('/') + path
        }
    }
}
