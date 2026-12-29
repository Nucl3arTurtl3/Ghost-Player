package org.imdtv.iptvtv.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.player.CheckPhase
import org.imdtv.iptvtv.player.CheckRun
import org.imdtv.iptvtv.ui.FormButton
import org.imdtv.iptvtv.ui.MarkTag
import org.imdtv.iptvtv.ui.StreamMark
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.ui.theme.themeBackground

/** Seconds a channel takes, on the slow side: a good one is known as soon as its picture is there, one that doesn't answer takes the longest. */
private const val SECONDS_EACH = 6
private const val FILM_SECONDS = 8

/** Check Channels: asks first, then shows the channel being looked at and what was found so far. The same page on a TV and a phone. */
@Composable
fun CheckScreen(live: LiveViewModel, phone: Boolean, onClose: () -> Unit) {
    val run by live.check.run.collectAsState()
    // Nothing to show (the page was made anew): not an empty page.
    val r = run ?: return LaunchedEffect(Unit) { onClose() }
    val c = LocalTheme.current.colors
    val first = remember { FocusRequester() }
    LaunchedEffect(r.phase) { withFrameNanos { }; runCatching { first.requestFocus() } }
    // The box's screensaver would end the check halfway.
    val view = LocalView.current
    DisposableEffect(r.phase) { view.keepScreenOn = r.phase == CheckPhase.RUNNING; onDispose { view.keepScreenOn = false } }
    val head = @Composable { Text(stringResource(if (r.films) R.string.check_films_title else R.string.check_title) + if (r.title.isEmpty()) "" else " · ${r.title}", fontSize = if (phone) 22.sp else 26.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val main = @Composable { mod: Modifier -> Column(mod, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (r.phase == CheckPhase.RUNNING) Now(live, r)
        else Text(stringResource(when (r.phase) { CheckPhase.DONE -> R.string.check_done; CheckPhase.SERVER -> R.string.check_server; CheckPhase.BUSY -> R.string.check_busy; CheckPhase.OFFLINE -> R.string.check_offline; else -> if (r.films) R.string.check_films_expl else R.string.check_expl }),
            fontSize = 16.sp, lineHeight = 22.sp, color = Color.White)
        if (r.phase != CheckPhase.ASKING) Counts(r)
        when (r.phase) {
            CheckPhase.ASKING -> {
                Text(stringResource(if (r.films) R.string.check_films_ask else R.string.check_ask, r.channels.size, (r.channels.size * (if (r.films) FILM_SECONDS else SECONDS_EACH) + 59) / 60), fontSize = 14.sp, lineHeight = 20.sp, color = c.muted)
                val left by produceState<List<org.imdtv.iptvtv.data.db.ChannelEntity>?>(null, r) { val known = live.checkedBefore(); value = r.channels.filter { it.id !in known } }
                FormButton(stringResource(R.string.check_all), Modifier.focusRequester(first)) { live.check.start() }
                left?.takeIf { it.isNotEmpty() && it.size < r.channels.size }?.let { l -> FormButton(stringResource(R.string.check_new, l.size)) { live.check.start(l) } }
                FormButton(stringResource(R.string.live_cancel), onClick = onClose)
            }
            CheckPhase.RUNNING -> FormButton(stringResource(R.string.still_no), Modifier.focusRequester(first)) { live.check.stop() }
            else -> FormButton(stringResource(R.string.sports_channels_done), Modifier.focusRequester(first), onClick = onClose)
        }
    } }
    if (phone) Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { head(); main(Modifier.fillMaxWidth()); Found(live, r, Modifier.weight(1f).fillMaxWidth()) }
    else Column(Modifier.fillMaxSize().themeBackground(c.vodBg).padding(horizontal = 50.dp, vertical = 30.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        head()
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) { main(Modifier.width(430.dp)); Found(live, r, Modifier.weight(1f).fillMaxHeight()) }
    }
}

/** The channel open now: its picture, name and how far along the check is. */
@Composable
private fun Now(live: LiveViewModel, r: CheckRun) {
    val strip by live.strip.collectAsState()
    val pm = remember { live.checkPlayer() }
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).background(Color.Black)) { org.imdtv.iptvtv.ui.phone.Video(pm, Modifier.fillMaxSize()) }
    Row {
        Text(r.current?.displayName(strip).orEmpty(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(stringResource(R.string.check_progress, r.at + 1, r.channels.size), fontSize = 14.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(start = 12.dp))
    }
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(r.at / r.channels.size.toFloat()).background(LocalTheme.current.colors.accent)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Counts(r: CheckRun) {
    val n = remember(r.done) { r.done.groupingBy { StreamMark.of(it.second) }.eachCount() }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StreamMark.entries.forEach { m -> n[m]?.let { k -> Row(verticalAlignment = Alignment.CenterVertically) { MarkTag(m, size = 11.sp); Text("$k", fontSize = 14.sp, color = Color.White, modifier = Modifier.padding(start = 6.dp)) } } }
    }
    if (r.skipped > 0) Text(stringResource(if (r.films) R.string.check_films_skipped else R.string.check_skipped, r.skipped), fontSize = 13.sp, color = LocalTheme.current.colors.muted)
}

@Composable
private fun Found(live: LiveViewModel, r: CheckRun, modifier: Modifier) {
    val strip by live.strip.collectAsState()
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(r.done, key = { it.first.id }) { (ch, k) ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(LocalTheme.current.colors.cell).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(ch.displayName(strip), fontSize = 14.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (k.fps > 0) Text("${k.fps} FPS", fontSize = 12.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(horizontal = 10.dp))
                StreamMark.of(k)?.let { m ->
                    if (m == StreamMark.DEAD || m == StreamMark.BLACK) Text(stringResource(if (m == StreamMark.DEAD) R.string.check_dead else R.string.check_black), fontSize = 12.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(horizontal = 10.dp))
                    MarkTag(m, size = 11.sp)
                }
            }
        }
    }
}
