package org.imdtv.iptvtv.data.saved

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExoPlayerAssetLoader
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.abs

/** This file can't be made smaller here; trying again gives the same. */
class CantShrink(why: String) : Exception(why)

/** Makes a video about half as big, as HEVC, with the device's own encoder. Picture and first sound track; subtitles inside the file are left out. */
@OptIn(UnstableApi::class)
class Shrinker(private val context: Context, private val sources: () -> DataSource.Factory) {
    /** Writes the small one to [out] and checks it: as long as the old one, HEVC, and clearly smaller. [lasts]: how long it should be, if the file doesn't say. */
    suspend fun shrink(uri: Uri, size: Long, lasts: Long?, out: File, progress: (Int) -> Unit) {
        val length = withContext(Dispatchers.IO) { lengthOf(uri, size) } ?: lasts ?: throw CantShrink("no length")
        if (length < 60_000) throw CantShrink("short")
        val rate = size * 8000 / length
        if (rate < LOWEST * 3 / 2) throw CantShrink("small already")
        val done = CompletableDeferred<ExportResult>()
        withContext(Dispatchers.Main) {
            val t = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H265)
                .setEncoderFactory(DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate((rate / 2).coerceIn(LOWEST, HIGHEST).toInt()).build()).build())
                .setAssetLoaderFactory(ExoPlayerAssetLoader.Factory(context, DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT, ProgressiveMediaSource.Factory(sources())))
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.complete(exportResult) }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) { done.completeExceptionally(exportException) }
                }).build()
            try {
                t.start(MediaItem.fromUri(uri), out.path)
                coroutineScope {
                    val say = launch { val h = ProgressHolder(); while (true) { if (t.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) progress(h.progress); delay(1_000) } }
                    try { done.await() } finally { say.cancel() }
                }
            } catch (e: ExportException) {
                if (e.errorCode in 2000..2999) throw IOException(e) // reading it: the network, a drive pulled out
                throw CantShrink(e.errorCodeName)
            } finally { if (!done.isCompleted || done.isCancelled) t.cancel() }
        }
        withContext(Dispatchers.IO) { check(out, size, length) }
    }

    private fun check(out: File, size: Long, length: Long) {
        val r = MediaMetadataRetriever(); val x = android.media.MediaExtractor()
        try {
            r.setDataSource(out.path); x.setDataSource(out.path)
            val got = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: throw CantShrink("no length after")
            if (!sound(size, out.length(), length, got)) throw CantShrink("$got of $length ms, ${out.length()} of $size bytes")
            if ((0 until x.trackCount).none { x.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME) == MimeTypes.VIDEO_H265 }) throw CantShrink("no HEVC in it")
        } catch (e: IOException) { throw CantShrink("$e") } catch (e: RuntimeException) { throw CantShrink("$e") } finally { runCatching { r.release() }; x.release() }
    }

    private fun lengthOf(uri: Uri, size: Long): Long? {
        val m = MediaMetadataRetriever()
        return try { m.setDataSource(Pages(sources(), uri, size)); m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 } }
            catch (e: Exception) { null } finally { runCatching { m.release() } }
    }

    companion object {
        private const val LOWEST = 800_000L
        private const val HIGHEST = 12_000_000L

        /** Good enough to take the old file's place: at most 2% (and 10 s) off its length, and at least a tenth smaller. */
        internal fun sound(size: Long, now: Long, length: Long, got: Long) = now in 1..size * 9 / 10 && abs(got - length) <= maxOf(10_000, length / 50)

        /** The device has an encoder for HEVC in its chip. Without one it would take days. */
        val can: Boolean by lazy { runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { it.isEncoder && MimeTypes.VIDEO_H265 in it.supportedTypes && it.inChip() } }.getOrDefault(false) }
        private fun MediaCodecInfo.inChip() = if (Build.VERSION.SDK_INT >= 29) isHardwareAccelerated else !name.startsWith("OMX.google.") && !name.startsWith("c2.android.")
    }
}

/** Any of the app's files for Android's own reader. */
@OptIn(UnstableApi::class)
private class Pages(private val factory: DataSource.Factory, private val uri: Uri, private val size: Long) : MediaDataSource() {
    private var open: DataSource? = null
    private var at = -1L
    override fun getSize() = size
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (position >= size) return -1
        if (position != at) { close(); open = factory.createDataSource().also { it.open(DataSpec(uri, position, C.LENGTH_UNSET.toLong())) }; at = position }
        val n = open!!.read(buffer, offset, length)
        if (n > 0) at += n
        return if (n == C.RESULT_END_OF_INPUT) -1 else n
    }
    override fun close() { runCatching { open?.close() }; open = null; at = -1 }
}
