package tv.ghostcable.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.imdtv.iptvtv.data.source.FileInfo
import org.imdtv.iptvtv.data.source.Sound
import org.imdtv.iptvtv.data.source.StreamRequest
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.embedded.videosurface.CallbackVideoSurface
import uk.co.caprica.vlcj.player.embedded.videosurface.VideoSurfaceAdapters
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

data class Track(val id: Int, val name: String)
/** Why something doesn't play, in words for the viewer: the Android app's own texts. */
data class Trouble(val title: String, val body: String)
enum class PlayState { IDLE, LOADING, PLAYING, PAUSED, ENDED, FAILED }

/**
 * VLC's engine, drawing into the app's own window. Every VLC call runs on [work], one at a time: VLC may hang if called from its own events.
 * What the screen shows is written on the UI thread.
 */
class Player(volume: Int, private val hardware: Boolean, /** One of several pictures at once: at most this many lines, and a sound level of its own. */ private val tile: Int? = null, night: Boolean = false) {
    var state by mutableStateOf(PlayState.IDLE); private set
    var position by mutableStateOf(0L); private set
    var length by mutableStateOf(0L); private set
    var volume by mutableStateOf(volume); private set
    var muted by mutableStateOf(false); private set
    var audio by mutableStateOf(emptyList<Track>()); private set
    var subtitles by mutableStateOf(emptyList<Track>()); private set
    var audioNow by mutableStateOf(-1); private set
    var subtitleNow by mutableStateOf(-1); private set
    /** Width over height as it should look: older channels are stored squeezed. */
    var aspect by mutableStateOf(16f / 9); private set
    var picture by mutableStateOf(""); private set
    /** Counts up with each picture, so the screen draws it. */
    var frame by mutableStateOf(0L); private set
    var trouble by mutableStateOf<Trouble?>(null); private set
    /** The song a radio station says is playing. */
    var song by mutableStateOf<String?>(null); private set
    /** The picture's height as sold: a wide film of 1920×800 counts as 1080. */
    var lines by mutableStateOf(0); private set
    /** Milliseconds later (+) or earlier (−) than sent. */
    var audioDelay by mutableStateOf(0L); private set
    var subtitleDelay by mutableStateOf(0L); private set
    var speed by mutableStateOf(1f); private set
    /** The last picture stays while the next channel loads. */
    var keepPicture = true
    /** No VLC engine: nothing can play. */
    var broken by mutableStateOf<String?>(null); private set

    private val work = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "vlc").apply { isDaemon = true } }
    private var factory: MediaPlayerFactory? = null
    private var player: uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer? = null
    /** Finds out which address to use, which can take seconds: [work] mustn't wait for it. */
    private val ready = Executors.newCachedThreadPool { r -> Thread(r, "address").apply { isDaemon = true } }
    private var onEnd: () -> Unit = {}
    private var request: StreamRequest? = null
    /** Other links to the same thing, tried when the first gives no picture. */
    private var others = emptyList<StreamRequest>()
    private var before = 0L
    private var live = false
    private var tries = 0
    /** Grows with each play and stop: late news about an earlier stream is dropped. */
    @Volatile private var turn = 0L
    /** The turn VLC is really on: its events and pictures belong to it. */
    @Volatile private var opened = 0L
    private val lock = Any()
    private var image: Image? = null
    private var bytes = ByteArray(0)
    @Volatile var frames = 0L; private set

    private fun ui(f: () -> Unit) = SwingUtilities.invokeLater(f)
    private fun ui(of: Long, f: () -> Unit) = SwingUtilities.invokeLater { if (of == turn) f() }

    init {
        work.execute {
            try {
                vlcFolder()
                engine()
                log("VLC ${factory!!.application().version()}")
                work.scheduleWithFixedDelay({ runCatching(::watch) }, 500, 500, TimeUnit.MILLISECONDS)
            } catch (e: java.util.concurrent.RejectedExecutionException) { /* closed again at once */ } catch (e: Throwable) { log("VLC did not start: $e"); ui { broken = if (WINDOWS) "The video engine didn't start. Installing the app again usually fixes this." else "The video engine wasn't found. Install VLC from your software store and open the app again." } }
        }
    }

    /** VLC itself, with its settings; some of them, Night Mode among them, it only takes at its start. */
    private fun engine() {
        val f = MediaPlayerFactory(null as uk.co.caprica.vlcj.factory.discovery.NativeDiscovery?, "--no-video-title-show", "--no-osd", "--no-stats", "--no-snapshot-preview", "--quiet",
            "--network-caching=1500", if (hardware) "--avcodec-hw=any" else "--avcodec-hw=none",
            // Windows' newer way has one sound level for a whole app.
            *(if (tile != null && WINDOWS) arrayOf("--aout=directsound") else emptyArray()), *(if (nightNow) NIGHT else emptyArray()))
        factory = f
        player = f.mediaPlayers().newEmbeddedMediaPlayer().also { p ->
            p.videoSurface().set(CallbackVideoSurface(Format(tile ?: 1440), ::draw, true, VideoSurfaceAdapters.getVideoSurfaceAdapter()))
            p.events().addMediaPlayerEventListener(Events())
        }
    }
    private var nightNow = night
    /** Quiet voices louder, loud moments softer. VLC begins again for it, and what plays goes on where it was after a second or so. */
    fun nightMode(on: Boolean) {
        val t = turn; val at = if (live) 0 else position; val paused = state == PlayState.PAUSED
        work.execute {
            if (nightNow == on) return@execute
            nightNow = on; if (factory == null) return@execute
            opened = -1 // its last words don't count
            runCatching { player?.controls()?.stop(); player?.release(); factory?.release() }; player = null
            try { engine() } catch (e: Throwable) { log("VLC did not start again: $e"); return@execute }
            val r = request; if (r != null && t == turn) { opened = t; ui(t) { state = PlayState.LOADING }; open(r, at, paused) }
            if (muted) player?.audio()?.isMute = true
        }
    }

    /** Plays [r] from [from] ms; a live stream that stops is opened again. [ended] is called when a film or episode is over. */
    fun play(r: StreamRequest, live: Boolean, from: Long = 0, others: List<StreamRequest> = emptyList(), ended: () -> Unit = {}) {
        val t = ++turn; source = r
        val hold = keepPicture && live && this.wasLive && state != PlayState.IDLE && state != PlayState.FAILED
        wasLive = live
        state = PlayState.LOADING; position = from; length = 0; audio = emptyList(); subtitles = emptyList(); audioNow = -1; subtitleNow = -1; picture = ""; lines = 0
        trouble = null; song = null; audioDelay = 0; subtitleDelay = 0; speed = 1f
        onEnd = ended
        // Not for ever: a channel that never comes mustn't look like the last one.
        if (hold) { val f = frames; work.schedule({ if (t == turn && frames == f) ui(t) { clear() } }, 5, TimeUnit.SECONDS) } else clear()
        work.execute { if (t == turn) { request = r; this.others = others; before = frames; this.live = live; tries = 0; opened = t; open(r, from) } }
    }

    private var wasLive = false
    /** What was asked for last. */ var source: StreamRequest? = null; private set

    /** What a film's or episode's file says of itself, without playing it: VLC opens its beginning. VLC doesn't say whether it is HDR. */
    suspend fun read(r: StreamRequest): FileInfo? {
        val url = withContext(Dispatchers.IO) { Net.forVlc(r) }
        val done = CompletableDeferred<FileInfo?>()
        var media: uk.co.caprica.vlcj.media.Media? = null
        val size = withContext(Dispatchers.IO) { runCatching { sizeOf(r) }.getOrNull() }
        work.execute { try {
            val m = factory!!.media().newMedia(url, *optionsOf(r).toTypedArray()); media = m
            m.events().addMediaEventListener(object : uk.co.caprica.vlcj.media.MediaEventAdapter() {
                // On VLC's own thread, where it mustn't be asked anything.
                override fun mediaParsedChanged(x: uk.co.caprica.vlcj.media.Media, s: uk.co.caprica.vlcj.media.MediaParsedStatus) { work.execute { if (!done.isCompleted) done.complete(runCatching { facts(m, size) }.getOrNull()) } }
            })
            if (!m.parsing().parse(20_000, uk.co.caprica.vlcj.media.ParseFlag.PARSE_NETWORK)) done.complete(null)
        } catch (e: Throwable) { done.complete(null) } }
        try { return withTimeoutOrNull(22_000) { done.await() } } finally { done.complete(null); work.execute { runCatching { media?.parsing()?.stop(); media?.release() } } }
    }
    private fun facts(m: uk.co.caprica.vlcj.media.Media, size: Long?): FileInfo? {
        val i = m.info() ?: return null; val v = i.videoTracks().firstOrNull()
        val sounds = i.audioTracks().map { Sound(it.codecName().trim(), it.channels().takeIf { n -> n > 0 }, it.language()) }
        if (v == null && sounds.isEmpty()) return null
        return FileInfo(v?.width()?.takeIf { it > 0 }, v?.height()?.takeIf { it > 0 }, v?.takeIf { it.frameRate() > 0 && it.frameRateBase() > 0 }?.let { it.frameRate().toDouble() / it.frameRateBase() }, v?.codecName()?.trim(), null,
            sounds, i.textTracks().mapNotNull { it.language() }, size, seconds = (i.duration() / 1000).toInt().takeIf { it > 0 })
    }
    private fun sizeOf(r: StreamRequest): Long? = Net.client(r.vpnId).newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
        .newCall(okhttp3.Request.Builder().url(r.url).header("Range", "bytes=0-0").apply { r.headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { a ->
            if (!a.isSuccessful) null else if (a.code == 206) a.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() else a.body!!.contentLength().takeIf { it > 0 } }

    private fun open(r: StreamRequest, from: Long, still: Boolean = false) {
        val t = turn
        ready.execute {
            val url = try { Net.forVlc(r) } catch (e: Exception) { log("Address: ${e.javaClass.simpleName}")
                // Never around the VPN.
                if (r.vpnId.isNotEmpty()) { ui(t) { trouble = troubleOf(e); clear(); state = PlayState.FAILED }; return@execute }
                r.url }
            if (t == turn) runCatching { work.execute { if (t == turn) open(r, url, from, still) } }
        }
    }
    private fun open(r: StreamRequest, url: String, from: Long, still: Boolean) {
        val options = optionsOf(r) + (if (from > 0) listOf(":start-time=${from / 1000.0}") else emptyList()) + if (still) listOf(":start-paused") else emptyList()
        player?.media()?.play(url, *options.toTypedArray())
        player?.audio()?.setVolume(volume); if (tile != null) player?.audio()?.isMute = muted
    }

    private fun optionsOf(r: StreamRequest) = buildList {
        r.headers["User-Agent"]?.let { add(":http-user-agent=$it") }
        r.headers["Referer"]?.let { add(":http-referrer=$it") }
        add(":http-reconnect")
    }

    fun stop() { turn++; state = PlayState.IDLE; onEnd = {}; clear(); work.execute { request = null; player?.controls()?.stop() } }
    fun toggle() { if (state == PlayState.FAILED || state == PlayState.ENDED) return retry(); work.execute { player?.controls()?.pause() } }
    fun retry() { val t = turn; val at = if (state == PlayState.ENDED) 0 else position; state = PlayState.LOADING; work.execute { if (t == turn) { tries = 0; request?.let { open(it, if (live) 0 else at) } } } }
    fun seek(ms: Long) { val to = ms.coerceIn(0, (length - 2000).coerceAtLeast(0)); position = to; work.execute { player?.controls()?.setTime(to) } }
    fun changeVolume(v: Int) { volume = v.coerceIn(0, 100); muted = false; work.execute { player?.audio()?.isMute = false; player?.audio()?.setVolume(volume) } }
    /** VLC itself is silent, whatever was asked of it. */
    val silent: Boolean get() = player?.audio()?.isMute == true
    /** A tile's own: heard or not, whatever the volume. */
    fun heard(on: Boolean) { muted = !on; work.execute { player?.audio()?.isMute = !on } }
    fun level(v: Int) { volume = v; work.execute { player?.audio()?.setVolume(v) } }
    fun mute() { muted = !muted; val m = muted; work.execute { player?.audio()?.isMute = m } }
    fun chooseAudio(id: Int) { audioNow = id; work.execute { player?.audio()?.setTrack(id) } }
    fun chooseSubtitle(id: Int) { subtitleNow = id; work.execute { player?.subpictures()?.setTrack(id) } }
    fun delayAudio(ms: Long) { audioDelay = ms; work.execute { player?.audio()?.setDelay(ms * 1000) } }
    fun delaySubtitle(ms: Long) { subtitleDelay = ms; work.execute { player?.subpictures()?.setDelay(ms * 1000) } }
    fun changeSpeed(x: Float) { speed = x; work.execute { player?.controls()?.setRate(x) } }
    fun close() { turn++; work.execute { runCatching { player?.controls()?.stop(); player?.release(); factory?.release() } }; work.shutdown(); work.awaitTermination(3, TimeUnit.SECONDS) }

    /** Twice a second: the place, the tracks, and the sound level, which VLC only takes once sound has started. */
    private fun watch() {
        val p = player ?: return; val t = turn
        if (!p.status().isPlaying) return
        val at = p.status().time(); val len = p.status().length()
        if (!muted && p.audio().volume() != volume) p.audio().setVolume(volume)
        if (tile != null && p.audio().isMute != muted) p.audio().isMute = muted
        fun list(l: List<uk.co.caprica.vlcj.player.base.TrackDescription>) = l.map { Track(it.id(), it.description()) }
        val a = list(p.audio().trackDescriptions()).filter { it.id >= 0 }; val s = list(p.subpictures().trackDescriptions()).filter { it.id >= 0 }
        val an = p.audio().track(); val sn = p.subpictures().track()
        val v = p.media().info()?.videoTracks()?.firstOrNull()
        val on = p.media().meta()?.get(uk.co.caprica.vlcj.media.Meta.NOW_PLAYING)
        ui(t) {
            position = at; length = if (live) 0 else len; audio = a; subtitles = s; audioNow = an; subtitleNow = sn
            song = on
            if (v != null && v.width() > 0 && v.height() > 0) {
                val pixel = if (v.sampleAspectRatio() > 0 && v.sampleAspectRatioBase() > 0) v.sampleAspectRatio().toFloat() / v.sampleAspectRatioBase() else 1f
                aspect = (v.width() * pixel / v.height()).coerceIn(.4f, 4f); picture = "${v.width()}×${v.height()}"; lines = maxOf(v.height(), v.width() * 9 / 16)
            }
        }
    }

    private inner class Events : MediaPlayerEventAdapter() {
        override fun playing(m: MediaPlayer) { val t = opened; if (tile != null) work.execute { player?.audio()?.isMute = muted }; ui(t) { state = PlayState.PLAYING } }
        override fun paused(m: MediaPlayer) { val t = opened; ui(t) { state = PlayState.PAUSED } }
        override fun finished(m: MediaPlayer) { val t = opened; work.execute { if (t == turn) over(false) } }
        override fun error(m: MediaPlayer) { val t = opened; work.execute { if (t == turn) over(true) } }
    }

    /** A stream stopped: live ones are opened again, 5 times over about half a minute, as providers drop them now and then. */
    private fun over(failed: Boolean) {
        others.firstOrNull()?.takeIf { frames == before }?.let { n -> others = others.drop(1); request = n; open(n, 0); return }
        val r = request ?: return; val t = turn
        if (!live && !failed) { ui(t) { state = PlayState.ENDED; onEnd() }; return }
        if (tries >= if (live) 5 else 1) { log("Stream gave up: ${safeUrl(r.url)}"); 
            val why = whyNot(r); ui(t) { trouble = why; clear(); state = PlayState.FAILED }; return }
        tries++
        ui(t) { state = PlayState.LOADING; }
        val seen = frames; val from = if (live) 0 else position
        work.schedule({ if (t == turn) open(r, from) }, minOf(tries * 2L, 8), TimeUnit.SECONDS)
        // It ran for a while after opening again: the next drop gets its own tries.
        work.schedule({ if (t == turn && frames > seen + 500) tries = 0 }, 60, TimeUnit.SECONDS)
    }

    /** VLC only says that it failed: the server is asked once more, for its reason. */
    private fun whyNot(r: StreamRequest): Trouble {
        val url = r.url
        if (!url.startsWith("http")) return Trouble("This doesn't play right now", "Try again, or pick something else.")
        val code = try {
            Net.client(r.vpnId).newBuilder().callTimeout(if (r.vpnId.isEmpty()) 10 else 25, TimeUnit.SECONDS).build().newCall(okhttp3.Request.Builder().url(url).header("Range", "bytes=0-1").build()).execute().use { it.code }
        } catch (e: org.imdtv.iptvtv.data.vpn.VpnException) { return troubleOf(e) } catch (e: Exception) { return Trouble("No answer from the provider", "Check your internet connection. If other channels play, this one is down for now.") }
        return troubleOf(code)
    }

    /** The size VLC should hand over: the picture's own, at most 1440 lines, which keeps 4K smooth, and fewer for a tile. */
    private class Format(private val most: Int) : BufferFormatCallback {
        override fun getBufferFormat(w: Int, h: Int): BufferFormat {
            val k = minOf(1.0, most * 16.0 / 9 / w, most.toDouble() / h)
            val x = (w * k).toInt() and 1.inv(); val y = (h * k).toInt() and 1.inv()
            return BufferFormat("RV32", x, y, intArrayOf(x * 4), intArrayOf(y))
        }
        override fun allocatedBuffers(b: Array<out ByteBuffer>) {}
    }

    private fun draw(m: MediaPlayer, b: Array<out ByteBuffer>, f: BufferFormat) {
        val n = f.width * f.height * 4
        val t = opened
        synchronized(lock) {
            if (bytes.size != n) bytes = ByteArray(n)
            b[0].rewind(); b[0].get(bytes, 0, n)
            val new = Image.makeRaster(ImageInfo(f.width, f.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), bytes, f.width * 4)
            if (t != turn) { new.close(); return }
            image?.close(); image = new
        }
        frames++
        ui(t) { frame++ }
    }
    private fun clear() { synchronized(lock) { image?.close(); image = null }; frame++ }
    /** The picture on screen is black all over (its edges aside, where some channels have a logo or none). */
    fun isBlack(): Boolean = synchronized(lock) {
        val n = bytes.size / 4; if (n == 0 || image == null) return false
        var bright = 0; var looked = 0; var i = 0
        while (i < n) { val b = i * 4; if (maxOf(bytes[b].toInt() and 255, bytes[b + 1].toInt() and 255, bytes[b + 2].toInt() and 255) > 32) bright++; looked++; i += 997 }
        bright * 200 < looked
    }
    /** Draws the latest picture with [f]; nothing yet = not called. */
    fun withImage(f: (Image) -> Unit) = synchronized(lock) { image?.let(f) }
}

/** Where the VLC is that came with the app (Windows); Linux has its own. */
internal fun vlcFolder() {
    System.getProperty("compose.application.resources.dir")?.let { File(it, "vlc") }?.takeIf { File(it, "libvlc.dll").exists() }?.let { dir ->
        uk.co.caprica.vlcj.binding.support.runtime.RuntimeUtil.getLibVlcLibraryName().let { com.sun.jna.NativeLibrary.addSearchPath(it, dir.path) }
        com.sun.jna.NativeLibrary.addSearchPath(uk.co.caprica.vlcj.binding.support.runtime.RuntimeUtil.getLibVlcCoreLibraryName(), dir.path)
        // libvlc.dll needs libvlccore.dll, which Windows wouldn't look for here.
        com.sun.jna.NativeLibrary.getInstance(uk.co.caprica.vlcj.binding.support.runtime.RuntimeUtil.getLibVlcCoreLibraryName())
    }
}

/** VLC's own compressor for Night Mode: a voice at -40 dB comes up by 12, and nothing that was loud gets louder. */
internal val NIGHT = arrayOf("--audio-filter=compressor", "--compressor-rms-peak=0.1", "--compressor-attack=5", "--compressor-release=400", "--compressor-threshold=-30", "--compressor-ratio=5", "--compressor-knee=4", "--compressor-makeup-gain=12")

private fun troubleOf(e: Exception) = Trouble("This doesn't play right now", (e as? org.imdtv.iptvtv.data.source.UiMessage)?.let(::said) ?: "Try again, or pick something else.")
/** [code]: the HTTP status, 200 when the server does answer. */
fun troubleOf(code: Int): Trouble = when (code) {
    458, 460, 429, 509 -> Trouble("Too many streams at once", "Your provider only allows a few streams at a time. Stop the one on your other device, or wait a moment.")
    404, 410 -> Trouble("This is no longer there", "The provider has taken it away or moved it. Refresh the playlist in Settings, or pick something else.")
    in 400..499 -> Trouble("The provider said no", "Your subscription may have ended, or it doesn't include this. Check the playlist's login in Settings, or ask your provider.")
    in 500..599 -> Trouble("The provider has a problem", "Its server isn't working properly right now. This usually passes by itself.")
    else -> Trouble("This doesn't play right now", "Try again, or pick something else.")
}
