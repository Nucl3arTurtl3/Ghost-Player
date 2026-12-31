package org.imdtv.iptvtv.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.data.db.ChannelCheckEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.StreamState

/** Why a channel didn't play, as far as it may not be the channel's own fault. */
enum class Trouble { NONE, /** Its server didn't answer. */ NO_ANSWER, /** The server said no: too many streams at once, or the login. */ REFUSED }

/** One channel opened and looked at. [sawPicture]: a picture that isn't black was read back, so this device can tell. */
data class Probed(val state: StreamState, val height: Int = 0, val fps: Int = 0, val trouble: Trouble = Trouble.NONE, val sawPicture: Boolean = false)

enum class CheckPhase { ASKING, RUNNING, DONE, /** One server stopped answering or refuses. */ SERVER, /** A recording has the login's only connection. */ BUSY, OFFLINE }

/** Check Channels, as its page shows it. [done]: the latest first. */
data class CheckRun(val title: String, val channels: List<ChannelEntity>, val phase: CheckPhase = CheckPhase.ASKING, val at: Int = 0, val skipped: Int = 0,
                    val done: List<Pair<ChannelEntity, ChannelCheckEntity>> = emptyList(),
                    /** Movies, dressed up as channels: Check Movies. */ val films: Boolean = false) {
    val current: ChannelEntity? get() = channels.getOrNull(at).takeIf { phase == CheckPhase.RUNNING }
}

/**
 * Opens channels one at a time and saves what each of them sends. One at a time because most logins allow a single stream.
 * A server that goes down or shuts the app out halfway must not leave every channel after it marked as not working.
 */
class ChannelCheck(
    private val scope: CoroutineScope,
    /** Null = left out: locked by parental controls, or nothing that is live. */ private val probe: suspend (ChannelEntity) -> Probed?,
    private val save: suspend (ChannelCheckEntity) -> Unit,
    /** Anything that must stop the run before the next channel. */ private val blocked: suspend (ChannelEntity) -> CheckPhase? = { null },
    /** Whether this device has ever shown it can read the picture back; without that, black means nothing. */
    private val canSee: () -> Boolean = { true }, private val nowCanSee: () -> Unit = {},
    private val pauseMs: Long = 800, private val now: () -> Long = System::currentTimeMillis,
) {
    val run = MutableStateFlow<CheckRun?>(null)
    private var job: Job? = null

    fun ask(title: String, channels: List<ChannelEntity>, films: Boolean = false) { stop(); run.value = CheckRun(title, channels, films = films) }

    fun start(only: List<ChannelEntity>? = null) {
        val r = run.value ?: return
        job?.cancel()
        run.value = CheckRun(r.title, only ?: r.channels, CheckPhase.RUNNING, films = r.films)
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) { work() }
    }

    /** What was found stays; the rest can be checked another time. */
    fun stop() { job?.cancel(); job = null; run.value?.let { if (it.phase == CheckPhase.RUNNING) run.value = it.copy(phase = CheckPhase.DONE) } }
    fun close() { stop(); run.value = null }

    private suspend fun work() {
        val held = ArrayList<Pair<ChannelEntity, ChannelCheckEntity>>() // dead in a row at one server, not saved until something says it is them
        val dark = ArrayList<Pair<ChannelEntity, ChannelCheckEntity>>() // black, before any picture was read back on this device
        var good: ChannelEntity? = null
        fun show(ch: ChannelEntity, c: ChannelCheckEntity) { run.value = run.value?.let { r -> r.copy(done = listOf(ch to c) + r.done.filter { it.first.id != ch.id }) } }
        fun end(p: CheckPhase) { run.value = run.value?.copy(phase = p) }
        suspend fun settle() { held.forEach { save(it.second) }; held.clear() }
        /** Not one picture could be read back: say what is certain, its size. */
        suspend fun settleDark() { dark.forEach { (ch, c) -> val as_ = if (canSee() || c.height == 0) c else c.copy(state = StreamState.OK); save(as_); show(ch, as_) }; dark.clear() }
        try {
            val list = run.value!!.channels
            for ((i, ch) in list.withIndex()) {
                run.value = run.value?.copy(at = i)
                blocked(ch)?.let { settleDark(); return end(it) }
                var p = probe(ch)
                if (p == null) { run.value = run.value?.let { it.copy(skipped = it.skipped + 1) }; continue }
                // The stream before may still count on the server: once more after a while.
                if (p.trouble == Trouble.REFUSED) { delay(REFUSED_MS); p = probe(ch) ?: p }
                blocked(ch)?.takeIf { it == CheckPhase.OFFLINE }?.let { settleDark(); return end(it) } // gone while this one was open: it says nothing
                if (p.sawPicture && !canSee()) { nowCanSee(); settleDark() }
                val c = ChannelCheckEntity(ch.id, p.state, p.height, p.fps, now())
                show(ch, c)
                when {
                    p.state == StreamState.DEAD && p.trouble != Trouble.NONE -> {
                        if (held.isNotEmpty() && host(held[0].first) != host(ch)) settle()
                        held += ch to c
                        if (held.size >= IN_A_ROW) {
                            // Are they dead, or is it the server? One that just played knows.
                            val still = good?.takeIf { host(it) == host(ch) }?.let { delay(REFUSED_MS); probe(it) }
                            if (still == null || still.state == StreamState.DEAD) {
                                val lost = held.mapTo(HashSet()) { it.first.id }
                                run.value = run.value?.let { r -> r.copy(done = r.done.filter { it.first.id !in lost }) }
                                settleDark(); return end(CheckPhase.SERVER)
                            }
                            settle()
                        }
                    }
                    p.state == StreamState.BLACK && !canSee() -> { settle(); dark += ch to c }
                    else -> { settle(); save(c); if (p.state != StreamState.DEAD) good = ch }
                }
                delay(pauseMs)
            }
            settle(); settleDark(); end(CheckPhase.DONE)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        }
    }

    private fun host(ch: ChannelEntity) = ch.streamUrl.substringAfter("://").substringBefore('/').substringAfterLast('@').lowercase()

    companion object { const val IN_A_ROW = 8; const val REFUSED_MS = 4_000L }
}

/** One category's movies to check: [films] with their own ids, [known] marked before, [save] for each one's height (0 = it doesn't play, -1 = no picture). */
class FilmCheck(val title: String, val films: List<ChannelEntity>, val known: Set<Long>, val save: (Long, Int) -> Unit)

/** Codes of a server that turns the viewer away, not of a channel that is gone. */
private val REFUSALS = setOf(401, 403, 407, 429, 451, 456, 458, 461, 462, 509, 512, 513, 884)
internal fun troubleOf(e: Throwable): Trouble {
    val causes = generateSequence(e) { it.cause }.take(10).toList()
    return when {
        causes.any { (it as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode in REFUSALS } -> Trouble.REFUSED
        causes.any { it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.NoRouteToHostException || it is java.net.SocketTimeoutException || it is org.imdtv.iptvtv.data.vpn.VpnException } -> Trouble.NO_ANSWER
        else -> Trouble.NONE
    }
}

/** Looks at what [pm] plays once [open] has set it off; null = [open] wouldn't. As short as it can be: a good channel is known the moment its picture is there. */
internal suspend fun look(pm: PlayerManager, radio: Boolean, protected: Boolean, timeoutMs: Long = 14_000, open: suspend () -> Boolean): Probed? = coroutineScope {
    val failed = CompletableDeferred<Throwable>()
    val errors = launch(start = CoroutineStart.UNDISPATCHED) { pm.errors.collect { e -> if (e != null) failed.complete(e) } }
    try {
        if (!open()) return@coroutineScope null
        pm.fewerRetries()
        var waited = 0L; var playing = 0L; var black = 0L; var soundOnly = 0L
        fun ok(saw: Boolean) = Probed(StreamState.OK, pm.bestHeight() ?: 0, fps(pm.formats.value), sawPicture = saw)
        while (waited < timeoutMs) {
            delay(STEP_MS); waited += STEP_MS
            if (failed.isCompleted) return@coroutineScope Probed(StreamState.DEAD, trouble = troubleOf(failed.await()))
            val f = pm.formats.value
            if (!pm.player.isPlaying) continue
            if (f.height != null) {
                playing += STEP_MS
                val dark = if (protected) null else pm.isBlack()
                when (dark) {
                    false -> return@coroutineScope ok(true)
                    true -> { black += STEP_MS; if (black >= BLACK_MS) return@coroutineScope Probed(StreamState.BLACK, pm.bestHeight() ?: 0, fps(f)) }
                    null -> if (playing >= 2_000) return@coroutineScope ok(false)
                }
            } else if (f.radio) {
                soundOnly += STEP_MS
                if (radio && soundOnly >= 1_000) return@coroutineScope Probed(StreamState.AUDIO)
                if (soundOnly >= BLACK_MS) return@coroutineScope Probed(StreamState.BLACK)
            }
        }
        // Slow, but something came: its size is known, how well it plays isn't.
        if (pm.formats.value.height != null) ok(false) else Probed(StreamState.DEAD, trouble = Trouble.NO_ANSWER)
    } finally { errors.cancel(); pm.stop() }
}

private const val STEP_MS = 250L
private const val BLACK_MS = 5_000L
internal fun fps(f: StreamFormats) = Math.round(f.frameRate ?: f.measuredFrameRate ?: 0f)

/** Nothing brighter than a black screen's own noise. A channel's logo or a clock in the corner is enough to say otherwise. */
internal fun allBlack(px: IntArray): Boolean = px.all { p -> maxOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF) < 28 }
