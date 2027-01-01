package org.imdtv.iptvtv.player

/** How long a channel took to start, in ms, and where: until the provider's first bytes, until enough of the stream was there, and until the picture showed. */
data class ZapTime(val total: Long, val provider: Long?, val stream: Long?, val device: Long?, /** It had been opened beforehand. */ val ready: Boolean)

/** Takes the time of each channel change. Any thread. */
class ZapClock(private val now: () -> Long) {
    private var began = 0L // 0 = nothing being timed
    private var bytes = 0L
    private var played = 0L
    private var shown = 0L
    private var fromReady = false
    private val last = ArrayDeque<Long>()

    @Synchronized fun start(asked: Long = now()) { began = asked; bytes = 0; played = 0; shown = 0; fromReady = false }
    @Synchronized fun cancel() { began = 0 }
    @Synchronized fun ready() { if (began > 0) { fromReady = true; bytes = now() } }
    fun firstBytes() { if (bytes == 0L) synchronized(this) { if (began > 0 && bytes == 0L) bytes = now() } }
    /** Enough is loaded to play. */
    @Synchronized fun plays(): ZapTime? { if (began > 0 && played == 0L) played = now(); return done() }
    @Synchronized fun picture(): ZapTime? { if (began > 0 && shown == 0L) shown = now(); return done() }

    private fun done(): ZapTime? {
        if (began == 0L || played == 0L || shown == 0L) return null
        val end = maxOf(played, shown)
        val b = bytes.takeIf { it in began..end }
        return ZapTime(end - began, b?.minus(began), b?.let { (played - it).coerceAtLeast(0) }, b?.let { end - maxOf(played, it) }, fromReady).also {
            began = 0
            if (it.total < MAX_MS) { last.addLast(it.total); if (last.size > 10) last.removeFirst() }
        }
    }
    /** Of the last ten changes; null = none yet. */
    @get:Synchronized val average: Long? get() = if (last.isEmpty()) null else last.sum() / last.size

    private companion object { const val MAX_MS = 60_000L } // the app slept in between
}
