package org.imdtv.iptvtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.player.ZapTime
import org.imdtv.iptvtv.ui.live.LiveViewModel

/** Settings › Get the Next Channel Ready, for as long as a channel is full screen. */
@Composable
internal fun NextReady(vm: LiveViewModel, channel: Long?) {
    val on = vm.settings.collectAsState().value.readyNext
    LaunchedEffect(channel, on) { if (on && channel != null) vm.keepNextReady() else vm.player.dropNext() }
    DisposableEffect(Unit) { onDispose { vm.player.dropNext() } }
}

/** Settings › Time Channel Changes: for a few seconds after each, how long it took and where. */
@Composable
internal fun ZapTimer(vm: LiveViewModel, modifier: Modifier) {
    if (!vm.settings.collectAsState().value.zapTimer) return
    val last by vm.player.zapTime.collectAsState()
    var shown by remember { mutableStateOf<ZapTime?>(null) }
    val old = remember { last } // one from before full screen opened
    LaunchedEffect(last) { shown = last.takeIf { it !== old }; delay(8_000); shown = null }
    shown?.let { Text(zapText(it), fontSize = 14.sp, color = Color.White, modifier = modifier.background(Color(0xCC0A171C), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 6.dp)) }
}

@Composable
private fun zapText(t: ZapTime): String {
    fun s(ms: Long) = "%.1f".format(java.util.Locale.getDefault(), ms / 1000.0)
    val (p, st, d) = Triple(t.provider, t.stream, t.device)
    return when {
        t.ready -> stringResource(R.string.zap_took_ready, s(t.total))
        p == null || st == null || d == null -> stringResource(R.string.zap_took, s(t.total))
        else -> stringResource(R.string.zap_took_parts, s(t.total), s(p), s(st), s(d))
    }
}
