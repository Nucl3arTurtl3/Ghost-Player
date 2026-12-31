package org.imdtv.iptvtv.data.net

import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.imdtv.iptvtv.data.settings.DnsChoice

/**
 * Turns a server's name into its address, the way Settings › Address lookup (DNS) says. Cloudflare and Google are asked over HTTPS, at
 * addresses that need no lookup themselves. What a home network calls its own ("nas.local", "tv") is never sent to them.
 *
 * Not used inside a VPN: there the tunnel looks names up. The idea of a second try for a provider's server is NuvioPlusIPTV's.
 */
class Names(
    private val choice: () -> DnsChoice,
    private val system: Dns = Dns.SYSTEM,
    private val services: Map<DnsChoice, List<HttpUrl>> = SERVICES,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(),
) {
    /** For what isn't a provider's server: on Automatic it is only the device's own lookup, so an ad blocker or family filter goes on working. */
    val app = object : Dns { override fun lookup(hostname: String) = find(hostname, retry = false) }
    /** For providers' servers: on Automatic, one the device's lookup can't find is asked of Cloudflare, then Google. */
    val provider = object : Dns { override fun lookup(hostname: String) = find(hostname, retry = true) }

    /** Cloudflare or Google was picked for everything. */
    val picked: Boolean get() = choice() in services

    private class Answer(val found: List<InetAddress>, val until: Long)
    private val answers = ConcurrentHashMap<String, Answer>()
    /** Services that didn't answer, not asked again until then: each try takes seconds. */
    private val silent = ConcurrentHashMap<HttpUrl, Long>()

    /** Another choice, or another network. */
    fun forget() { answers.clear(); silent.clear() }

    private fun find(host: String, retry: Boolean): List<InetAddress> {
        val c = choice()
        if (!isPublic(host) || c == DnsChoice.DEVICE || c == DnsChoice.AUTO && !retry) return system.lookup(host)
        if (c in services) return ask(listOf(c), host) ?: system.lookup(host)
        known(host)?.takeIf { it.isNotEmpty() }?.let { return it }
        val failed = try {
            // An internet company's block often answers with the device itself: as good as not found.
            system.lookup(host).filterNot { it.isLoopbackAddress || it.isAnyLocalAddress }.ifEmpty { null }?.let { return it }
            UnknownHostException("$host leads nowhere")
        } catch (e: UnknownHostException) { e }
        return ask(services.keys.toList(), host)?.also { Log.i(TAG, "$host found by another lookup than the device's") } ?: throw failed
    }

    /** A program that looks names up itself (libmpv) wouldn't get to [host] the way the setting says. */
    fun differs(host: String): Boolean {
        if (!isPublic(host) || choice() == DnsChoice.DEVICE) return false
        if (picked) return true
        if (runCatching { system.lookup(host).any { !it.isLoopbackAddress && !it.isAnyLocalAddress } }.getOrDefault(false)) return false
        return ask(services.keys.toList(), host) != null
    }

    private fun known(host: String) = answers[host]?.takeIf { it.until > now() }?.found

    /** null = none of [which] knows it, or none answers. */
    private fun ask(which: List<DnsChoice>, host: String): List<InetAddress>? {
        known(host)?.let { return it.ifEmpty { null } }
        for (service in which.flatMap { services.getValue(it) }) {
            if ((silent[service] ?: 0) > now()) continue
            val (found, seconds) = query(service, host, V4)?.let { if (it.first.isEmpty()) query(service, host, V6) else it }
                ?: run { silent[service] = now() + SILENT_MS; null } ?: continue
            if (answers.size > 500) answers.clear()
            answers[host] = Answer(found, now() + if (found.isEmpty()) 30_000 else seconds.coerceIn(60, 600) * 1000)
            return found.ifEmpty { null }
        }
        return null
    }

    /** The addresses and how many seconds they hold; null = no answer. */
    private fun query(service: HttpUrl, host: String, type: Int): Pair<List<InetAddress>, Long>? = try {
        val url = service.newBuilder().addQueryParameter("name", host).addQueryParameter("type", "$type").build()
        http.newCall(Request.Builder().url(url).header("Accept", "application/dns-json").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val o = Json.parseToJsonElement(r.peekBody(64 * 1024L).string()).jsonObject
            if (o.getValue("Status").jsonPrimitive.content !in setOf("0", "3")) throw IOException("status ${o["Status"]}") // 3 = no such name
            val rows = o["Answer"]?.jsonArray.orEmpty().map { it.jsonObject }.filter { it["type"]?.jsonPrimitive?.content == "$type" }
            rows.mapNotNull { address(host, it["data"]?.jsonPrimitive?.content.orEmpty()) } to
                (rows.mapNotNull { it["TTL"]?.jsonPrimitive?.content?.toLongOrNull() }.minOrNull() ?: 60)
        }
    } catch (e: Exception) { Log.i(TAG, "${service.host} gave no answer: $e"); null }

    /** [text] is an address written out, never looked up. */
    private fun address(host: String, text: String): InetAddress? =
        if (!text.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}|[0-9a-fA-F:.]*:[0-9a-fA-F:.]*"))) null
        else runCatching { InetAddress.getByAddress(host, InetAddress.getByName(text).address) }.getOrNull()

    companion object {
        private const val TAG = "Names"
        private const val V4 = 1
        private const val V6 = 28
        private const val SILENT_MS = 60_000L
        private val HOME = listOf(".local", ".lan", ".home", ".internal", ".localdomain", ".home.arpa", ".localhost")
        val SERVICES: Map<DnsChoice, List<HttpUrl>> = linkedMapOf(
            DnsChoice.CLOUDFLARE to listOf("https://1.1.1.1/dns-query".toHttpUrl(), "https://1.0.0.1/dns-query".toHttpUrl()),
            DnsChoice.GOOGLE to listOf("https://8.8.8.8/resolve".toHttpUrl(), "https://8.8.4.4/resolve".toHttpUrl()))

        /** A name of the internet: not an address, nor a name only the home network knows. */
        internal fun isPublic(host: String): Boolean = host.trimEnd('.').lowercase().let { h ->
            '.' in h && ':' !in h && !h.all { it.isDigit() || it == '.' } && HOME.none(h::endsWith) }
    }
}
