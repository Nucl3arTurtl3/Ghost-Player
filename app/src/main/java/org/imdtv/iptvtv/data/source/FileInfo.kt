package org.imdtv.iptvtv.data.source

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One sound track. [codec]: ffprobe's name of it, or a MIME type's. */
@kotlinx.serialization.Serializable
data class Sound(val codec: String?, val channels: Int?, val language: String?)

/** What a movie's or episode's file is made of, for its File Info page. Null or empty = not known: left out there, never guessed. Shared with the computer app. */
@kotlinx.serialization.Serializable
data class FileInfo(
    val width: Int? = null, val height: Int? = null, val fps: Double? = null, val video: String? = null,
    /** "Dolby Vision", "HDR10" or "HLG"; "" = known to be none. */ val range: String? = null,
    val sounds: List<Sound> = emptyList(), val subtitles: List<String> = emptyList(),
    val bytes: Long? = null, /** Bits a second, all of it together. */ val bitrate: Long? = null, val seconds: Int? = null, /** "mkv" */ val container: String? = null,
) {
    /** What the page is for is there: no need to read the file itself. */
    val enough: Boolean get() = width != null && video != null && sounds.isNotEmpty()
    /** With [o]'s values where this one has none. */
    fun or(o: FileInfo?) = if (o == null) this else FileInfo(width ?: o.width, height ?: o.height, fps ?: o.fps, video ?: o.video, range ?: o.range, sounds.ifEmpty { o.sounds }, subtitles.ifEmpty { o.subtitles },
        bytes ?: o.bytes, bitrate ?: o.bitrate, seconds ?: o.seconds, container ?: o.container)
}

/** The page's lines, in this order. */
enum class FileLine { RESOLUTION, HDR, FRAMES, VIDEO, SOUND, SUBTITLES, SIZE, LENGTH, BITRATE, TYPE }

fun FileInfo.lines(locale: Locale = Locale.getDefault()): List<Pair<FileLine, String>> {
    fun n(v: Double, digits: Int = 1) = "%.${digits}f".format(locale, v)
    val rate = bitrate?.takeIf { it > 0 } ?: seconds?.takeIf { it > 0 }?.let { s -> bytes?.let { it * 8 / s } }
    return listOfNotNull(
        height?.let { h -> FileLine.RESOLUTION to (width?.let { "$it × $h  (${sizeName(it, h)})" } ?: sizeName(0, h)) },
        range?.takeIf { it.isNotEmpty() }?.let { FileLine.HDR to it },
        fps?.takeIf { it in 5.0..300.0 }?.let { f -> FileLine.FRAMES to (if (abs(f - f.roundToInt()) < 0.005) "${f.roundToInt()} fps" else "${n(f, 2)} fps") },
        video?.let { FileLine.VIDEO to codecName(it) },
        sounds.map { s -> listOfNotNull(languageName(s.language, locale), s.codec?.let(::codecName), s.channels?.let(::channelsName)).joinToString(", ") }.filter { it.isNotEmpty() }.distinct().takeIf { it.isNotEmpty() }?.let { FileLine.SOUND to it.joinToString("\n") },
        subtitles.mapNotNull { languageName(it, locale) }.distinct().takeIf { it.isNotEmpty() }?.let { FileLine.SUBTITLES to it.joinToString(", ") },
        bytes?.takeIf { it > 0 }?.let { b -> FileLine.SIZE to if (b >= 1_000_000_000) "${n(b / 1e9)} GB" else "${n(b / 1e6, 0)} MB" },
        seconds?.takeIf { it > 0 }?.let { s -> FileLine.LENGTH to if (s >= 3600) "%d:%02d:%02d".format(locale, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(locale, s / 60, s % 60) },
        rate?.takeIf { it > 0 }?.let { FileLine.BITRATE to if (it < 1_000_000) "${it / 1000} kbps" else "${n(it / 1e6)} Mbps" },
        container?.takeIf { it.isNotBlank() }?.let { FileLine.TYPE to it.uppercase(Locale.ROOT) },
    )
}

/** The few that matter most, for the row above Play: "4K", "HDR10", "H.265", "5.1", "8.4 GB". [length]: the time too, where the page doesn't show it already. */
fun FileInfo.short(length: Boolean = false, locale: Locale = Locale.getDefault()): List<String> {
    val all = lines(locale).toMap(); val best = sounds.maxByOrNull { it.channels ?: 0 }
    return listOfNotNull(
        height?.let { sizeName(width ?: 0, it) }, all[FileLine.HDR], fps?.takeIf { it > 31 && it < 300 }?.let { "${it.roundToInt()} fps" }, video?.let { codecName(it).substringBefore(" (") },
        if (sounds.any { it.codec?.endsWith("eac3-joc") == true }) "Dolby Atmos" else best?.channels?.let(::channelsName), all[FileLine.SIZE], if (length) all[FileLine.LENGTH] else null)
}

/** As it is sold: a wide film of 1920×800 is 1080p. */
internal fun sizeName(w: Int, h: Int): String { val lines = maxOf(h, w * 9 / 16); return when { lines >= 4000 -> "8K"; lines >= 1900 -> "4K"; lines >= 1350 -> "1440p"; lines >= 1000 -> "1080p"; lines >= 680 -> "720p"; else -> "SD" } }

internal fun codecName(c: String): String = c.trim().lowercase(Locale.ROOT).substringAfter('/').removePrefix("x-").let { when (it) {
    "hevc", "h265", "hvc1", "hev1" -> "H.265 (HEVC)"; "h264", "avc", "avc1" -> "H.264 (AVC)"; "av1", "av01" -> "AV1"; "vp9", "vp90", "vnd.on2.vp9" -> "VP9"; "vp8", "vp80", "vnd.on2.vp8" -> "VP8"; "dolby-vision" -> "Dolby Vision"
    "mpeg4", "mp4v-es", "mp4v", "xvid", "divx" -> "MPEG-4"; "mpeg2video", "mpeg2", "mpgv", "mp2v" -> "MPEG-2"; "vc1", "wvc1" -> "VC-1"
    "aac", "mp4a", "mp4a-latm" -> "AAC"; "ac3", "ac-3", "a52" -> "Dolby Digital"; "eac3" -> "Dolby Digital Plus"; "eac3-joc" -> "Dolby Atmos"; "truehd", "true-hd", "trhd", "mlp" -> "Dolby TrueHD"
    "dts", "dca", "dtsc", "vnd.dts" -> "DTS"; "vnd.dts.hd" -> "DTS-HD"; "mp3", "mpeg", "mpga" -> "MP3"; "mp2", "mpeg-l2" -> "MP2"; "flac" -> "FLAC"; "opus" -> "Opus"; "vorbis" -> "Vorbis"
    else -> if (it.startsWith("pcm") || it == "raw") "PCM" else it.uppercase(Locale.ROOT)
} }
internal fun channelsName(n: Int): String? = when (n) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 7 -> "6.1"; 8 -> "7.1"; in 3..64 -> "$n ch"; else -> null }

/** Files may use the library codes, which Java doesn't know. */
private val LIBRARY = mapOf("fre" to "fr", "ger" to "de", "dut" to "nl", "cze" to "cs", "gre" to "el", "rum" to "ro", "chi" to "zh", "alb" to "sq", "per" to "fa", "slo" to "sk", "ice" to "is", "arm" to "hy", "baq" to "eu", "bur" to "my", "geo" to "ka", "mac" to "mk", "may" to "ms", "wel" to "cy")
private val THREE by lazy { Locale.getISOLanguages().associateBy { runCatching { Locale(it).isO3Language }.getOrDefault("") } + LIBRARY }
internal fun languageName(code: String?, locale: Locale): String? {
    val c = code?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.takeIf { it.isNotEmpty() && it !in setOf("und", "mis", "mul", "zxx", "unknown") } ?: return null
    return Locale(THREE[c] ?: c).getDisplayLanguage(locale).ifEmpty { c }.replaceFirstChar { it.uppercase(locale) }
}

/** ffprobe's answer as Xtream panels put it in a title's `info`: `video`, `audio`, `bitrate` in kilobits. Null = nothing of it there. */
internal fun fileInfo(info: JsonObject?, container: String?): FileInfo? {
    if (info == null) return null
    fun JsonObject?.text(k: String) = this?.get(k)?.let(::lenientText)?.trim()?.takeIf { it.isNotEmpty() && it != "N/A" }
    fun JsonObject?.int(k: String) = text(k)?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
    fun one(e: JsonElement?): JsonObject? = e as? JsonObject ?: (e as? JsonArray)?.firstOrNull() as? JsonObject
    val v = one(info["video"])?.takeIf { it.text("codec_name") !in setOf("mjpeg", "png", "bmp") } // a poster inside the file
    val sounds = ((info["audio"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: listOfNotNull(info["audio"] as? JsonObject))
        .mapNotNull { a -> a.text("codec_name")?.let { Sound(it, a.int("channels"), (a["tags"] as? JsonObject).text("language")) } }
    val range = v?.let {
        val dolby = it.text("codec_tag_string")?.lowercase() in setOf("dvh1", "dvhe", "dav1") || (it["side_data_list"] as? JsonArray).orEmpty().any { s -> (s as? JsonObject).text("side_data_type")?.contains("DOVI") == true }
        if (dolby) "Dolby Vision" else when (it.text("color_transfer")) { "smpte2084" -> "HDR10"; "arib-std-b67" -> "HLG"; null -> null; else -> "" } }
    val rate = listOf("avg_frame_rate", "r_frame_rate").firstNotNullOfOrNull { k -> v.text(k)?.split('/')?.mapNotNull { it.toDoubleOrNull() }?.let { p -> if (p.size == 2) (p[0] / p[1]) else p.singleOrNull() }?.takeIf { it in 5.0..300.0 } }
    if (v.int("width") == null && v.int("height") == null && sounds.isEmpty()) return null
    return FileInfo(v.int("width"), v.int("height"), rate, v.text("codec_name"), range, sounds, bitrate = info.int("bitrate")?.let { it * 1000L }, seconds = info.int("duration_secs"), container = container)
}
