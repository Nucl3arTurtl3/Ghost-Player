package tv.ghostcable.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.imdtv.iptvtv.data.model.Category
import org.imdtv.iptvtv.data.model.Channel
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.Movie
import org.imdtv.iptvtv.data.model.Series
import org.imdtv.iptvtv.data.source.Drm
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

val WINDOWS = System.getProperty("os.name").startsWith("Windows")
val SYSTEM = if (WINDOWS) "Windows" else "Linux"

/** Settings, saved playlists and the log. */
val dataDir: File by lazy {
    val base = System.getenv("GHOST_DATA") ?: if (WINDOWS) System.getenv("APPDATA") + "\\Ghost Cable TV" else (System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: (System.getProperty("user.home") + "/.local/share")) + "/ghost-cable-tv"
    File(base).apply { mkdirs() }
}

/** Kept for support, in the data folder: never a login (the shared code leaves them out, and links are written by [safeUrl]). */
private val logFile by lazy { File(dataDir, "log.txt").apply { if (length() > 500_000) delete() } }
@Synchronized fun log(line: String) { runCatching { logFile.appendText("${java.time.LocalDateTime.now().withNano(0)} $line\n") } }
fun safeUrl(url: String): String = runCatching { java.net.URI(url).let { "${it.scheme}://${it.host}:${it.port}" } }.getOrDefault("(link)")

/**
 * Logins at rest. Windows encrypts them for this Windows user only. On Linux they are encrypted with a key in a file only this user can
 * read: a copied settings file gives nothing away, but a program running as this user could open both.
 */
object Vault {
    private val random = java.security.SecureRandom()
    private val key by lazy {
        val f = File(dataDir, "key")
        if (!f.exists()) {
            val mine = java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))
            Files.createFile(f.toPath(), mine); f.writeBytes(ByteArray(32).also(random::nextBytes))
        }
        javax.crypto.spec.SecretKeySpec(f.readBytes(), "AES")
    }
    private fun aes(mode: Int, iv: ByteArray) = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, javax.crypto.spec.GCMParameterSpec(128, iv)) }

    fun lock(s: String): String {
        if (s.isEmpty()) return ""
        val e = Base64.getEncoder()
        if (WINDOWS) return "win:" + e.encodeToString(com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(s.toByteArray()))
        val iv = ByteArray(12).also(random::nextBytes)
        return "aes:" + e.encodeToString(iv + aes(javax.crypto.Cipher.ENCRYPT_MODE, iv).doFinal(s.toByteArray()))
    }
    /** Empty when it can't be opened (another user or computer): the login is then asked for again. */
    fun open(s: String): String = runCatching {
        val bytes = Base64.getDecoder().decode(s.substringAfter(':'))
        String(if (s.startsWith("win:")) com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(bytes)
            else aes(javax.crypto.Cipher.DECRYPT_MODE, bytes.copyOf(12)).doFinal(bytes, 12, bytes.size - 12))
    }.getOrDefault("")
}

enum class PlaylistType { XTREAM, M3U }

/** [url], [user] and [password] are kept through [Vault]: an M3U link often holds the login. */
@Serializable data class SavedPlaylist(val id: String, val name: String, val type: PlaylistType, val url: String, val user: String = "", val password: String = "", val epgUrl: String = "", val backup: String = "", val vpn: String = "") {
    fun opened() = Playlist(id, name, type, Vault.open(url), Vault.open(user), Vault.open(password), Vault.open(epgUrl), Vault.open(backup), vpn)
}
data class Playlist(val id: String, val name: String, val type: PlaylistType, val url: String, val user: String, val password: String, val epgUrl: String, /** Another address for the same login, asked when the first doesn't answer. */ val backup: String = "",
                    /** The [org.imdtv.iptvtv.data.vpn.Vpn] everything of this playlist goes through; "" = none. */ val vpn: String = "") {
    fun saved() = SavedPlaylist(id, name, type, Vault.lock(url), Vault.lock(user), Vault.lock(password), Vault.lock(epgUrl), Vault.lock(backup), vpn)
}

/** Where a film or episode was left, by "<playlist>/<kind>/<id>". */
@Serializable data class Place(val at: Long, val length: Long, val seen: Long, /** The TV show an episode is of. */ val show: String? = null)
/** The sound and subtitles picked for a film, show or channel, by name; [off] = subtitles turned off. */
@Serializable data class Tracks(val audio: String? = null, val subtitle: String? = null, val off: Boolean = false)

@Serializable data class Config(
    val playlists: List<SavedPlaylist> = emptyList(), val active: String? = null,
    val favourites: Set<String> = emptySet(), val places: Map<String, Place> = emptyMap(),
    val volume: Int = 100, val hls: Boolean = false, val askQuality: Boolean = true, val hardware: Boolean = true,
    val lastChannel: Map<String, String> = emptyMap(),
    val recordings: List<Recording> = emptyList(), /** Null = "Ghost Cable TV" in the user's Videos. */ val recordTo: String? = null,
    /** SportsHub, in the Android app's own keys: the sport shown, followed competitions and favourite teams. [sportsDbKey] through [Vault]. */
    val sport: String = "soccer", val leagues: Set<String> = emptySet(), val teams: Set<String> = emptySet(), val sportsDbKey: String = "",
    /** How servers are looked up: a [org.imdtv.iptvtv.data.settings.DnsChoice]. */ val dns: String = "AUTO",
    /** Quality seen, by "<playlist>/<kind>/<id>": 4K, FHD, HD, SD, OFF or BLACK. */ val marks: Map<String, String> = emptyMap(), val showMarks: Boolean = true,
    val tracks: Map<String, Tracks> = emptyMap(), val upNext: Boolean = true, val keepPicture: Boolean = true,
    /** Channel names on Live TV and in the guide: times their size, and on two lines. */ val nameSize: Float = 1f, val twoLineNames: Boolean = false,
    /** The app's own time zone; "" = the computer's. */ val timeZone: String = "",
    /** Recordings this many days old are deleted; 0 = never. Begins a day after it was chosen ([deleteOldFrom]), so a slip loses nothing. */
    val deleteOldAfter: Int = 0, val deleteOldFrom: Long = 0,
    /** A [org.imdtv.iptvtv.data.addons.SkipMode]. */ val skipIntro: String = "BUTTON", /** Through [Vault]. */ val tmdbKey: String = "",
    /** Live TV without these: "<playlist>/cat/<id>" and "<playlist>/live/<id>". */ val hidden: Set<String> = emptySet(),
    /** Multi-Watch: the channels it last had, by playlist, and whether one picture is large. */ val multi: Map<String, List<String>> = emptyMap(), val multiLarge: Boolean = false,
    /** Empty = profiles were never used. What the one in use has of its own is in the fields above; the others' is kept in theirs. */
    /** Recordings this many days old are made smaller; 0 = never. Begins a day after it was chosen, as with deleting. */ val shrinkAfter: Int = 0, val shrinkFrom: Long = 0,
    /** Finished recordings go to the user's Google Drive. */ val toDrive: Boolean = false, /** Files there is no more use for, that something still had open. */ val leftovers: Set<String> = emptySet(),
    /** Quiet voices louder. */ val night: Boolean = false, /** The phone as the remote, and the secret word in its address, through [Vault]. */ val remote: Boolean = false, val remoteWord: String = "",
    val profiles: List<Profile> = emptyList(), val profile: String = "", val askProfile: Boolean = true,
)

/** Writes beside the file and swaps, so a crash half-way keeps the old one. */
fun writeSafely(file: File, write: (File) -> Unit) {
    val tmp = File(file.path + ".tmp"); file.parentFile.mkdirs(); write(tmp)
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
}

class ConfigFile(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    fun read(): Config = if (!file.exists()) Config() else runCatching { json.decodeFromString<Config>(file.readText()) }.getOrElse {
        log("Settings unreadable, kept as config.bad.json: $it"); file.copyTo(File(file.parentFile, "config.bad.json"), true); Config()
    }
    @Synchronized fun write(c: Config) = writeSafely(file) { it.writeText(json.encodeToString(c)) }
}

/** Everything a playlist holds, as last loaded. */
class Catalogue(val liveCategories: List<Category>, val channels: List<Channel>, val movieCategories: List<Category>, val movies: List<Movie>,
                val seriesCategories: List<Category>, val series: List<Series>, val epgUrls: List<String>, val loadedAt: Long)

/** The catalogue on disk, so the app opens at once. Holds no Xtream login (its links have placeholders), but an M3U's links are what they are. */
object CatalogueFile {
    private const val VERSION = 3
    private fun DataOutputStream.s(v: String?) { if (v == null) writeInt(-1) else v.toByteArray().let { writeInt(it.size); write(it) } }
    private fun DataInputStream.s(): String? { val n = readInt(); return if (n < 0) null else String(ByteArray(n).also { readFully(it) }) }
    private fun DataInputStream.n() = s().orEmpty()
    private fun <T> DataOutputStream.list(l: List<T>, w: DataOutputStream.(T) -> Unit) { writeInt(l.size); l.forEach { w(it) } }
    private fun <T> DataInputStream.list(r: DataInputStream.() -> T): List<T> { val n = readInt(); return ArrayList<T>(n).also { l -> repeat(n) { l += r() } } }
    private fun DataOutputStream.cats(l: List<Category>) = list(l) { s(it.remoteId); s(it.name) }
    private fun DataInputStream.cats(k: Kind) = list { Category(n(), n(), k) }

    fun write(file: File, c: Catalogue) = writeSafely(file) { f ->
        DataOutputStream(GZIPOutputStream(f.outputStream(), 1 shl 16).buffered(1 shl 16)).use { o ->
            o.writeInt(VERSION); o.writeLong(c.loadedAt); o.list(c.epgUrls) { s(it) }
            o.cats(c.liveCategories); o.cats(c.movieCategories); o.cats(c.seriesCategories)
            o.list(c.channels) { s(it.remoteId); s(it.categoryRemoteId); s(it.name); s(it.logo); s(it.number?.toString()); s(it.tvgId); s(it.streamUrl); s(it.drm?.type); s(it.drm?.key); s(it.archiveDays?.toString()); s(it.catchupSource); s(it.epgShiftMinutes?.toString()); writeBoolean(it.radio) }
            o.list(c.movies) { s(it.remoteId); s(it.categoryRemoteId); s(it.name); s(it.poster); s(it.year?.toString()); s(it.rating?.toString()); s(it.streamUrl); s(it.added?.toString()) }
            o.list(c.series) { s(it.remoteId); s(it.categoryRemoteId); s(it.name); s(it.poster); s(it.year?.toString()); s(it.rating?.toString()); s(it.added?.toString()) }
        }
    }

    fun read(file: File): Catalogue? = if (!file.exists()) null else runCatching {
        DataInputStream(GZIPInputStream(file.inputStream(), 1 shl 16).buffered(1 shl 16)).use { i ->
            if (i.readInt() != VERSION) return null
            val at = i.readLong(); val epg = i.list { n() }
            val lc = i.cats(Kind.LIVE); val mc = i.cats(Kind.MOVIE); val sc = i.cats(Kind.SERIES)
            val ch = i.list { Channel(n(), s(), n(), s(), s()?.toInt(), s(), n(), s().let { t -> val k = s(); t?.let { Drm(it, k) } }, s()?.toInt(), s(), s()?.toInt(), readBoolean()) }
            val mv = i.list { Movie(n(), s(), n(), s(), s()?.toInt(), s()?.toDouble(), s(), s()?.toLong()) }
            val se = i.list { Series(n(), s(), n(), s(), s()?.toInt(), s()?.toDouble(), s()?.toLong()) }
            Catalogue(lc, ch, mc, mv, sc, se, epg, at)
        }
    }.onFailure { log("Saved playlist unreadable: $it") }.getOrNull()
}
