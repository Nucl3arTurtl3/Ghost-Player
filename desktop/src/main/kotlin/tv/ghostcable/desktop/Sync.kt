package tv.ghostcable.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.cast.Mdns
import org.imdtv.iptvtv.data.backup.BPlaylist
import org.imdtv.iptvtv.data.backup.BProgress
import org.imdtv.iptvtv.data.security.Login
import org.imdtv.iptvtv.data.security.m3uBackupUrl
import org.imdtv.iptvtv.data.security.m3uLogin
import org.imdtv.iptvtv.data.security.withLogin
import org.imdtv.iptvtv.data.sync.*
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The TV or phone this computer follows. [copied]: the playlists here that came from it. [historyAt]: when what was watched here was last sent. */
@Serializable data class Followed(val name: String, val host: String, val port: Int, val id: String, val key: String, val last: Long = 0, val hash: String = "", val historyAt: Long = 0,
    /** The other's clock when it made what is here: an older copy in Google Drive never goes over it. */ val theirAt: Long = 0, val driveSeen: String = "", val driveHash: String = "", val copied: Set<String> = emptySet())
data class FoundTv(val name: String, val host: String, val port: Int)

/** [c] with the playlists, logins, favourites and hidden channels of [s]. Returns the playlists that came from it, and the names of those this app can't use. Playlists made here stay. */
internal fun mirrored(c: Config, s: SyncSnapshot, copied: Set<String>, newId: () -> String = { java.util.UUID.randomUUID().toString().take(8) }): Triple<Config, Set<String>, List<String>> {
    val now = c.playlists.associateWith { it.opened() }.toMutableMap(); val ids = LinkedHashSet<String>(); val cannot = ArrayList<String>(); val fresh = ArrayList<SavedPlaylist>()
    var favourites = c.favourites; var hidden = c.hidden
    fun plain(u: String) = u.trim().trimEnd('/').lowercase()
    s.backup.playlists.forEachIndexed { i, b ->
        if (!b.enabled) return@forEachIndexed
        val type = PlaylistType.entries.find { it.name == b.type }; val login = s.logins.getOrNull(i)
        if (type == null || !b.url.startsWith("http")) { cannot += b.name; return@forEachIndexed }
        val old = now.entries.find { (_, p) -> p.type == type && p.id !in ids && plain(if (type == PlaylistType.M3U) m3uBackupUrl(p.url) else p.url) == plain(b.url) && (if (type == PlaylistType.M3U) m3uLogin(p.url)?.username else p.user) == login?.username }?.value
        val m3u = type == PlaylistType.M3U; val url = if (m3u && login != null) withLogin(b.url, Login(login.username, login.password)) else b.url
        val p = Playlist(old?.id ?: newId(), b.name, type, url, if (m3u) "" else login?.username.orEmpty(), if (m3u) "" else login?.password.orEmpty(), b.epgSources.firstNotNullOfOrNull { it.url } ?: old?.epgUrl.orEmpty(), b.backupUrl,
            // One that isn't on this computer stays named: without it the playlist loads nothing, rather than going around it.
            old?.vpn ?: b.vpn)
        ids += p.id; fresh += if (old == p) c.playlists.first { it.id == p.id } else p.saved()
        fun mine(k: String) = k.startsWith("${p.id}/")
        favourites = favourites.filterNot(::mine).toSet() + b.favourites.mapNotNull { f -> KINDS[f.kind]?.let { "${p.id}/$it/${f.remoteId}" } }
        hidden = hidden.filterNot(::mine).toSet() + b.categories.filter { it.hidden && it.kind == "LIVE" }.map { "${p.id}/cat/${it.remoteId}" } + b.hiddenChannels.map { "${p.id}/live/$it" }
    }
    // What it no longer has goes here too; what was added on this computer doesn't.
    val kept = c.playlists.filter { it.id !in ids && it.id !in copied }
    return Triple(c.copy(playlists = fresh + kept, favourites = favourites, hidden = hidden), ids, cannot)
}
private val KINDS = mapOf("LIVE" to "live", "MOVIE" to "movie", "SERIES" to "series")

private fun Playlist.of(h: SHistory) = type.name == h.type && (if (type == PlaylistType.M3U) m3uBackupUrl(url) else url) == h.url && (if (type == PlaylistType.M3U) m3uLogin(url)?.username else user) == h.username
/** What was watched in [c] after [since], as the other side writes it. */
internal fun history(c: Config, since: Long): List<SHistory> = c.playlists.map { it.opened() }.mapNotNull { p ->
    val l = c.places.mapNotNull { (k, v) ->
        if (v.seen <= since || v.length <= 0) return@mapNotNull null; val done = v.at > v.length * 95 / 100; val at = if (done) v.length else v.at
        if (k.startsWith("${p.id}/movie/")) BProgress("MOVIE", k.removePrefix("${p.id}/movie/"), "", at, v.length, v.seen, done)
        else if (k.startsWith("${p.id}/episode/") && v.show != null) BProgress("SERIES", v.show, k.removePrefix("${p.id}/episode/"), at, v.length, v.seen, done) else null }
    if (l.isEmpty()) null else SHistory(p.type.name, if (p.type == PlaylistType.M3U) m3uBackupUrl(p.url) else p.url, if (p.type == PlaylistType.M3U) m3uLogin(p.url)?.username else p.user, l, emptyList())
}
/** The newer of two places stands. */
internal fun merged(c: Config, theirs: List<SHistory>): Map<String, Place> {
    val places = HashMap(c.places); val l = c.playlists.map { it.opened() }
    for (h in theirs) { val p = l.find { it.of(h) } ?: continue
        for (b in h.progress) { val k = if (b.kind == "MOVIE") "${p.id}/movie/${b.remoteId}" else if (b.kind == "SERIES") "${p.id}/episode/${b.episode}" else continue
            if (b.durationMs > 0 && b.updatedAt > (places[k]?.seen ?: Long.MIN_VALUE)) places[k] = Place(if (b.completed) b.durationMs else b.positionMs, b.durationMs, b.updatedAt, b.remoteId.takeIf { b.kind == "SERIES" }) } }
    return if (places.size > 500) places.entries.sortedByDescending { it.value.seen }.take(500).associate { it.toPair() } else places
}

/** What is kept in step. */
interface Synced { val config: Config; fun set(f: (Config) -> Config); fun followedTo(c: Config, gone: Set<String>, active: Int?); fun say(text: String); fun ui(f: () -> Unit) }

/** Follows a Ghost Cable TV on a TV box or phone: over the home network first, and through Google Drive when it can't be reached there. In the Android app this computer is one more follower. */
class Sync(private val app: Synced, private val scope: CoroutineScope, private val file: LockedFile = LockedFile(File(dataDir, "sync.json")), private val store: () -> SyncStore? = { drive.takeIf { it.account.value != null } }, private val client: OkHttpClient = direct) {
    var followed by mutableStateOf(file.getString("followed", null)?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<Followed>(it) }.getOrNull() }); private set
    var busy by mutableStateOf(false); private set
    var problem by mutableStateOf<String?>(null); private set
    var choosing by mutableStateOf(false)
    val found = mutableStateListOf<FoundTv>()
    private val lock = Mutex()
    val name: String = (System.getenv("COMPUTERNAME") ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull())?.substringBefore('.')?.take(40)?.ifBlank { null } ?: "Computer"

    private suspend fun keep(f: Followed?) { followed = f; withContext(Dispatchers.IO) { file.edit().apply { if (f == null) remove("followed") else putString("followed", Json.encodeToString(f)) }.commit() } }
    /** Only the first profile is shared, as on Android. */
    private fun mainInUse() = app.config.profiles.isEmpty() || app.config.profiles.first().id == app.config.profile

    private class Answer(val status: Int, val body: ByteArray, val hash: String, val at: Long?)
    private suspend fun ask(host: String, port: Int, path: SyncPath, headers: Map<String, String>, body: ByteArray = ByteArray(0)): Answer? = withContext(Dispatchers.IO) { try {
        client.newCall(Request.Builder().url("http://$host:$port${path.path}").apply { headers.forEach { (k, v) -> header(k, v) } }.method(path.method, if (path.method == "POST") body.toRequestBody() else null).build()).execute()
            .use { Answer(it.code, it.body!!.bytes(), it.header("X-Hash").orEmpty(), it.header("X-At")?.toLongOrNull()) }
    } catch (e: IOException) { null } }

    /** Looks for TVs and phones that let others follow them, until cancelled. */
    suspend fun look() { while (true) { val l = withContext(Dispatchers.IO) { runCatching { Mdns.find(SYNC_SERVICE, lan(), 6_000) { l -> app.ui { show(l.map(::tv)) } } }.getOrDefault(emptyList()) }; show(l.map(::tv)); delay(3_000) } }
    private fun tv(a: org.imdtv.iptvtv.cast.AtHome) = FoundTv(a.name.replace(Regex(" \\(\\d+\\)$"), "").removeSuffix(" (Ghost Cable TV)"), a.host, a.port)
    private fun show(l: List<FoundTv>) { for (t in l) { found.removeAll { it.name == t.name }; found += t } }

    /** It shows six digits now. */
    suspend fun hello(t: FoundTv): Boolean = ask(t.host, t.port, SyncPath.HELLO, mapOf("X-Name" to java.net.URLEncoder.encode(name, "UTF-8")))?.status == 200
    suspend fun pair(t: FoundTv, code: String): Boolean {
        val a = ask(t.host, t.port, SyncPath.PAIR, mapOf("X-Name" to name.filter { it.code in 32..126 }, "X-Code" to code.filter(Char::isDigit))) ?: return false
        val (id, key) = String(a.body).split(' ').takeIf { a.status == 200 && it.size == 2 } ?: return false
        keep(Followed(t.name, t.host, t.port, id, key)); problem = null; scope.launch { pull() }; return true
    }
    /** The 20 letters the Android app shows under Add a Box with a Code; needs the same Google Drive on both. */
    suspend fun pairByCode(typed: String): Boolean {
        val code = syncCode(typed) ?: return false; val s = store() ?: return false
        val f = try { s.syncFiles().find { it.name == masterFile(codeId(code)) } ?: return false } catch (e: CancellationException) { throw e } catch (e: Exception) { log("Sync: $e"); return false }
        val p = try { openPacket(codeKey(code).unhex(), s.readSync(f.id)) } catch (e: CancellationException) { throw e } catch (e: Exception) { return false }
        keep(Followed(p.name.take(60), "", 0, codeId(code), codeKey(code))); problem = null; scope.launch { pull() }; return true
    }
    /** What was copied stays. */
    suspend fun stop() { val f = followed; keep(null); problem = null; if (f != null) store()?.let { s -> runCatching { s.syncFiles().filter { it.name == boxFile(f.id) }.forEach { s.deleteSync(it.id) } } } }

    suspend fun run() { delay(if (System.getenv("GHOST_SELF_TEST") != null) 1_000_000 else 12_000); while (true) { if (followed != null) pull(); delay(30 * 60_000L) } }

    suspend fun pull(force: Boolean = false) = lock.withLock {
        val f = followed ?: return@withLock
        if (!mainInUse()) return@withLock run { if (force) problem = "Only the first profile is kept in step. Switch to it first." }
        busy = true
        try {
            val key = f.key.unhex(); var at = f; val ask = mapOf("X-Follower" to f.id, "X-Hash" to if (force) "" else f.hash, "X-History" to "1")
            var a = if (f.host.isEmpty()) null else ask(f.host, f.port, SyncPath.SNAPSHOT, ask)
            if (a == null && f.host.isNotEmpty()) { // another address since
                val again = withContext(Dispatchers.IO) { var t: FoundTv? = null; runCatching { Mdns.find(SYNC_SERVICE, lan(), 5_000, stop = { t != null }) { l -> t = l.map(::tv).find { it.name == f.name } ?: t } }; t }
                if (again != null) { at = f.copy(host = again.host, port = again.port); a = ask(again.host, again.port, SyncPath.SNAPSHOT, ask) }
            }
            if (a == null) { val s = store() ?: return@withLock run { problem = "${f.name} can't be reached. It must be on, with Ghost Cable TV open, and on the same network." }; at = throughDrive(s, at, key, force) ?: return@withLock }
            else when (a.status) {
                200, 304 -> { if (a.status == 200) { at = apply(String(open(key, a.body)), at).copy(hash = a.hash) }; at = at.copy(theirAt = a.at ?: System.currentTimeMillis()); at = at.copy(historyAt = shareHistory(at, key) ?: at.historyAt); problem = null }
                403 -> return@withLock run { problem = "${f.name} no longer knows this computer. Stop following it and connect again." }
                else -> return@withLock run { problem = "${f.name} isn't ready right now (${a.status}). It will be tried again." }
            }
            if (followed?.id == f.id) keep(at.copy(last = System.currentTimeMillis()))
        } catch (e: CancellationException) { throw e } catch (e: Exception) { log("Sync: $e"); problem = "Sync didn't work this time. It will be tried again." } finally { busy = false }
    }

    private fun apply(json: String, f: Followed): Followed {
        val (c, ids, cannot) = mirrored(app.config, decodeSnapshot(json), f.copied)
        app.followedTo(c, f.copied - ids, decodeSnapshot(json).active)
        if (cannot.isNotEmpty()) app.say("Not copied, as the computer app can't use them: ${cannot.joinToString()}")
        return f.copy(copied = ids)
    }
    private suspend fun shareHistory(f: Followed, key: ByteArray): Long? {
        val t = System.currentTimeMillis(); val a = ask(f.host, f.port, SyncPath.HISTORY, mapOf("X-Follower" to f.id), seal(key, encodeHistory(history(app.config, f.historyAt)).toByteArray())) ?: return null
        if (a.status != 200) return f.historyAt
        val theirs = decodeHistory(String(open(key, a.body))); app.set { it.copy(places = merged(it, theirs)) }; return t
    }
    private suspend fun throughDrive(s: SyncStore, f: Followed, key: ByteArray, force: Boolean): Followed? {
        val files = s.syncFiles(); val theirs = files.find { it.name == masterFile(f.id) } ?: return null.also { problem = if (f.host.isEmpty()) "Nothing from ${f.name} in this Google Drive. Both must use the same Google account." else "${f.name} can't be reached. It must be on, with Ghost Cable TV open, and on the same network." }
        var at = f
        if (force || theirs.changed != f.driveSeen) {
            val p = openPacket(key, s.readSync(theirs.id)); val snapshot = p.snapshot ?: throw IOException("not from the one followed")
            if (p.at >= f.theirAt) { val h = sha256(snapshot.toByteArray()); if (force || h != f.hash) at = apply(snapshot, at); at = at.copy(hash = h, theirAt = p.at) }
            app.set { it.copy(places = merged(it, p.history)) }; at = at.copy(driveSeen = theirs.changed)
        }
        problem = null; return at.copy(driveHash = leave(s, at, key, files))
    }
    private suspend fun leave(s: SyncStore, f: Followed, key: ByteArray, files: List<SyncFile>): String {
        val l = history(app.config, 0); val h = sha256("${f.theirAt} ${encodeHistory(l)}".toByteArray()); val mine = files.find { it.name == boxFile(f.id) }
        if (h != f.driveHash || mine == null) s.writeSync(boxFile(f.id), sealPacket(key, DrivePacket(name, System.currentTimeMillis(), history = l)), mine?.id); return h
    }

    private var telling: Job? = null
    /** Something was watched here: the other one hears soon, so it can go on there. */
    fun watched() { if (followed == null) return; telling?.cancel(); telling = scope.launch { delay(4_000); tell() } }
    suspend fun tell() = lock.withLock { val f = followed ?: return@withLock; if (!mainInUse()) return@withLock
        try { val key = f.key.unhex(); val t = if (f.host.isEmpty()) null else shareHistory(f, key); if (t != null) keep(f.copy(historyAt = t)) else store()?.let { s -> keep(f.copy(driveHash = leave(s, f, key, s.syncFiles()))) } }
        catch (e: CancellationException) { throw e } catch (e: Exception) { log("Sync: what was watched wasn't sent: $e") } }

    private companion object { val direct by lazy { http.newBuilder().proxy(java.net.Proxy.NO_PROXY).connectTimeout(4, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build() } }
}

@Composable
fun SyncSettings(app: App) { val s = app.sync; val scope = rememberCoroutineScope(); val f = s.followed
    if (f == null) {
        T("Copies the playlists, favorites and hidden channels from Ghost Cable TV on your TV or phone, and lets you go on watching where you stopped there. What you watch here goes back to it.", Modifier.padding(bottom = 10.dp), 12.5.sp, C.muted, lines = 3)
        Btn("Connect to my TV or phone", icon = Icons.Filled.Sync) { s.choosing = true }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T("Follows ${f.name}", weight = FontWeight.Medium); T(s.problem ?: if (s.busy) "Syncing…" else if (f.last == 0L) "Not synced yet" else "Last synced ${dayName(dayOf(f.last))}, ${clock(f.last)}", Modifier.padding(top = 2.dp), 12.5.sp, if (s.problem != null) C.bad else C.muted, lines = 3) }
            Btn("Sync now", main = false, enabled = !s.busy) { scope.launch { s.pull(force = true) } }; Spacer(Modifier.width(8.dp)); Btn("Stop following", main = false) { scope.launch { s.stop() } }
        }
        T("Favorites and hidden channels changed here are replaced by those of ${f.name}. Playlists you added here stay, and what was copied stays if you stop.", Modifier.padding(top = 8.dp), 12.5.sp, C.muted, lines = 2)
    }
}

/** Step by step: the other device, its code. */
@Composable
fun SyncWindow(app: App) { val s = app.sync; val scope = rememberCoroutineScope()
    var to by remember { mutableStateOf<FoundTv?>(null) }; var code by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var letters by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { s.look() }
    fun done(ok: Boolean, no: String) { busy = false; if (ok) { s.choosing = false; app.say("Connected. Your playlists are on their way.") } else wrong = no }
    Popup(540.dp, { s.choosing = false }) {
        T("Connect to my TV or phone", size = 20.sp, weight = FontWeight.Bold); Spacer(Modifier.height(10.dp)); val t = to
        when {
            letters -> {
                T("1. On the TV or phone: Settings › Backup & Sync › Sync › Add a Box with a Code.\n2. Type the 20 letters it shows here. Both must be connected to the same Google Drive.", color = C.muted, lines = 4); Spacer(Modifier.height(12.dp))
                Field("The 20 letters", code) { code = it; wrong = null }; Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn("Connect", enabled = syncCode(code) != null && !busy) { busy = true; scope.launch { done(s.pairByCode(code), "Nothing was found for that code. Check it, and that both use the same Google account.") } }; Btn("Back", main = false) { letters = false; code = ""; wrong = null } }
            }
            t == null -> {
                T("1. On the TV or phone: Settings › Backup & Sync › Sync, choose Copy From This Box, then Next.\n2. Leave it on that page, on the same network as this computer. It appears here:", color = C.muted, lines = 4); Spacer(Modifier.height(10.dp))
                for (d in s.found) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).pressable(idle = C.cell) { if (!busy) { busy = true; wrong = null; scope.launch { if (s.hello(d)) to = d else wrong = "${d.name} doesn't answer. Is Ghost Cable TV open on it?"; busy = false } } }.padding(14.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.Tv, null, Modifier.size(22.dp), C.accent); Spacer(Modifier.width(14.dp)); T(d.name, weight = FontWeight.SemiBold) }
                Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); T(if (s.found.isEmpty()) "Looking…" else "Choose it when you see it", color = C.muted) }
                if (drive.account.collectAsState().value != null) Btn("It's not on this network", main = false) { letters = true; code = "" }
            }
            else -> {
                T("3. ${t.name} shows six digits now. Type them here:", color = C.muted, lines = 2); Spacer(Modifier.height(12.dp)); Field("Six digits", code) { code = it.filter(Char::isDigit).take(6); wrong = null }; Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn("Connect", enabled = code.length == 6 && !busy) { busy = true; scope.launch { done(s.pair(t, code), "That isn't the code ${t.name} shows, or it has run out. Go back for a new one.") } }; Btn("Back", main = false) { to = null; code = ""; wrong = null } }
            }
        }
        wrong?.let { T(it, Modifier.padding(top = 10.dp), color = C.bad, lines = 3) }
    }
}
