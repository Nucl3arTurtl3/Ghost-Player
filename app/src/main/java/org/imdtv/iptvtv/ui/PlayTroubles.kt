package org.imdtv.iptvtv.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.player.PlayTrouble
import org.imdtv.iptvtv.player.PlayerManager
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.ui.vod.VersionChoice
import org.imdtv.iptvtv.ui.vod.VodViewModel

private val PANEL = RoundedCornerShape(16.dp)

@Composable
private fun Panel(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) = Column(
    modifier.widthIn(max = 460.dp).clip(PANEL).background(Color(0xFF101A1D)).border(1.dp, Color(0x33FFFFFF), PANEL).padding(horizontal = 24.dp, vertical = 18.dp),
    horizontalAlignment = Alignment.CenterHorizontally, content = content)

/** On a TV the remote's OK does it, so the button says so; a finger can tap it. */
@Composable
private fun Action(text: String, onClick: () -> Unit) = Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.Black,
    modifier = Modifier.padding(top = 14.dp).clip(RoundedCornerShape(10.dp)).background(LocalTheme.current.colors.accent).onTouchTap { onClick() }.padding(horizontal = 20.dp, vertical = 10.dp))

/** Why [name] doesn't play, when it is tried again, and Retry Now. [tv]: OK retries; [menu]: OK held opens the channel's menu. */
@Composable
internal fun PlayTroublePanel(player: PlayerManager, name: String, trouble: PlayTrouble, tv: Boolean, modifier: Modifier = Modifier, menu: Boolean = false) = Panel(modifier) {
    val at by player.nextTry.collectAsState()
    val buffering by player.buffering.collectAsState()
    val left by produceState(0L, at) { while (true) { value = at?.let { ((it - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0) } ?: 0; delay(250) } }
    Text(name, fontSize = 13.sp, color = Color.White.copy(alpha = .7f), textAlign = TextAlign.Center, maxLines = 1)
    Text(trouble.title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    if (trouble.body.isNotEmpty()) Text(trouble.body, fontSize = 14.sp, lineHeight = 19.sp, color = Color.White.copy(alpha = .85f), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
    if (buffering || left > 0) Text(if (buffering) stringResource(R.string.err_trying) else stringResource(R.string.err_again_in, left.toInt()), fontSize = 13.sp,
        color = LocalTheme.current.colors.accent, modifier = Modifier.padding(top = 10.dp))
    Action(stringResource(if (tv) R.string.err_retry_ok else R.string.err_retry)) { player.retryNow() }
    if (menu) Text(stringResource(R.string.err_hold_ok), fontSize = 12.sp, color = Color.White.copy(alpha = .6f), modifier = Modifier.padding(top = 8.dp))
    if (trouble.code.isNotEmpty()) Text(trouble.code, fontSize = 10.sp, color = Color.White.copy(alpha = .45f), modifier = Modifier.padding(top = 8.dp))
}

/** What to offer when the device can't keep up with [url]: the lower qualities there are (none for a channel). */
internal class TooSlow(val url: String, val lower: List<VersionChoice>)

@Composable
internal fun rememberTooSlow(player: PlayerManager, vod: VodViewModel?): TooSlow? {
    val url by player.tooSlow.collectAsState()
    val found by produceState<TooSlow?>(null, url) {
        value = null
        val u = url ?: return@produceState
        value = TooSlow(u, vod?.lowerThan(u).orEmpty())
        // Long enough to read; with something to choose, a while longer.
        delay(if (value!!.lower.isEmpty()) 12_000 else 25_000)
        if (player.tooSlow.value == u) player.tooSlow.value = null
    }
    return found?.takeIf { it.url == url }
}

@Composable
internal fun TooSlowPanel(slow: TooSlow, live: Boolean, tv: Boolean, modifier: Modifier = Modifier, onChoose: () -> Unit) = Panel(modifier) {
    Text(stringResource(R.string.slow_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center)
    Text(stringResource(R.string.slow_body) + if (live) " " + stringResource(R.string.slow_channel) else "", fontSize = 14.sp, lineHeight = 19.sp,
        color = Color.White.copy(alpha = .85f), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    if (slow.lower.isNotEmpty()) Action(stringResource(if (tv) R.string.slow_lower_ok else R.string.slow_lower), onChoose)
}

/** The lower qualities to pick from; the one picked goes on from the same place. */
@Composable
internal fun LowerQualityMenu(player: PlayerManager, vod: VodViewModel, title: String, slow: TooSlow, onDone: () -> Unit) =
    org.imdtv.iptvtv.ui.vod.QualityMenu(title, null, slow.lower, 0, onDone) { c ->
        onDone()
        if (player.playingUrl.value == slow.url) vod.play(c.url, c.item, c.episode, startMs = player.player.currentPosition)
    }
