package org.imdtv.iptvtv.data.saved

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.AppContainer
import org.imdtv.iptvtv.data.backup.GoogleDrive
import org.imdtv.iptvtv.data.downloads.PickedStore
import org.imdtv.iptvtv.data.downloads.SavedFiles
import org.imdtv.iptvtv.data.downloads.downloadFileName
import org.imdtv.iptvtv.data.downloads.picked
import org.imdtv.iptvtv.data.downloads.stillPicked
import org.imdtv.iptvtv.recording.RecStatus
import org.imdtv.iptvtv.recording.RecordingStore
import org.imdtv.iptvtv.recording.SmbDataSource
import org.imdtv.iptvtv.recording.SmbStore
import org.imdtv.iptvtv.recording.fromCatchUp
import org.imdtv.iptvtv.recording.infoName
import org.imdtv.iptvtv.recording.infoText
import org.imdtv.iptvtv.recording.uniqueName
import java.io.File
import java.io.IOException

/** Reads a saved file wherever it is: this device, a drive, a picked folder, the network share or Google Drive. */
@OptIn(UnstableApi::class)
fun savedSource(location: String, context: Context, drive: () -> GoogleDrive?, smb: () -> org.imdtv.iptvtv.recording.SmbSettings): DataSource.Factory = when {
    location.startsWith(DriveFile.PREFIX) -> DataSource.Factory { DriveDataSource(drive()) }
    location.startsWith("smb://") -> DataSource.Factory { SmbDataSource(smb) }
    else -> DefaultDataSource.Factory(context)
}
fun savedUri(location: String): Uri = if (location.startsWith("/")) Uri.fromFile(File(location)) else Uri.parse(location)

/** [Tidy]'s work on this device's real files. */
@OptIn(UnstableApi::class)
class SavedPlaces(private val c: AppContainer, private val context: Context) : TidyWork {
    private val recordings = c.db.recordingDao()
    private val downloads = c.db.downloadDao()
    private val files = SavedFiles(context) { c.drive }

    override suspend fun list(): List<Saved> = withContext(Dispatchers.IO) {
        // A stopped catch-up recording may still be gone on with, at the end of its file.
        recordings.withStatus(RecStatus.DONE, RecStatus.STOPPED).filter { it.location != null && it.bytes > 0 && !(it.status == RecStatus.STOPPED && it.fromCatchUp) }.map { r ->
            val live = r.actualStart?.let { s -> r.actualEnd?.minus(s) }.takeIf { !r.fromCatchUp }
            Saved("r${r.id}", r.title, r.location!!, r.bytes, r.actualEnd ?: r.scheduledEnd, live)
        } + downloads.finished().map { Saved("d${it.id}", it.name, it.location!!, it.bytes, it.addedAt) }
    }.sortedBy { it.at }

    private suspend fun source(location: String): DataSource.Factory { val smb = c.smbSettings(c.settings.settings.first()); return savedSource(location, context, { c.drive }) { smb } }
    private suspend fun nameOf(s: Saved): String = DriveFile.of(s.location)?.name
        ?: (if (s.recording || s.location.startsWith("/")) s.location.substringAfterLast('/') else downloads.get(s.key.drop(1).toLong())?.let(::downloadFileName)) ?: "${s.key}.ts"

    override suspend fun toDrive(s: Saved, session: String?, keep: (String?) -> Unit, progress: (Int) -> Unit): String = up(s.location, nameOf(s), s.recording, session, keep, progress)

    private suspend fun up(from: String, name: String, recording: Boolean, session: String?, keep: (String?) -> Unit, progress: (Int) -> Unit): String = withContext(Dispatchers.IO) {
        val drive = c.drive ?: throw IOException("No Google Drive in this build")
        val factory = source(from); val uri = savedUri(from)
        var open: DataSource? = null; var at = 0L
        fun goTo(place: Long): Long { runCatching { open?.close() }; val d = factory.createDataSource(); open = d; at = place; return d.open(DataSpec(uri, place, C.LENGTH_UNSET.toLong())) }
        try {
            val size = goTo(0)
            if (size <= 0) throw IOException("An empty file")
            val id = drive.upload(if (recording) GoogleDrive.RECORDINGS else GoogleDrive.DOWNLOADS, name, size, session, keep, { place, buf ->
                if (place != at) goTo(place)
                var n = 0
                while (n < buf.size) { val got = open!!.read(buf, n, buf.size - n); if (got == C.RESULT_END_OF_INPUT) break; n += got }
                at += n; n
            }) { progress((it * 100 / size).toInt()) }
            // The old one goes after this: be sure it is all there.
            if (drive.sizeOf(id) != size) { runCatching { drive.deleteSync(id) }; keep(null); throw IOException("Google Drive has not all of it") }
            DriveFile(id, size, name).toString()
        } finally { runCatching { open?.close() } }
    }

    override suspend fun shrink(s: Saved, progress: (Int) -> Unit): String {
        val name = nameOf(s).substringBeforeLast('.') + ".mp4"
        val here = s.location.startsWith("/")
        val dir = if (here) File(s.location).parentFile!! else File(context.cacheDir, "shrink").apply { mkdirs() }
        val out = File(dir, "shrinking.tmp")
        val factory = source(s.location); val uri = savedUri(s.location)
        try {
            val size = withContext(Dispatchers.IO) { out.delete(); factory.createDataSource().let { d -> try { d.open(DataSpec(uri)) } finally { runCatching { d.close() } } } }
            if (dir.usableSpace < size + SPARE) throw IOException("Not enough room to make a smaller one")
            Shrinker(context) { factory }.shrink(uri, size, s.lasts, out, progress)
            return withContext(Dispatchers.IO) {
                if (here) File(dir, uniqueName(name) { File(dir, it).exists() }).let { f ->
                    if (!out.renameTo(f)) throw IOException("Couldn't be renamed")
                    if (s.recording) runCatching { File(infoName(s.location)).takeIf { it.exists() }?.copyTo(File(infoName(f.path)), overwrite = true) }
                    f.path
                } else if (s.inDrive) up(out.path, name, s.recording, null, {}) {}
                else store(s.location).let { st ->
                    val (to, stream) = st.create(name)
                    try { stream.use { o -> out.inputStream().use { it.copyTo(o, 1 shl 20) } } } catch (e: Exception) { runCatching { st.delete(to) }; throw e }
                    if (s.recording) recordings.get(s.key.drop(1).toLong())?.let { r -> runCatching { st.writeInfo(to, infoText(r)) } }
                    to
                }
            }
        } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { out.delete() } }
    }

    private suspend fun store(location: String): RecordingStore {
        val s = c.settings.settings.first()
        return if (location.startsWith("smb://")) SmbStore(c.smbSettings(s))
        else s.downloadTo?.takeIf { picked(it) && location.startsWith(it) && stillPicked(context, it) }?.let { PickedStore(context, Uri.parse(it)) } ?: throw CantShrink("its folder isn't the one in use")
    }

    override suspend fun moved(s: Saved, to: String): Boolean = withContext(Dispatchers.IO) {
        val bytes = DriveFile.of(to)?.size ?: files.length(to).takeIf { it > 0 } ?: s.bytes
        val id = s.key.drop(1).toLong()
        (if (s.recording) recordings.move(id, s.location, to, bytes) else downloads.move(id, s.location, to, bytes)) > 0
    }
    override suspend fun removeFile(location: String) { runCatching { withContext(Dispatchers.IO) { if (location.startsWith("smb://")) SmbStore(c.smbSettings(c.settings.settings.first())).delete(location) else { files.delete(location); if (location.startsWith("/")) File(infoName(location)).delete() } } } }
    override suspend fun delete(s: Saved) { val id = s.key.drop(1).toLong(); if (s.recording) c.recordings.delete(id, c::deleteRecordingFile) else c.downloads.delete(id) }

    override val canShrink get() = Shrinker.can
    override val signedIn get() = c.drive?.account?.value != null
    override fun busy() = c.recordings.running.value.isNotEmpty() || c.isPlaying()
    override fun playing() = c.playingNow()

    private companion object { const val SPARE = 500L shl 20 }
}
