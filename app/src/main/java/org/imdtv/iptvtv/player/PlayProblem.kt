package org.imdtv.iptvtv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.source.uiText

/** libmpv only tells the status in words; [status] is the first of its kind (400, 500) when it gives no more. */
class RefusedException(val status: Int) : java.io.IOException("HTTP $status")

/** Why something doesn't play, in words for the viewer (after Nyx Player). [comesBack]: it may pass by itself, so it is tried again. */
enum class PlayProblem(@StringRes val title: Int, @StringRes val body: Int, val comesBack: Boolean = false) {
    TOO_MANY(R.string.err_many, R.string.err_many_body, true),
    REFUSED(R.string.err_refused, R.string.err_refused_body),
    GONE(R.string.err_gone, R.string.err_gone_body),
    SERVER(R.string.err_server, R.string.err_server_body, true),
    NO_ANSWER(R.string.err_network, R.string.err_network_body, true),
    NO_VIDEO(R.string.live_err_no_video, R.string.err_no_video_body, true),
    FORMAT(R.string.err_format, R.string.err_format_body),
    UNKNOWN(R.string.err_unknown, R.string.err_unknown_body),
}

/** The answer's HTTP status, when it was the server that said no. */
@OptIn(UnstableApi::class)
internal fun httpStatus(e: PlaybackException): Int? = generateSequence<Throwable>(e) { it.cause }.take(10).firstNotNullOfOrNull {
    when (it) { is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException -> it.responseCode; is RefusedException -> it.status; is NotTsException -> it.status?.takeIf { s -> s >= 400 }; else -> null }
}

@OptIn(UnstableApi::class)
internal fun playProblem(e: PlaybackException): PlayProblem {
    val causes = generateSequence<Throwable>(e) { it.cause }.take(10).toList()
    when (httpStatus(e)) {
        458, 460, 429, 509 -> return PlayProblem.TOO_MANY // 458, 460: IPTV panels' own numbers for it
        404, 410 -> return PlayProblem.GONE
        in 400..499 -> return PlayProblem.REFUSED
        in 500..599 -> return PlayProblem.SERVER
    }
    return when {
        causes.any { it is NotTsException } -> PlayProblem.NO_VIDEO
        causes.any { it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.NoRouteToHostException || it is java.net.SocketTimeoutException } -> PlayProblem.NO_ANSWER
        e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> PlayProblem.REFUSED
        e.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> PlayProblem.GONE
        e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT || e.errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> PlayProblem.NO_ANSWER
        e.errorCode in 3000..5999 -> PlayProblem.FORMAT
        else -> PlayProblem.UNKNOWN
    }
}

/** What the player shows for an error. [code]: small, for asking for help; empty when [title] says it all. */
class PlayTrouble(val title: String, val body: String, val code: String)

/** A message made for the user (a VPN that is down, bad DRM data) is said as it is; the rest by its [PlayProblem]. */
fun playTrouble(context: Context, e: PlaybackException): PlayTrouble {
    ownText(context, e)?.let { return PlayTrouble(it, "", "") }
    val p = playProblem(e)
    return PlayTrouble(context.getString(p.title), context.getString(p.body), httpStatus(e)?.let { "HTTP $it" } ?: e.errorCodeName.removePrefix("ERROR_CODE_"))
}

private fun ownText(context: Context, e: PlaybackException): String? = (e.cause as? StreamProblem)?.message
    ?: generateSequence<Throwable>(e) { it.cause }.filterIsInstance<org.imdtv.iptvtv.data.vpn.VpnException>().firstOrNull()?.uiText(context)
    ?: if (e.errorCode in 6000..6999) context.getString(R.string.live_err_drm, e.errorCodeName) else null

/** The same in one line, for the small players. */
fun playErrorText(context: Context, e: PlaybackException): String = ownText(context, e) ?: context.getString(playProblem(e).title)

/**
 * Whether the device keeps up with the video. Looked at every few seconds; two bad stretches in a row = it doesn't. A single one
 * is often something else (a menu opening, the network, a channel starting). The limits are Nyx Player's.
 */
internal class LoadWatch {
    private var drops = 0L; private var shown = 0L; private var pos = 0L; private var wall = 0L
    private var seen = false; private var bad = 0

    fun reset() { seen = false; bad = 0 }

    /** [drops], [shown]: pictures so far; [speed]: as asked for. Call [reset] instead when it isn't simply playing. */
    fun update(drops: Long, shown: Long, positionMs: Long, wallMs: Long, speed: Float = 1f): Boolean {
        val d = drops - this.drops; val s = shown - this.shown; val p = positionMs - pos; val w = wallMs - wall
        val had = seen
        this.drops = drops; this.shown = shown; pos = positionMs; wall = wallMs; seen = true
        // Started anew, moved to another place, or too short to tell.
        if (!had || w < 2_000 || d < 0 || s < 0 || p < 0 || p > w * speed * 2) { bad = 0; return false }
        val total = d + s
        bad = if (total >= 20 && d > total * .15 || p < w * speed * .85) bad + 1 else 0
        return bad >= 2
    }
}
