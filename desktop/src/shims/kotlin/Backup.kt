package org.imdtv.iptvtv.data.backup

import kotlinx.serialization.Serializable

// The parts of the Android app's backup (data/backup/Backup.kt) that the computer app follows when it syncs; the rest of what comes is left alone.
class BackupException(message: String, val resId: Int? = null) : Exception(message)
fun backupFileName(date: java.time.LocalDate) = "iptv-backup-$date.json"
@Serializable data class Backup(val playlists: List<BPlaylist>)
@Serializable data class BPlaylist(val name: String, val type: String, val url: String, val epgSources: List<BEpgSource> = emptyList(), val categories: List<BCategory> = emptyList(), val favourites: List<BFavourite> = emptyList(),
    val vpn: String = "", val backupUrl: String = "", val enabled: Boolean = true, val hiddenChannels: List<String> = emptyList())
@Serializable data class BEpgSource(val url: String? = null)
@Serializable data class BCategory(val kind: String, val remoteId: String, val hidden: Boolean = false)
@Serializable data class BFavourite(val kind: String, val remoteId: String)
/** [remoteId] of the movie or series; [episode] the episode's ("" for a movie). */
@Serializable data class BProgress(val kind: String, val remoteId: String, val episode: String, val positionMs: Long, val durationMs: Long, val updatedAt: Long, val completed: Boolean)
