package org.imdtv.iptvtv.recording

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val UNSAFE = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm")

private const val PART_MAX = 45

/** Cuts to at most [max] chars without leaving a lone high surrogate at the end. */
private fun cutSafe(s: String, max: Int): String {
    if (s.length <= max) return s
    val end = if (Character.isHighSurrogate(s[max - 1])) max - 1 else max
    return s.substring(0, end)
}

/** "‹channel› - ‹title› - ‹yyyy-mm-dd HHmm›.ts", safe on FAT/exFAT/NTFS/SMB. Built from names only, never a URL. Max 120 chars. */
/** The video files the app writes: recordings (.ts) and downloads, which keep the ending they had. */
internal val VIDEO_EXT = Regex("""\.(ts|mp4|mkv|avi|m4v|mov|webm)$""", RegexOption.IGNORE_CASE)

/** A download's file ending by its address; .ts when it doesn't say (the player goes by the content). */
fun vodExt(url: String): String = VIDEO_EXT.find(url.substringBefore('?'))?.value?.lowercase() ?: ".ts"

fun recordingFileName(channel: String, title: String, start: Long, zone: ZoneId = ZoneId.systemDefault(), ext: String = ".ts"): String {
    fun clean(s: String) = cutSafe(s.replace(UNSAFE, " ").replace(Regex("\\s+"), " ").trim(' ', '.'), PART_MAX).trim(' ', '.')
    val stamp = STAMP.format(Instant.ofEpochMilli(start).atZone(zone))
    return "${clean(channel).ifEmpty { "Channel" }} - ${clean(title).ifEmpty { "Recording" }} - $stamp$ext"
}

/** [name], or "‹name› (2).ts", "(3)"… — the first that doesn't [exists]. */
fun uniqueName(name: String, exists: (String) -> Boolean): String {
    if (!exists(name)) return name
    val ext = VIDEO_EXT.find(name)?.value.orEmpty()
    val stem = name.removeSuffix(ext)
    return generateSequence(2) { it + 1 }.map { "$stem ($it)$ext" }.first { !exists(it) }
}

private val NAME = Regex("""(.+?) - (.+) - (\d{4}-\d{2}-\d{2} \d{4})(?: \(\d+\))?\.(?:ts|mp4|mkv|avi|m4v|mov|webm)""")

/** #155: (channel, title, start) back from a [recordingFileName], or null for any other file. */
fun parseRecordingName(name: String, zone: ZoneId = ZoneId.systemDefault()): Triple<String, String, Long>? {
    val m = NAME.matchEntire(name) ?: return null
    val start = runCatching { java.time.LocalDateTime.parse(m.groupValues[3], STAMP).atZone(zone).toInstant().toEpochMilli() }.getOrNull() ?: return null
    return Triple(m.groupValues[1], m.groupValues[2], start)
}
