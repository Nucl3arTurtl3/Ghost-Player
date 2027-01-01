package org.imdtv.iptvtv.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException

/**
 * What a live MPEG-TS connection sent, from the newest key picture that has [keepMs] of stream after it: a player given [take] shows a picture at
 * once, where on a new connection it would wait for the next key picture. Until there is one, everything since the connection's start is kept,
 * which is what the player would have had anyway. Never more than [cap] bytes.
 */
internal class KeyStart(private val keepMs: Long, private val cap: Int, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private class Key(val at: Long, val pcr: Long, val arrived: Long)
    private var b = ByteArray(1 shl 16)
    private var from = 0 // kept: [from, to) of b
    private var to = 0
    private var base = 0L // the stream position of b[0]
    private var next = -1L // where the next packet starts; -1 = not known
    private var cut = false // the stream's start was let go: the tables have to be given again
    private val keys = ArrayDeque<Key>()
    private var pcr = -1L
    private var pmtPid = -1
    private var videoPid = -1
    private var pat = ByteArray(0)
    private val pmt = java.io.ByteArrayOutputStream()
    private var pmtNeeds = 0
    private var tables = ByteArray(0) // the last whole PMT
    private var taken = false

    /** A whole programme table listed no picture: radio, nothing to wait for. */
    var soundOnly = false; private set
    /** A key picture with enough after it is there. */
    val ready get() = keys.firstOrNull()?.let { age(it) >= keepMs } == true
    val size get() = to - from

    fun add(data: ByteArray, n: Int) {
        if (b.size - to < n) {
            val kept = to - from
            val into = if (b.size >= (kept + n) * 2) b else ByteArray(maxOf(b.size * 2, kept + n))
            System.arraycopy(b, from, into, 0, kept)
            b = into; base += from; from = 0; to = kept
        }
        System.arraycopy(data, 0, b, to, n); to += n
        if (taken) return
        if (next < 0) firstPacket(b, from, to).let { if (it < 0) return trim() else next = base + it }
        while (next + TS <= base + to) {
            val i = (next - base).toInt()
            if (b[i] != SYNC) { next = -1; firstPacket(b, i, to).let { if (it >= 0) next = base + it }; if (next < 0) break else continue }
            packet(i)
            next += TS
        }
        trim()
    }

    /** What to play from. What is [add]ed after this is only collected, for [rest]. */
    fun take(): ByteArray = ((if (cut) pat + tables else ByteArray(0)) + b.copyOfRange(from, to)).also { taken = true; from = 0; to = 0 }
    fun rest(): ByteArray = b.copyOfRange(from, to).also { from = 0; to = 0 }

    private fun age(k: Key): Long {
        val byStream = if (k.pcr >= 0 && pcr >= 0) (pcr - k.pcr) / 90 else -1
        return if (byStream in 0..MAX_GAP_MS) byStream else clock() - k.arrived // no clock in the stream, or it jumped
    }

    private fun trim() {
        while (keys.size > 1 && age(keys[1]) >= keepMs) keys.removeFirst()
        keys.firstOrNull()?.takeIf { age(it) >= keepMs }?.let(::dropTo)
        if (to - from <= cap) return
        // Too much to keep: from the newest key picture, or from nothing until the next one.
        val last = keys.lastOrNull()?.takeIf { base + to - it.at <= cap }
        keys.clear()
        if (last != null) { keys += last; dropTo(last) } else { base += to; from = 0; to = 0; cut = true; if (next < base) next = -1 }
    }
    private fun dropTo(k: Key) { val at = (k.at - base).toInt(); if (at > from) { from = at; cut = true } }

    private fun packet(i: Int) {
        val pid = pid(b, i)
        val starts = b[i + 1].toInt() and 0x40 != 0
        val control = b[i + 3].toInt() shr 4 and 3
        val adapted = control and 2 != 0
        val body = i + 4 + if (adapted) 1 + (b[i + 4].toInt() and 0xFF) else 0
        val end = i + TS
        when (pid) {
            0 -> if (starts && control and 1 != 0) { pat = b.copyOfRange(i, end); readPat(body, end) }
            pmtPid -> if (control and 1 != 0) collectPmt(i, body, end, starts)
            videoPid -> {
                pcr(b, i)?.let { pcr = it }
                if (starts && body < end && (adapted && b[i + 4].toInt() and 0xFF > 0 && b[i + 5].toInt() and 0x40 != 0 || opensPicture(body, end)))
                    keys += Key(base + i, pcr, clock())
            }
        }
    }

    private fun readPat(body: Int, end: Int) {
        var p = body + 1 + (b.getOrElse(body) { 0 }.toInt() and 0xFF) + 8 // pointer, then the section's head
        while (p + 4 <= end) {
            val program = (b[p].toInt() and 0xFF shl 8) or (b[p + 1].toInt() and 0xFF)
            if (program == 0xFFFF) return
            if (program != 0) { pmtPid = (b[p + 2].toInt() and 0x1F shl 8) or (b[p + 3].toInt() and 0xFF); return }
            p += 4
        }
    }

    private fun collectPmt(i: Int, body: Int, end: Int, starts: Boolean) {
        if (starts) {
            pmt.reset(); sections.reset()
            val p = body + 1 + (b.getOrElse(body) { 0 }.toInt() and 0xFF)
            if (p + 3 > end || b[p].toInt() != 2) return
            pmtNeeds = 3 + ((b[p + 1].toInt() and 0x0F shl 8) or (b[p + 2].toInt() and 0xFF))
            sections.write(b, p, end - p)
        } else { if (sections.size() == 0) return; if (body < end) sections.write(b, body, end - body) }
        pmt.write(b, i, TS)
        if (sections.size() < pmtNeeds) return
        tables = pmt.toByteArray()
        val s = sections.toByteArray(); sections.reset()
        if (pmtNeeds < 16) return
        var p = 12 + ((s[10].toInt() and 0x0F shl 8) or (s[11].toInt() and 0xFF))
        while (p + 5 <= pmtNeeds - 4) {
            if (s[p].toInt() and 0xFF in PICTURE) { videoPid = (s[p + 1].toInt() and 0x1F shl 8) or (s[p + 2].toInt() and 0xFF); codec = s[p].toInt() and 0xFF; soundOnly = false; return }
            p += 5 + ((s[p + 3].toInt() and 0x0F shl 8) or (s[p + 4].toInt() and 0xFF))
        }
        if (videoPid < 0) soundOnly = true
    }
    private val sections = java.io.ByteArrayOutputStream()
    private var codec = 0

    /** Streams that don't mark their key pictures: what only comes before one (H.264 SPS, HEVC VPS, MPEG-2 sequence header). */
    private fun opensPicture(body: Int, end: Int): Boolean {
        for (k in body until end - 3) if (b[k].toInt() == 0 && b[k + 1].toInt() == 0 && b[k + 2].toInt() == 1) {
            val v = b[k + 3].toInt() and 0xFF
            if (when (codec) { 0x1B -> v and 0x1F == 7 && v < 0x80; 0x24 -> v shr 1 == 32; else -> v == 0xB3 }) return true
        }
        return false
    }

    private companion object { const val TS = 188; const val MAX_GAP_MS = 60_000L; val PICTURE = setOf(0x01, 0x02, 0x1B, 0x24) }
}

/** A live .ts connection opened before its channel is asked for (Get the Next Channel Ready), and kept at its newest key picture until it is. */
@OptIn(UnstableApi::class)
internal class ReadyStream(private val source: DataSource, private val spec: DataSpec, keepMs: Long, cap: Int, /** It didn't open, ended or broke off by itself. */ private val onFail: (Exception?) -> Unit) {
    private val kept = KeyStart(keepMs, cap)
    private val lock = Object()
    private var opened = false
    private var over = false
    private var claimed = false
    private var failed = false
    @Volatile private var closed = false
    private val thread = Thread(::run, "next-channel").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1; start() }

    val ready get() = synchronized(lock) { !failed && kept.ready }
    val bytes get() = synchronized(lock) { kept.size }

    private fun run() {
        var error: Exception? = null
        try {
            source.open(spec)
            synchronized(lock) { opened = true; lock.notifyAll() }
            val part = ByteArray(32 * 1024)
            while (!closed && synchronized(lock) { !claimed }) {
                val n = source.read(part, 0, part.size)
                if (n == C.RESULT_END_OF_INPUT) break
                synchronized(lock) { kept.add(part, n) }
            }
        } catch (e: Exception) { error = e }
        val bad = synchronized(lock) { over = true; failed = !claimed; lock.notifyAll(); failed && !closed }
        if (failed) runCatching { source.close() }
        if (bad) onFail(error)
    }

    /** The bytes to play first, [read] goes on from there; null = it can't be used, and is closed. Waits for a connection still being made. */
    fun take(): ByteArray? = interruptible {
        synchronized(lock) {
            while (!opened && !over && !closed) lock.wait()
            if (over || closed) return@interruptible null
            claimed = true
            kept.take()
        }
    }

    private var left: ByteArray? = null
    private var leftAt = 0
    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val rest = left ?: interruptible { thread.join(); kept.rest() }.also { left = it } // its last read was under way when the stream was taken
        if (leftAt < rest.size) return minOf(length, rest.size - leftAt).also { System.arraycopy(rest, leftAt, buffer, offset, it); leftAt += it }
        return source.read(buffer, offset, length)
    }

    fun uri(): Uri? = source.uri
    fun headers(): Map<String, List<String>> = source.responseHeaders
    /** From any thread, also in the middle of a read. May wait for the connection to close. */
    fun close() { closed = true; synchronized(lock) { lock.notifyAll() }; runCatching { source.close() } }

    private fun <T> interruptible(f: () -> T): T = try { f() } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
}

/** Plays [ready], the first time it is opened; after that, or when it can't be used, [usual]. */
@OptIn(UnstableApi::class)
internal class FromReady(private val ready: ReadyStream, private val usual: DataSource) : DataSource {
    private var tried = false
    @Volatile private var using = false
    @Volatile private var closed = false
    private var first = ByteArray(0)
    private var at = 0

    override fun open(dataSpec: DataSpec): Long {
        if (!tried) {
            tried = true
            ready.take()?.let { first = it; at = 0; using = true; android.util.Log.i(LiveTsDataSource.TAG, "the next channel was ready: ${it.size} bytes"); return C.LENGTH_UNSET.toLong() }
            ready.close()
            if (closed) throw IOException("closed")
        }
        return usual.open(dataSpec)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!using) return usual.read(buffer, offset, length)
        if (at < first.size) return minOf(length, first.size - at).also { System.arraycopy(first, at, buffer, offset, it); at += it; if (at == first.size) { first = ByteArray(0); at = 0 } }
        return ready.read(buffer, offset, length)
    }
    override fun close() { closed = true; if (using || !tried) { using = false; ready.close() }; usual.close() }
    override fun getUri(): Uri? = if (using) ready.uri() else usual.uri
    override fun getResponseHeaders(): Map<String, List<String>> = if (using) ready.headers() else usual.responseHeaders
    override fun addTransferListener(transferListener: TransferListener) = usual.addTransferListener(transferListener)
}
