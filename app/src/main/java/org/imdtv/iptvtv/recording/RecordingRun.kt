package org.imdtv.iptvtv.recording

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.login
import org.imdtv.iptvtv.data.repo.ChannelMerge
import org.imdtv.iptvtv.data.source.streamRequest
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * One recording from start to its final row. [otherStreams]: another stream of this app was open at the start (a
 * refusal then means the provider allows no second one). Stopping = cancelling the caller; what was saved is kept.
 */
suspend fun runRecording(id: Long, db: AppDatabase, store: RecordingStore, capture: StreamCapture, shared: SharedCapture, otherStreams: () -> Boolean,
                         now: () -> Long = System::currentTimeMillis, resolve: suspend (String) -> String = { it },
                         catchUp: suspend (ProviderEntity, ChannelEntity, Long, Long) -> List<String> = { _, _, _, _ -> emptyList() }): RecStatus {
    val dao = db.recordingDao()
    val row = dao.get(id) ?: return RecStatus.FAILED
    suspend fun finish(status: RecStatus, reason: String?, location: String?, bytes: Long): RecStatus {
        Log.i(TAG, "recording $id ended: $status ${reason.orEmpty()}, $bytes bytes")
        // The row may have been deleted meanwhile; then there's nothing to write.
        dao.get(id)?.let { dao.update(it.copy(status = status, statusReason = reason, actualEnd = now(), location = location, bytes = bytes)) }
        return status
    }
    val ch = if (row.vodUrl != null) null else row.channelId?.let { db.channelDao().get(it) } ?: return finish(RecStatus.FAILED, "Channel no longer in the playlist", null, 0)
    val p = db.providerDao().get(ch?.providerId ?: row.providerId) ?: return finish(RecStatus.FAILED, "Channel no longer in the playlist", null, 0)
    // The capture copies bytes as they come: an encrypted stream would make an unplayable file.
    ch?.drmType?.let { return finish(RecStatus.FAILED, "This channel uses DRM ($it) and can't be recorded", null, 0) }
    // Already over (#103): saved from catch-up, as fast as the provider sends it, until its end.
    val past = row.scheduledEnd <= now()
    val links = if (row.vodUrl != null) listOf(try { resolve(row.vodUrl) } catch (e: java.io.IOException) { return finish(RecStatus.FAILED, "Failed — no stream link", row.location, row.bytes) })
    else if (past) catchUp(p, ch!!, row.scheduledStart, row.scheduledEnd).ifEmpty {
        return finish(RecStatus.FAILED, "Failed — no catch-up for this programme", null, 0)
    } else null
    // shortcut: a portal link is fetched once; if the capture has to reconnect after it expired, the recording ends as stream lost.
    val others = otherStreams()
    // Resuming an interrupted catch-up download: add to its file, from the byte it reached.
    val resume = past && row.location != null && row.bytes > 0 && row.storage == store.kind
    var from = 0L
    val (first, raw) = try {
        if (resume) row.location!! to store.append(row.location!!).let { (size, out) -> from = size; out } else store.create(recordingFileName(row.channelName, row.title, now(), ext = row.vodUrl?.let(::vodExt) ?: ".ts"))
    } catch (e: Exception) {
        Log.w(TAG, "can't create the recording file: $e")
        return finish(RecStatus.FAILED, "Failed — couldn't save to ${store.kind.label()}: ${e.message}", row.location.takeIf { resume }, if (resume) row.bytes else 0)
    }
    var location = first
    var before = 0L // bytes in the parts already closed
    var partStart = now(); var part = 1
    // Most USB drives (FAT32) take no file over 4 GB, about two hours of HD: it goes on in another, listed as a recording of its own.
    val out = Parts(raw) { written ->
        val old = location
        val size = store.size(old) ?: return@Parts null
        val (next, stream) = store.create(recordingFileName(row.channelName, row.title, now()))
        location = next
        runBlocking {
            val r = dao.get(id) ?: row
            dao.insert(row.copy(id = 0, title = "${row.title} (${part++})", status = RecStatus.DONE, actualStart = partStart, actualEnd = now(), programmeStart = null,
                ruleId = null, episodeKey = null, storage = store.kind, location = old, bytes = size))
            dao.update(r.copy(title = "${row.title} ($part)", actualStart = now(), location = next, bytes = 0))
        }
        partStart = now()
        runCatching { store.writeInfo(next, infoText(row)) }
        Log.i(TAG, "recording $id goes on in part $part")
        val more = (size - (written - before)).coerceAtLeast(0) // of the piece that didn't fit whole
        before = written + more
        stream to more.toInt()
    }
    fun bytes() = from + out.count - before
    dao.update(row.copy(status = RecStatus.RECORDING, actualStart = now(), storage = store.kind, location = location))
    Log.i(TAG, "recording $id started: channel ${ch?.id}, ${if (ch == null) "download" else if (past) "catch-up" else "until ${java.util.Date(row.scheduledEnd)}"}")
    // Details beside the file are extra: a recording never fails over them.
    if (!resume) runCatching { store.writeInfo(location, infoText(row)) }.onFailure { Log.w(TAG, "no info file: $it") }
    suspend fun done(status: RecStatus, reason: String?): RecStatus {
        runCatching { out.close() }
        if (bytes() == 0L) { runCatching { store.delete(location) }; return finish(status, reason, null, 0) }
        return finish(status, reason, location, bytes())
    }
    // A share's own free-space figure is often wrong (old Samba, pooled NAS such as Amahi/Greyhole report ~0): there the
    // server refusing a write (STATUS_DISK_FULL) is what stops a recording.
    val free: () -> Long? = if (store.kind == RecStorage.SMB) { { null } } else store::freeBytes
    return try {
        suspend fun run(url: String) = capture.capture(streamRequest(url, p.userAgent, p.login(), p.vpnId), out, Long.MAX_VALUE,
            free, wholeFile = true, from = from) { b -> runBlocking { dao.setBytes(id, from + b - before) } }
        var end = if (links != null) run(links[0]) else live(p, ch!!, db) { s ->
            val from2 = if (s.providerId == p.id) p else db.providerDao().get(s.providerId) ?: p
            shared.capture(s.id, out, row.scheduledEnd, free, { b -> runBlocking { dao.setBytes(id, b - before) } }) { streamRequest(resolve(s.streamUrl), from2.userAgent, from2.login(), from2.vpnId) }
        }
        // Catch-up's second link form, when the panel refuses the first (as the player does).
        if (end is CaptureEnd.Refused && links != null && links.size > 1) end = run(links[1])
        when (end) {
            CaptureEnd.Finished -> done(RecStatus.DONE, null)
            CaptureEnd.StreamLost -> done(RecStatus.STOPPED, STREAM_LOST)
            is CaptureEnd.Refused -> done(RecStatus.FAILED, if (others) "Failed — provider refused a second stream"
                else "Failed — the channel didn't start" + (end.code?.let { " (HTTP $it)" } ?: ""))
            CaptureEnd.StorageFull -> done(RecStatus.STOPPED, "Stopped — storage full")
            is CaptureEnd.WriteError -> done(RecStatus.STOPPED, "Stopped — ${end.message}")
            is CaptureEnd.Unsupported -> done(RecStatus.FAILED, "This channel can't be recorded (${end.why})")
            is CaptureEnd.NoLink -> done(RecStatus.FAILED, "Failed — ${end.message ?: "no stream link"}")
            CaptureEnd.CantResume -> done(RecStatus.STOPPED, CANT_RESUME)
        }
    } catch (e: CancellationException) {
        withContext(NonCancellable) {
            // Stopped at (or after) its end, e.g. handed over to the next programme on the channel: that's a finished one.
            val endedNormally = !past && (dao.get(id)?.scheduledEnd ?: Long.MAX_VALUE) <= now() + 1_000
            done(if (endedNormally) RecStatus.DONE else RecStatus.STOPPED, null)
        }
        throw e
    }
}

/**
 * Records [ch] with [take]: refused, its merged sources are tried too, as playing it does. A server still counting the connection
 * just closed (409, 5xx) is asked again for a while: before, one refusal in that moment lost the whole recording.
 * shortcut: only sources of the channel's own playlist, the connection limit was checked for that one.
 */
private suspend fun live(p: ProviderEntity, ch: ChannelEntity, db: AppDatabase, take: suspend (ChannelEntity) -> CaptureEnd): CaptureEnd {
    val sources = ChannelMerge.sources(db.channelDao(), ch).filter { it.providerId == p.id && it.drmType == null }
    val again = REFUSED_WAIT_MS.iterator()
    while (true) {
        var busy = false
        var end: CaptureEnd = CaptureEnd.Refused(null)
        for (s in sources) {
            end = take(s)
            if (end !is CaptureEnd.Refused && end !is CaptureEnd.NoLink) return end
            if (end is CaptureEnd.Refused && end.code.let { it == null || it == 409 || it >= 500 }) busy = true
            Log.i(TAG, "source ${s.id} didn't start: ${(end as? CaptureEnd.Refused)?.code}")
        }
        if (!busy || !again.hasNext()) return end
        delay(again.next())
    }
}

fun RecStorage.label() = when (this) { RecStorage.INTERNAL -> "internal storage"; RecStorage.USB -> "the USB drive"; RecStorage.SMB -> "the network share" }

/** Counts what is written. A drive that refuses a bigger file: [next] gets the bytes counted so far, and gives the file to go on in with
 *  how many of the refused piece's bytes the old one still took; null = it can't. */
private class Parts(out: OutputStream, private val next: (Long) -> Pair<OutputStream, Int>?) : FilterOutputStream(out) {
    var count = 0L
        private set
    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        try { out.write(b, off, len) } catch (e: IOException) {
            if (!e.message.orEmpty().let { "EFBIG" in it || "too large" in it }) throw e
            val (stream, taken) = next(count) ?: throw e
            runCatching { out.close() }
            out = stream
            out.write(b, off + taken, len - taken)
        }
        count += len
    }
}

private const val TAG = "IptvRecord"
private val REFUSED_WAIT_MS = longArrayOf(1_000, 3_000, 6_000, 10_000, 15_000)
const val CANT_RESUME = "Stopped — the provider can't resume this download"
const val STREAM_LOST = "Stopped — stream lost"
