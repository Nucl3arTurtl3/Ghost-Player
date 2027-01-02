package org.imdtv.iptvtv.cast

import java.io.ByteArrayOutputStream

/**
 * Cuts a running MPEG-TS stream into the pieces HLS is made of, each beginning with the tables and a key picture (or, for radio, with a
 * sound packet). [piece] gets every whole piece: where in the stream it began, how long it lasts and what must come before its bytes.
 * [bytes] gets the stream's own packets for the piece that is open now, in order.
 */
internal class TsCutter(private val leastMs: Long = 4_000, private val mostMs: Long = 15_000, private val bytes: (ByteArray, Int, Int) -> Unit, private val piece: (Piece) -> Unit) {
    class Piece(val from: Long, val to: Long, val ms: Long, val tables: ByteArray)

    private val left = ByteArray(TS); private var kept = 0 // a packet cut by the end of a read
    private var at = 0L // the stream position of the next packet
    private var pmtPid = -1; private var pat = ByteArray(0); private var tables = ByteArray(0)
    private val pmt = ByteArrayOutputStream(); private val section = ByteArrayOutputStream(); private var needs = 0
    private var clockPid = -1; /** The picture's kind as the table has it, 0 = radio. */ var picture = -1; private set
    private var begun = -1L; private var begunAt = -1L; private var now = -1L; private var before = ByteArray(0)

    fun add(b: ByteArray, from: Int, n: Int) {
        var i = from; val end = from + n
        if (kept > 0) { val take = minOf(TS - kept, n); System.arraycopy(b, i, left, kept, take); kept += take; i += take; if (kept < TS) return; kept = 0; if (left[0] == SYNC) packet(left, 0) else at += TS }
        while (i < end) {
            if (b[i] != SYNC) { i++; at++; continue }
            if (i + TS > end) { System.arraycopy(b, i, left, 0, end - i); kept = end - i; return }
            packet(b, i); i += TS
        }
    }
    /** The stream is over: what is open is its last piece. */
    fun finish() { if (begun >= 0 && at > begun) close(maxOf(now - begunAt, 1)) ; begun = -1 }
    /** The stream broke off and another connection follows: nothing of the one before counts. */
    fun anew() { kept = 0; finish(); now = -1; begunAt = -1 }

    private fun close(ms: Long) = piece(Piece(begun, at, ms, before))

    private fun packet(b: ByteArray, i: Int) {
        val pid = (b[i + 1].toInt() and 0x1F shl 8) or (b[i + 2].toInt() and 255); val starts = b[i + 1].toInt() and 0x40 != 0
        val control = b[i + 3].toInt() shr 4 and 3; val extra = if (control and 2 != 0) b[i + 4].toInt() and 255 else -1
        val body = i + 5 + extra; val end = i + TS
        if (body <= end && control and 1 != 0) when (pid) {
            0 -> if (starts) { pat = b.copyOfRange(i, end); readPat(b, body, end) }
            pmtPid -> readPmt(b, i, body, end, starts)
            clockPid -> if (starts) {
                time(b, body, end)?.let { t -> if (begunAt >= 0 && t - begunAt !in -1_000..120_000) { now = t; if (begun >= 0) { close(mostMs.coerceAtMost(5_000)); open() } } else now = maxOf(t, now) }
                val open = now - begunAt
                if (picture == 0 || key(b, i, body, end, extra)) { if (begun < 0) open() else if (open >= leastMs) { close(open); open() } }
                else if (begun >= 0 && open >= mostMs) { close(open); open() }
            }
        }
        if (begun >= 0) bytes(b, i, TS)
        at += TS
    }
    private fun open() { begun = at; begunAt = now; before = pat + tables }

    private fun readPat(b: ByteArray, body: Int, end: Int) {
        var p = body + 1 + (b[body].toInt() and 255) + 8
        while (p + 4 <= end) {
            val program = (b[p].toInt() and 255 shl 8) or (b[p + 1].toInt() and 255); if (program == 0xFFFF) return
            if (program != 0) { pmtPid = (b[p + 2].toInt() and 0x1F shl 8) or (b[p + 3].toInt() and 255); return }
            p += 4
        }
    }
    private fun readPmt(b: ByteArray, i: Int, body: Int, end: Int, starts: Boolean) {
        if (starts) {
            pmt.reset(); section.reset(); if (body >= end) return
            val p = body + 1 + (b[body].toInt() and 255); if (p + 3 > end || b[p].toInt() != 2) return
            needs = 3 + ((b[p + 1].toInt() and 15 shl 8) or (b[p + 2].toInt() and 255)); section.write(b, p, end - p)
        } else { if (section.size() == 0) return; if (body < end) section.write(b, body, end - body) }
        pmt.write(b, i, TS); if (section.size() < needs) return
        val s = section.toByteArray(); section.reset(); if (needs < 16) return
        tables = pmt.toByteArray()
        var p = 12 + ((s[10].toInt() and 15 shl 8) or (s[11].toInt() and 255)); var sound = -1
        while (p + 5 <= needs - 4) {
            val kind = s[p].toInt() and 255; val pid = (s[p + 1].toInt() and 0x1F shl 8) or (s[p + 2].toInt() and 255)
            if (kind in PICTURE) { picture = kind; clockPid = pid; return }
            if (sound < 0 && kind in SOUND) sound = pid
            p += 5 + ((s[p + 3].toInt() and 15 shl 8) or (s[p + 4].toInt() and 255))
        }
        if (sound >= 0) { picture = 0; clockPid = sound }
    }
    /** The packet's own time, ms. */
    private fun time(b: ByteArray, p: Int, end: Int): Long? {
        if (p + 14 > end || b[p].toInt() != 0 || b[p + 1].toInt() != 0 || b[p + 2].toInt() != 1 || b[p + 7].toInt() and 0x80 == 0) return null
        fun v(k: Int) = (b[p + k].toLong() and 255)
        return ((v(9) shr 1 and 7 shl 30) or (v(10) shl 22) or (v(11) shr 1 shl 15) or (v(12) shl 7) or (v(13) shr 1)) / 90
    }
    private fun key(b: ByteArray, i: Int, body: Int, end: Int, extra: Int): Boolean {
        if (extra > 0 && b[i + 5].toInt() and 0x40 != 0) return true
        for (k in body until end - 3) if (b[k].toInt() == 0 && b[k + 1].toInt() == 0 && b[k + 2].toInt() == 1) {
            val v = b[k + 3].toInt() and 255
            if (when (picture) { 0x1B -> v and 0x1F == 7 && v < 0x80; 0x24 -> v shr 1 == 32; else -> v == 0xB3 }) return true
        }
        return false
    }

    companion object { const val TS = 188; private const val SYNC = 0x47.toByte(); private val PICTURE = setOf(0x01, 0x02, 0x1B, 0x24); private val SOUND = setOf(0x03, 0x04, 0x0F, 0x11, 0x81, 0x87)
        /** MPEG-2 pictures, which no Chromecast shows. */ val TOO_OLD = setOf(0x01, 0x02) }
}
