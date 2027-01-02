package tv.ghostcable.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.win32.StdCallLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.imdtv.iptvtv.data.source.StreamRequest
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.math.abs

/** This one stays as it is, whenever it is tried. */
class CantShrink(why: String) : Exception(why)

/**
 * Makes a recording about half as big, as HEVC. FFmpeg does it, a program of its own that takes only what strength the computer has left:
 * whatever happens to it, the app plays on. It isn't part of the app, as most people never need it: it is fetched when this is turned on.
 */
object Shrink {
    /** The pretend recordings are small ones. */ private val LOWEST = if (System.getenv("GHOST_SELF_TEST") != null) 200_000L else 800_000L; private const val HIGHEST = 12_000_000L
    private const val VERSION = "8.1.2-1.5.14"
    private val SYSTEM = if (WINDOWS) "windows-x86_64-gpl" else "linux-x86_64-gpl"
    /** As Maven Central has it; anything else is thrown away. */
    private val SHA = if (WINDOWS) "9c4bbdecba752fb2d0a8e537e69d330c6db6b02087f5035f88decad0050e5550" else "3c56835c2675ed4fae638268588896a00e1dd109ccdea5aacc3056d6330a669e"
    const val MEGABYTES = 35
    private val folder = File(dataDir, "ffmpeg-$VERSION"); private val tool = File(folder, if (WINDOWS) "ffmpeg.exe" else "ffmpeg")
    private val note = File(dataDir, "shrinking")
    const val PART = ".small.part"

    var ready by mutableStateOf(tool.exists()); private set
    /** How much of it is here, while it is fetched. */ var coming by mutableStateOf<Int?>(null); private set
    var trouble by mutableStateOf(false); private set

    suspend fun fetch(ui: (() -> Unit) -> Unit) {
        if (ready || coming != null) return
        coming = 0; trouble = false
        try { withContext(Dispatchers.IO) {
            val jar = File(dataDir, "ffmpeg.part"); val made = File(dataDir, "ffmpeg.new")
            try {
                val sum = MessageDigest.getInstance("SHA-256")
                http.newCall(Request.Builder().url((System.getenv("GHOST_SELF_TEST_MAVEN") ?: "https://repo1.maven.org/maven2") + "/org/bytedeco/ffmpeg/$VERSION/ffmpeg-$VERSION-$SYSTEM.jar").build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("${r.code}"); val all = r.body!!.contentLength(); var n = 0L; var said = 0; val b = ByteArray(1 shl 16)
                    r.body!!.byteStream().use { i -> jar.outputStream().use { o -> while (true) { val g = i.read(b); if (g < 0) break; o.write(b, 0, g); sum.update(b, 0, g); n += g; val p = if (all > 0) (n * 100 / all).toInt() else 0; if (p != said) { said = p; ui { if (coming != null) coming = p } } } } }
                }
                if (sum.digest().joinToString("") { "%02x".format(it) } != SHA) throw IOException("not what it should be")
                made.deleteRecursively(); made.mkdirs()
                ZipInputStream(jar.inputStream().buffered()).use { z -> while (true) { val e = z.nextEntry ?: break; val name = e.name.substringAfterLast('/')
                    if (!e.isDirectory && e.name == "org/bytedeco/ffmpeg/$SYSTEM/$name" && !name.removePrefix("lib").startsWith("jni") && !name.startsWith("ffprobe")) File(made, name).outputStream().use(z::copyTo) } }
                File(made, tool.name).setExecutable(true); folder.deleteRecursively(); if (!made.renameTo(folder) || !tool.exists()) throw IOException("can't be put in place")
            } finally { jar.delete(); made.deleteRecursively() }
        }; ready = true } catch (e: IOException) { log("The part that makes recordings smaller didn't come: $e"); trouble = true } finally { coming = null }
    }

    /** Good enough to take the old file's place: at most 2% (and 10 s) off its length, and at least a tenth smaller. As on Android. */
    fun sound(size: Long, now: Long, length: Long, got: Long) = now in 1..size * 9 / 10 && abs(got - length) <= maxOf(10_000, length / 50)

    /** Writes the small one to [out], and throws if it isn't good. [wait]: not right now. */
    suspend fun make(source: StreamRequest, size: Long, out: File, player: Player, wait: () -> Boolean, progress: (Int) -> Unit) {
        val info = player.read(source); val length = info?.seconds?.times(1000L) ?: throw IOException("can't be read")
        if (length < 20_000) throw CantShrink("short"); if (HEVC.containsMatchIn(info.video.orEmpty())) throw CantShrink("HEVC already")
        val rate = size * 8000 / length; if (rate < LOWEST * 3 / 2) throw CantShrink("small already")
        val p = withContext(Dispatchers.IO) {
            out.delete(); val url = Net.forVlc(source)
            // Sound and subtitles stay as they are; pictures sent as two halves, as many TV channels still do, are put together.
            ProcessBuilder(listOf(tool.path, "-hide_banner", "-nostats", "-loglevel", "error", "-progress", "pipe:1", "-y", "-probesize", "20M", "-analyzeduration", "20M") + (if (url.startsWith("http")) listOf("-reconnect", "1", "-reconnect_on_network_error", "1") else emptyList()) +
                listOf("-i", if (url.startsWith("file:")) File(java.net.URI(url)).path else url, "-map", "0:v:0", "-map", "0:a?", "-map", "0:s?", "-c", "copy", "-c:v", "libx265", "-preset", "superfast", "-b:v", "${(rate / 2).coerceIn(LOWEST, HIGHEST)}",
                    "-pix_fmt", "yuv420p", "-vf", "bwdif=mode=send_frame:deint=interlaced", "-x265-params", "log-level=error", "-f", "mpegts", out.path)).directory(folder).redirectErrorStream(true).apply { if (!WINDOWS) environment().apply { remove("LD_PRELOAD"); put("LD_LIBRARY_PATH", folder.path) } }.start()
        }
        val end = Thread { p.destroyForcibly() }.also { Runtime.getRuntime().addShutdownHook(it) }; var said = ""; var at = 0L
        try {
            withContext(Dispatchers.IO) { note.writeText("${p.pid()}\n${out.path}"); calm(p); p.outputStream.close() }
            val reader = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { l -> if (l.startsWith("out_time_us=")) at = l.substringAfter('=').toLongOrNull() ?: at else if ('=' !in l.take(20)) said = (said + l + "; ").takeLast(400) } } }.apply { isDaemon = true; start() }
            var still = false
            while (p.isAlive) { delay(400); if (wait() != still) { still = !still; withContext(Dispatchers.IO) { pause(p, still) } }; progress((at / 10 / length).toInt().coerceIn(0, 99)) }
            withContext(Dispatchers.IO) { reader.join(2_000) }
            if (p.exitValue() != 0) { if (source.url.startsWith("file:")) throw CantShrink("FFmpeg: $said") else throw IOException(said) }
            val made = player.read(StreamRequest(out.toPath().toUri().toString(), emptyMap())); val got = made?.seconds?.times(1000L) ?: 0
            if (!sound(size, out.length(), length, got)) { if (source.url.startsWith("file:")) throw CantShrink("$got of $length ms, ${out.length()} of $size bytes") else throw IOException("$got of $length ms came") }
            if (!HEVC.containsMatchIn(made?.video.orEmpty())) throw CantShrink("no HEVC in it: ${made?.video}")
        } catch (e: Throwable) { withContext(NonCancellable + Dispatchers.IO) { p.destroyForcibly().waitFor(5, TimeUnit.SECONDS); out.delete() }; throw e }
        finally { runCatching { Runtime.getRuntime().removeShutdownHook(end) }; note.delete() }
    }
    private val HEVC = Regex("(?i)hevc|hev1|hvc1|h\\.?265")

    /** What was left behind when the app or the computer went off in the middle. */
    fun clean() { runCatching { if (!note.exists()) return; val (pid, part) = note.readLines()
        ProcessHandle.of(pid.toLong()).ifPresent { h -> if (h.info().command().orElse("").startsWith(folder.path)) { h.destroyForcibly(); h.onExit().get(5, TimeUnit.SECONDS) } }
        File(part).takeIf { it.name.endsWith(PART) }?.delete(); note.delete() } }

    @Suppress("FunctionName") private interface Nt : StdCallLibrary { fun NtSuspendProcess(p: WinNT.HANDLE): Int; fun NtResumeProcess(p: WinNT.HANDLE): Int }
    private val nt by lazy { com.sun.jna.Native.load("ntdll", Nt::class.java) }
    private fun run(vararg a: String) { runCatching { ProcessBuilder(*a).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor(3, TimeUnit.SECONDS) } }
    private fun open(p: Process, f: (WinNT.HANDLE) -> Unit) { val k = Kernel32.INSTANCE; val h = k.OpenProcess(0x0A00, false, p.pid().toInt()) ?: return; try { f(h) } finally { k.CloseHandle(h) } }
    private fun calm(p: Process) { if (WINDOWS) runCatching { open(p) { Kernel32.INSTANCE.SetPriorityClass(it, WinDef.DWORD(0x40)) } } else run("renice", "-n", "19", "-p", "${p.pid()}") }
    private fun pause(p: Process, on: Boolean) { if (WINDOWS) runCatching { open(p) { if (on) nt.NtSuspendProcess(it) else nt.NtResumeProcess(it) } } else run("kill", if (on) "-STOP" else "-CONT", "${p.pid()}") }
}
