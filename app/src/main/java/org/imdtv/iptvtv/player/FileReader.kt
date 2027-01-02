package org.imdtv.iptvtv.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.MetadataRetriever
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.imdtv.iptvtv.data.source.FileInfo
import org.imdtv.iptvtv.data.source.Sound
import org.imdtv.iptvtv.data.source.StreamRequest

/** What a file says of itself: its beginning is read (now and then its end), nothing is played. One connection at a time, for playlists that allow one. */
@OptIn(UnstableApi::class)
internal suspend fun readFile(context: Context, http: OkHttpClient, req: StreamRequest): FileInfo = withTimeout(25_000) {
    val sources = OkHttpDataSource.Factory(http).setDefaultRequestProperties(req.headers)
    val size = runInterruptible(Dispatchers.IO) { sources.createDataSource().let { s -> try { s.open(DataSpec(Uri.parse(req.url))).takeIf { it != C.LENGTH_UNSET.toLong() && it > 0 } } finally { runCatching { s.close() } } } }
    val groups = MetadataRetriever.retrieveMetadata(DefaultMediaSourceFactory(context).setDataSourceFactory(sources), MediaItem.fromUri(req.url)).let { f ->
        suspendCancellableCoroutine { c -> c.invokeOnCancellation { f.cancel(true) }; f.addListener({ c.resumeWith(runCatching { f.get() }) }, Runnable::run) } }
    fileInfoOf((0 until groups.length).map { groups[it].getFormat(0) }, size)
}

@OptIn(UnstableApi::class)
internal fun fileInfoOf(tracks: List<Format>, size: Long?): FileInfo {
    fun of(type: Int) = tracks.filter { MimeTypes.getTrackType(it.sampleMimeType) == type }
    val v = of(C.TRACK_TYPE_VIDEO).firstOrNull()
    val range = when {
        v == null -> null
        v.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
        else -> when (v.colorInfo?.colorTransfer) { C.COLOR_TRANSFER_ST2084 -> "HDR10"; C.COLOR_TRANSFER_HLG -> "HLG"; else -> null }
    }
    return FileInfo(v?.width?.takeIf { it > 0 }, v?.height?.takeIf { it > 0 }, v?.frameRate?.takeIf { it > 0 }?.toDouble(),
        // Dolby Vision is a way of using H.265, which is what people know it by.
        v?.sampleMimeType?.let { if (it == MimeTypes.VIDEO_DOLBY_VISION) "hevc" else it }, range,
        of(C.TRACK_TYPE_AUDIO).map { Sound(it.sampleMimeType, it.channelCount.takeIf { n -> n > 0 }, it.language) }, of(C.TRACK_TYPE_TEXT).mapNotNull { it.language }, size)
}
