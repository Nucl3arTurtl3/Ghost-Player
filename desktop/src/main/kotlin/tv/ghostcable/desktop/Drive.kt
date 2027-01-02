package tv.ghostcable.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.addons.DeviceCode
import org.imdtv.iptvtv.data.backup.DriveException
import org.imdtv.iptvtv.data.backup.GoogleDrive
import org.imdtv.iptvtv.data.source.StreamRequest
import java.io.File
import java.io.RandomAccessFile

private val drivePrefs by lazy { LockedFile(File(dataDir, "drive.json")) }
/** The user's own Google Drive, as in the Android app: signed in with their own Google details, which stay on this computer, locked. */
val drive by lazy { System.getenv("GHOST_SELF_TEST_DRIVE")?.toHttpUrl().let { t -> if (t == null) GoogleDrive(http, drivePrefs) else GoogleDrive(http, drivePrefs, t, t) } }

/** In [StreamRequest.vpnId], for what comes out of Google Drive: the player, the cast and the shrinking all read it as they read any stream. */
const val FROM_DRIVE = "google.drive"
/** Answers for links as [driveStream] makes them; the sign-in stays out of every link. */
internal val driveClient: OkHttpClient by lazy { http.newBuilder().addInterceptor { c ->
    val from = c.request().header("Range")?.let { Regex("bytes=(\\d+)-").find(it) }?.groupValues?.get(1)?.toLong() ?: 0
    try { runBlocking { drive.open(c.request().url.pathSegments[0], from) } } catch (e: org.imdtv.iptvtv.data.backup.BackupException) { throw java.io.IOException(e) }.newBuilder().request(c.request()).build()
}.build() }
/** [at]: "id/size/name", as [Recording.drive] has it. */
fun driveStream(at: String) = at.split('/', limit = 3).let { (id, _, name) -> StreamRequest(okhttp3.HttpUrl.Builder().scheme("http").host(FROM_DRIVE).addPathSegment(id).addPathSegment(name).build().toString(), emptyMap(), vpnId = FROM_DRIVE) }
val Recording.there: Boolean get() = file != null || drive != null
fun Recording.source(): StreamRequest? = file?.let(::File)?.takeIf { it.exists() }?.let { StreamRequest(it.toPath().toUri().toString(), emptyMap()) } ?: drive?.takeIf { tv.ghostcable.desktop.drive.account.value != null }?.let(::driveStream)

/**
 * What happens to finished recordings by itself, one at a time: old ones are made smaller, then, if the user wants, each goes to their Google Drive.
 * A file goes only when the one in its place is whole.
 */
class SavedFiles(private val app: App) {
    data class Doing(val id: String, val step: String, val percent: Int)
    var doing by mutableStateOf<Doing?>(null); private set
    var trouble by mutableStateOf<String?>(null); private set
    /** Tried and no good, until the app is next opened. */ private val failed = HashSet<String>()
    private var drivePause = 0L

    private fun busy() = app.playing != null || app.multi.on || app.casting || app.recorder.running.isNotEmpty() || app.checking != null
    private fun update(id: String, f: (Recording) -> Recording) = app.set { c -> c.copy(recordings = c.recordings.map { if (it.id == id) f(it) else it }) }
    private fun now(id: String) = app.config.recordings.find { it.id == id }

    suspend fun run() {
        withContext(Dispatchers.IO) { Shrink.clean() }
        while (true) { delay(if (System.getenv("GHOST_SELF_TEST") != null) 1_000 else 20_000); try { once() } catch (e: CancellationException) { throw e } catch (e: Exception) { log("Saved files: $e") } finally { doing = null } }
    }
    private fun done(r: Recording) = (r.state == RecState.DONE || r.state == RecState.CUT) && r.there && app.playing?.place != "rec/${r.id}"

    private suspend fun once() {
        val days = app.config.shrinkAfter; val t = System.currentTimeMillis()
        if (days > 0 && t >= app.config.shrinkFrom && !busy() && !onBattery()) app.config.recordings.filter { done(it) && !it.keep && !it.small && it.id !in failed && it.at() < t - days * 86_400_000L && (it.file != null || drive.account.value != null) }
            .minByOrNull { it.at() }?.let { r -> Shrink.fetch(app::ui); if (Shrink.ready) return shrink(r) }
        if (app.config.toDrive && drive.account.value != null && t > drivePause) app.config.recordings.firstOrNull { done(it) && it.file != null && File(it.file).exists() && it.id !in failed }?.let { upload(it) }
    }
    /** When it was saved: a file says so itself. */
    private fun Recording.at() = file?.let { File(it).lastModified() }?.takeIf { it > 0 } ?: savedAt ?: stop

    private suspend fun shrink(r: Recording) {
        val from = r.source() ?: return; val old = r.file?.let(::File); val size = old?.length() ?: r.size
        val name = old?.name ?: r.drive!!.substringAfter('/').substringAfter('/')
        val folder = old?.parentFile ?: withContext(Dispatchers.IO) { app.recordFolder().apply { mkdirs() } }
        if (withContext(Dispatchers.IO) { folder.usableSpace } < size + (1L shl 30)) return
        val out = File(folder, name + Shrink.PART); val at = r.at()
        try {
            Shrink.make(from, size, out, app.player, { busy() || onBattery() }) { p -> doing = Doing(r.id, "Making it smaller", p) }
            val to = withContext(Dispatchers.IO) { val ts = File(folder, name.substringBeforeLast('.', name) + ".ts"); val to = if (ts == old || !ts.exists()) ts else File(folder, org.imdtv.iptvtv.recording.uniqueName(ts.name) { File(folder, it).exists() })
                out.setLastModified(at)
                // On Windows this fails while something has the old one open; then it is tried again another day.
                java.nio.file.Files.move(out.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING); if (old != null && to != old) old.delete(); to }
            log("A recording is smaller: ${size shr 20} MB, now ${to.length() shr 20}")
            if (now(r.id) == null) { withContext(Dispatchers.IO) { to.delete() }; return }
            update(r.id) { it.copy(file = to.path, size = to.length(), small = true, drive = null) }
            r.drive?.let { d -> try { drive.deleteSync(d.substringBefore('/')) } catch (e: java.io.IOException) { log("An old copy stays in Google Drive: $e") } }
        } catch (e: CantShrink) { log("A recording stays as it is: ${e.message}"); update(r.id) { it.copy(small = true) } }
        catch (e: CancellationException) { throw e } catch (e: Exception) { log("Not made smaller now: $e"); failed += r.id; withContext(Dispatchers.IO) { out.delete() } }
    }

    private suspend fun upload(r: Recording) {
        val f = File(r.file!!); val size = f.length(); val k = "up/${r.id}/$size"
        try {
            val id = withContext(Dispatchers.IO) { RandomAccessFile(f, "r").use { x -> drive.upload(GoogleDrive.RECORDINGS, f.name, size, drivePrefs.getString(k, null), { s -> drivePrefs.edit().apply { if (s == null) remove(k) else putString(k, s) }.commit() },
                { at, b -> x.seek(at); var n = 0; while (n < b.size) { val g = x.read(b, n, b.size - n); if (g < 0) break; n += g }; n }) { at -> app.ui { doing = Doing(r.id, "Saving to Google Drive", (at * 100 / size).toInt()) } } } }
            withContext(Dispatchers.IO) { drivePrefs.edit().remove(k).commit() }; trouble = null
            val whole = drive.sizeOf(id) == size
            if (!whole || now(r.id) == null) { drive.deleteSync(id); if (!whole) failed += r.id; return }
            val at = f.lastModified(); update(r.id) { it.copy(drive = "$id/$size/${f.name}", file = null, size = size, savedAt = at) }
            // Begun to be watched meanwhile: Windows won't let go of it, and it goes later.
            if (!withContext(Dispatchers.IO) { f.delete() } && f.exists()) app.set { it.copy(leftovers = it.leftovers + f.path) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            log("Not in Google Drive yet: $e"); drivePause = System.currentTimeMillis() + 10 * 60_000
            trouble = if (e is DriveException && e.full) "Your Google Drive is full. The recordings stay on this computer." else if (drive.account.value == null) words(R.string.drive_expired).replace("this TV", "this computer") else "Google Drive couldn't be reached. It will be tried again."
        }
    }
}
private interface Power : com.sun.jna.win32.StdCallLibrary { fun GetSystemPowerStatus(status: ByteArray): Boolean }
private val power by lazy { com.sun.jna.Native.load("kernel32", Power::class.java) }
/** A laptop without its plug. */
private fun onBattery(): Boolean = runCatching {
    if (WINDOWS) ByteArray(12).let { b -> power.GetSystemPowerStatus(b) && b[0].toInt() == 0 }
    else File("/sys/class/power_supply").listFiles().orEmpty().let { l -> l.any { File(it, "type").takeIf(File::exists)?.readText()?.trim() == "Battery" } && l.filter { File(it, "online").exists() }.let { a -> a.isNotEmpty() && a.none { File(it, "online").readText().trim() == "1" } } }
}.getOrDefault(false)

private const val HOW = "https://nucl3arturtl3.github.io/Ghost-Player/docs/guide.html#drive"

@Composable
fun DriveSettings(app: App, switch: @Composable (String, String, Boolean, (Boolean) -> Unit) -> Unit) {
    val account by drive.account.collectAsState(); val ready by drive.ready.collectAsState(); val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf("") }; var secret by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf<DeviceCode?>(null) }; var job by remember { mutableStateOf<Job?>(null) }
    fun connect() { wrong = null; job?.cancel(); job = scope.launch {
        try { if (!drive.connect { code = it }) wrong = "Google didn't give access. Try again, and tick the box for Google Drive if it asks." }
        catch (e: CancellationException) { throw e } catch (e: DriveException) { wrong = if (e.badClient) words(R.string.drive_client_wrong) else if (e.apiOff) words(R.string.drive_api_off) else words(R.string.drive_failed).substringBefore('.') + "." }
        catch (e: Exception) { wrong = words(R.string.drive_failed).substringBefore('.') + "." } finally { code = null } } }
    if (account != null) {
        Row(verticalAlignment = Alignment.CenterVertically) { T("Connected as $account", Modifier.weight(1f)); Btn("Disconnect", main = false) { scope.launch { drive.disconnect(); app.set { it.copy(toDrive = false) } } } }
        Spacer(Modifier.height(6.dp)); switch("Save recordings to Google Drive", "Each recording moves to your own Google Drive once it's done, which frees this computer. It still plays from here, over the internet", app.config.toDrive) { on -> app.set { it.copy(toDrive = on) } }
        app.saved.trouble?.let { T(it, Modifier.padding(top = 4.dp), 12.5.sp, C.bad, lines = 2) }
    } else {
        T("Google Drive works with your own free Google details. They stay on this computer, locked, and are never sent to us.", Modifier.padding(bottom = 8.dp), 12.5.sp, C.muted, lines = 3)
        if (!ready) {
            Field(words(R.string.drive_client_id), id, hint = words(R.string.drive_client_id_expl)) { id = it }; Spacer(Modifier.height(6.dp)); Field(words(R.string.drive_client_secret), secret, secret = true) { secret = it }; Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn("Connect", enabled = id.isNotBlank() && secret.isNotBlank()) { scope.launch { drive.client(id, secret); id = ""; secret = ""; connect() } }; Btn("How to get them, step by step", main = false) { browse(HOW) } }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn(words(R.string.drive_connect), icon = Icons.Filled.Cloud, enabled = job?.isActive != true) { connect() }; Btn("Use other Google details", main = false) { job?.cancel(); scope.launch { drive.client("", "") } } }
        wrong?.let { T(it, Modifier.padding(top = 8.dp), 12.5.sp, C.bad, lines = 3) }
    }
    code?.let { app.signIn = it; DisposableEffect(it) { onDispose { app.signIn = null } } }
    LaunchedEffect(app.signInGone) { if (app.signInGone > 0) { job?.cancel(); code = null } }
}

@Composable
fun SignInWindow(app: App, c: DeviceCode) = Popup(440.dp, { app.signInGone++ }) { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    T("Sign in to Google", size = 20.sp, weight = FontWeight.Bold); T("Scan this with your phone, or open the page here, and type the code.", Modifier.padding(top = 6.dp, bottom = 14.dp), color = C.muted, lines = 2)
    Qr(c.url, Modifier.size(190.dp)); Spacer(Modifier.height(12.dp)); SelectionContainer { T(c.code, size = 30.sp, weight = FontWeight.Bold, color = C.accent) }; T(c.url.removePrefix("https://"), size = 13.sp, color = C.muted)
    Spacer(Modifier.height(14.dp)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn("Open the page here") { browse(c.url) }; Btn("Cancel", main = false) { app.signInGone++ } }
} }
