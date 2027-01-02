package org.imdtv.iptvtv.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetAddress

data class CastDevice(val id: String, val name: String, val model: String, val host: String, val port: Int)

/** What to put on the TV. [picture]: a web link, fetched here and not by the Chromecast. [moved] hears where it is, every few seconds and at the end, for Resume; length 0 = not known. */
class CastItem(val title: String, val line: String?, val picture: String?, val source: CastSource, val startMs: Long = 0, val key: String = "", /** Known beforehand, 0 = not. */ val lengthMs: Long = 0, val moved: (Long, Long) -> Unit = { _, _ -> }, val ended: () -> Unit = {}) {
    val live get() = (source as? CastSource.Web)?.live == true
}

enum class CastTrouble { /** No answer from the Chromecast. */ AWAY, /** The provider or file gave nothing. */ NOTHING, /** A kind of picture or sound it doesn't know. */ KIND }

data class CastNow(val device: CastDevice, val item: CastItem, val play: CastPlay, val volume: Float, val muted: Boolean, val trouble: CastTrouble? = null, private val at: Long = 0, val length: Long = 0, private val said: Long = System.nanoTime()) {
    val position: Long get() = if (play == CastPlay.PLAYING) (at + (System.nanoTime() - said) / 1_000_000).let { if (length > 0) it.coerceAtMost(length) else it } else at
}

/** Plays on a Chromecast at home. Call it on [scope]'s own thread (the screen's). */
class Caster(private val scope: CoroutineScope, private val client: (String) -> OkHttpClient, private val lan: () -> InetAddress?, private val cache: File, private val log: (String) -> Unit = {}) {
    val devices: StateFlow<List<CastDevice>> get() = _devices
    private val _devices = MutableStateFlow(emptyList<CastDevice>())
    val now: StateFlow<CastNow?> get() = _now
    private val _now = MutableStateFlow<CastNow?>(null)

    private var link: CastLink? = null; private var server: CastServer? = null
    private var job: Job? = null; private var turn = 0

    /** Looks for Chromecasts until cancelled. What was found before stays in the list while it looks. */
    suspend fun look() { while (true) { val found = withContext(Dispatchers.IO) { val mine = coroutineContext[Job]
        runCatching { Mdns.find("_googlecast._tcp", lan(), 8_000, stop = { mine?.isActive == false }) { l -> _devices.value = (shown(l) + _devices.value).distinctBy { it.id } } }.onFailure { log("cast: looking: $it") }.getOrNull() }
        if (found != null) _devices.value = shown(found); delay(4_000) } }

    fun cast(d: CastDevice, item: CastItem) {
        val t = ++turn; val old = _now.value; val same = old?.device?.host == d.host && link != null
        old?.let(::told)
        _now.value = CastNow(d, item, CastPlay.LOADING, old?.takeIf { same }?.volume ?: 1f, old?.takeIf { same }?.muted ?: false, at = item.startMs, length = item.lengthMs)
        job?.cancel(); if (!same) { link?.close(); link = null }
        job = scope.launch {
            val here = withContext(Dispatchers.IO) { lan() } ?: return@launch fail(t, CastTrouble.AWAY)
            try {
                val s = withContext(Dispatchers.IO) { server?.takeIf { it.on(here) } ?: run { server?.close(); CastServer(client, here, File(cache, "cast"), log) } }; server = s
                if (!same) {
                    var l: CastLink? = null; l = CastLink(d.host, d.port) { e -> scope.launch { if (link === l) hear(e) } }; link = l
                    try { withContext(Dispatchers.IO) { l.open() } } catch (e: CancellationException) { throw e } catch (e: Exception) { log("cast: $e"); link = null; l.close(); return@launch fail(t, CastTrouble.AWAY) }
                }
                val r = withContext(Dispatchers.IO) { s.ready(item.source) }
                if (t == turn) link?.load(CastLoad(r.url, r.type, item.live, item.title, item.line, item.picture?.let { u -> s.picture(u, (item.source as? CastSource.Web)?.request?.vpnId.orEmpty()) }, if (item.live) 0 else item.startMs))
                delay(45_000); if (t == turn && _now.value?.play == CastPlay.LOADING) fail(t, CastTrouble.KIND)
            } catch (e: CancellationException) { throw e } catch (e: CantCast) { log("cast: ${e.message}"); fail(t, if (e.old) CastTrouble.KIND else CastTrouble.NOTHING) } catch (e: Exception) { log("cast: $e"); fail(t, CastTrouble.NOTHING) }
        }
    }
    private fun fail(t: Int, why: CastTrouble) { if (t == turn) { server?.stop(); _now.value = _now.value?.copy(play = CastPlay.FAILED, trouble = why) } }

    private fun hear(e: CastLink.Event) {
        val n = _now.value ?: return
        when (e) {
            is CastLink.Event.Volume -> _now.value = n.at(n.position).copy(volume = e.level, muted = e.muted)
            is CastLink.Event.Gone -> { log("cast: over${e.why?.let { ": $it" } ?: ""}"); told(n); link = null; job?.cancel(); server?.stop(); turn++; _now.value = if (e.why == null) null else n.copy(play = CastPlay.FAILED, trouble = CastTrouble.AWAY) }
            is CastLink.Event.Media -> when (e.play) {
                CastPlay.FAILED -> if (n.play != CastPlay.FAILED) { told(n); fail(turn, CastTrouble.KIND) }
                CastPlay.ENDED -> if (n.play != CastPlay.ENDED) { val end = n.length.takeIf { it > 0 } ?: e.length; n.item.moved(end, end); server?.stop(); _now.value = n.copy(play = CastPlay.ENDED).at(end); n.item.ended() }
                // While it loads it says 0.
                else -> { val next = n.copy(play = e.play, trouble = null, length = e.length.takeIf { it > 0 && !n.item.live } ?: n.length).at(if (e.play == CastPlay.LOADING) n.position else e.atMs); _now.value = next; if (e.play == CastPlay.PAUSED || System.nanoTime() - toldAt > 10_000_000_000L) told(next) }
            }
        }
    }
    private fun CastNow.at(ms: Long) = CastNow(device, item, play, volume, muted, trouble, ms, length)
    private var toldAt = 0L
    private fun told(n: CastNow) { toldAt = System.nanoTime(); if (!n.item.live && n.play in setOf(CastPlay.PLAYING, CastPlay.PAUSED)) n.item.moved(n.position, n.length) }

    fun toggle() { val n = _now.value ?: return; when (n.play) { CastPlay.PLAYING -> link?.pause(); CastPlay.PAUSED -> link?.play(); CastPlay.ENDED, CastPlay.FAILED -> cast(n.device, n.item); else -> Unit } }
    fun play(on: Boolean) { if (on != (_now.value?.play == CastPlay.PLAYING)) toggle() }
    fun seek(ms: Long) { val n = _now.value ?: return; if (n.item.live) return; val to = ms.coerceIn(0, if (n.length > 0) (n.length - 2_000).coerceAtLeast(0) else Long.MAX_VALUE); _now.value = n.at(to); link?.seek(to) }
    fun volume(level: Float) { val n = _now.value ?: return; _now.value = n.at(n.position).copy(volume = level.coerceIn(0f, 1f)); link?.volume(level) }
    fun stop() { _now.value?.let(::told); turn++; job?.cancel(); link?.close(); link = null; server?.let { s -> Thread { s.close() }.start() }; server = null; _now.value = null }

    companion object {
        /** Those with a screen: speakers say so themselves. */
        internal fun shown(l: List<AtHome>): List<CastDevice> = l.filter { a -> a.facts["ca"]?.toLongOrNull()?.let { it and 1L != 0L } ?: true }
            .map { CastDevice(it.facts["id"] ?: it.name, it.facts["fn"]?.ifBlank { null } ?: it.name, it.facts["md"].orEmpty(), it.host, it.port) }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
    }
}
