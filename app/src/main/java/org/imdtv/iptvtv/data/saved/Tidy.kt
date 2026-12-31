package org.imdtv.iptvtv.data.saved

import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.data.backup.DriveException
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.settings.DriveSave
import org.imdtv.iptvtv.data.settings.WhenOld

/** A finished recording ("r12") or download ("d5") and its file. [at]: when it was saved. [lasts]: how long it plays, if known. */
data class Saved(val key: String, val title: String, val location: String, val bytes: Long, val at: Long, val lasts: Long? = null) {
    val recording get() = key.startsWith("r")
    val inDrive get() = location.startsWith(DriveFile.PREFIX)
}

/** Everything [Tidy] does to files and rows; the real one is [SavedPlaces]. */
interface TidyWork {
    /** Finished ones with a file, oldest first. */
    suspend fun list(): List<Saved>
    /** Copies the file to Google Drive and says where it is now. [session] and [keep] as in GoogleDrive.upload. */
    suspend fun toDrive(s: Saved, session: String?, keep: (String?) -> Unit, progress: (Int) -> Unit): String
    /** Makes a small one in the old one's place (beside it, or in Google Drive) and says where. */
    suspend fun shrink(s: Saved, progress: (Int) -> Unit): String
    /** The row now has its file at [to]. False = the row is gone, or its file isn't [s]'s any more. */
    suspend fun moved(s: Saved, to: String): Boolean
    suspend fun removeFile(location: String)
    /** Row and file. */
    suspend fun delete(s: Saved)
    val canShrink: Boolean
    val signedIn: Boolean
    /** Watching or recording: the device has no strength to spare. */
    fun busy(): Boolean
    /** The file being played. */
    fun playing(): String?
}

/**
 * What happens to finished recordings and downloads by itself: to Google Drive when they're done, smaller or gone when they're a month old.
 * The old file goes only when the new one is there and the row points to it.
 */
class Tidy(private val work: TidyWork, private val prefs: SharedPreferences, private val settings: suspend () -> AppSettings,
           private val now: () -> Long = System::currentTimeMillis, private val pollMs: Long = 2_000) {
    enum class Step { UPLOAD, SHRINK }
    data class Doing(val title: String, val step: Step, val percent: Int)
    enum class Trouble { DRIVE_FULL, DRIVE_AWAY }
    val doing: StateFlow<Doing?> get() = _doing
    private val _doing = MutableStateFlow<Doing?>(null)
    val trouble: StateFlow<Trouble?> get() = _trouble
    private val _trouble = MutableStateFlow<Trouble?>(null)

    /** Always keep: not made smaller, not deleted. */
    val kept: StateFlow<Set<String>> get() = _kept
    private val _kept = MutableStateFlow(prefs.getStringSet(KEPT, emptySet())!!.toSet())
    fun keep(key: String, on: Boolean) { val n = if (on) _kept.value + key else _kept.value - key; prefs.edit().putStringSet(KEPT, n).apply(); _kept.value = n }

    /** The choice was made now: the first files go a day later, so a slip loses nothing. */
    fun chosen() = prefs.edit().putLong(FROM, now() + DAY).apply()

    /** Goes through all of them once. True = something is left for later. */
    suspend fun run(): Boolean {
        var later = false
        _trouble.value = null
        try {
            for (was in work.list()) {
                val s = settings()
                var it = was
                if (it.location == work.playing()) { later = true; continue }
                if (s.whenOld != WhenOld.KEEP && it.at < now() - MONTH && it.key !in kept.value) {
                    if (now() < prefs.getLong(FROM, 0)) later = true
                    else if (s.whenOld == WhenOld.DELETE) { Log.i(TAG, "${it.key}: a month old, deleted"); work.delete(it); continue }
                    else if (work.canShrink && it.location !in tried() && (!it.inDrive || work.signedIn)) when (val n = shrink(it)) { null -> later = true; else -> it = n }
                }
                val wanted = s.driveSave == DriveSave.ALL || s.driveSave == DriveSave.RECORDINGS && it.recording
                if (wanted && !it.inDrive && work.signedIn && _trouble.value == null && !upload(it)) later = true
            }
        } finally { _doing.value = null }
        return later
    }

    private fun tried() = prefs.getStringSet(TRIED, emptySet())!!
    private fun done(location: String) = prefs.edit().putStringSet(TRIED, tried() + location).apply()

    /** The file as it is now; null = not now. */
    private suspend fun shrink(s: Saved): Saved? = coroutineScope {
        if (work.busy()) return@coroutineScope null
        val job = kotlinx.coroutines.CompletableDeferred<Saved?>()
        val run = launch {
            val r = try {
                val to = work.shrink(s) { p -> _doing.value = Doing(s.title, Step.SHRINK, p) }
                done(to); replace(s, to); s.copy(location = to)
            } catch (e: CantShrink) { Log.i(TAG, "${s.key} stays as it is: ${e.message}"); done(s.location); s }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.i(TAG, "${s.key} not made smaller now: $e"); note(e); null } // the share's own errors aren't IOExceptions
            job.complete(r)
        }
        val watch = launch { while (true) { delay(pollMs); if (work.busy()) { run.cancel(); job.complete(null); break } } }
        job.await().also { watch.cancel(); run.join(); _doing.value = null }
    }

    private suspend fun upload(s: Saved): Boolean = try {
        val k = SESSION + s.key + "/" + s.location
        val to = work.toDrive(s, prefs.getString(k, null), { a -> prefs.edit().apply { if (a == null) remove(k) else putString(k, a) }.apply() }) { p -> _doing.value = Doing(s.title, Step.UPLOAD, p) }
        prefs.edit().remove(k).apply()
        if (s.location in tried()) done(to)
        replace(s, to); true
    } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.i(TAG, "${s.key} not in Google Drive yet: $e"); note(e); false }

    private suspend fun replace(s: Saved, to: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { work.removeFile(if (work.moved(s, to)) s.location else to) }
    private fun note(e: Exception) { if (e is DriveException) _trouble.value = if (e.full) Trouble.DRIVE_FULL else Trouble.DRIVE_AWAY }

    companion object {
        private const val TAG = "IptvTidy"
        private const val KEPT = "kept"; private const val FROM = "from"; private const val TRIED = "tried"; private const val SESSION = "up/"
        private const val DAY = 86_400_000L
        const val MONTH = 30 * DAY
    }
}
