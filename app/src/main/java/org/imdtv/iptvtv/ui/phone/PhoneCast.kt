package org.imdtv.iptvtv.ui.phone

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.cast.CastDevice
import org.imdtv.iptvtv.cast.CastItem
import org.imdtv.iptvtv.cast.CastNow
import org.imdtv.iptvtv.cast.CastPlay
import org.imdtv.iptvtv.cast.CastService
import org.imdtv.iptvtv.cast.CastTrouble
import org.imdtv.iptvtv.cast.Caster
import org.imdtv.iptvtv.ui.*
import org.imdtv.iptvtv.ui.theme.LocalTheme

/** The way to a Chromecast for what plays in the player: pick one, and the player here makes way for it. */
@Composable
internal fun CastSheet(m: PhoneModels, screen: Screen.Player, title: String, line: String?, picture: String?, onDismiss: () -> Unit, onCast: () -> Unit) {
    val caster = m.container.caster; val scope = rememberCoroutineScope(); val context = LocalContext.current
    val devices by caster.devices.collectAsState(); val now by caster.now.collectAsState()
    var wrong by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    val kept = stringResource(R.string.cast_protected); val nothing = stringResource(R.string.cast_nothing)
    LaunchedEffect(Unit) { caster.look() }
    Sheet(stringResource(R.string.cast_title), onDismiss) {
        devices.forEach { d -> SheetRow(d.name, selected = now?.device?.id == d.id, note = d.model.ifEmpty { null }, icon = R.drawable.ic_ph_cast) {
            if (!busy) { busy = true; scope.launch { wrong = null; if (castPlaying(m, screen, d, title, line, picture, context) { wrong = if (it) kept else nothing }) onCast(); busy = false } }
        } }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (devices.isEmpty() || busy) Spinner(size = 22.dp)
            Text(wrong ?: if (devices.isEmpty()) stringResource(R.string.cast_looking) + "\n" + stringResource(R.string.cast_same) else stringResource(R.string.cast_keep), fontSize = 14.sp, lineHeight = 19.sp, color = if (wrong != null) Color(0xFFFFB4A9) else LocalTheme.current.colors.muted)
        }
    }
}

/** False: it stays here, and [no] heard why (true = protected). */
private suspend fun castPlaying(m: PhoneModels, screen: Screen.Player, d: CastDevice, title: String, line: String?, picture: String?, context: Context, no: (Boolean) -> Unit): Boolean {
    val pm = m.app.player; val c = m.container
    val source = try { pm.castSource() ?: run { no(true); return false } } catch (e: CancellationException) { throw e } catch (e: Exception) { no(false); return false }
    val p = pm.player; val length = p.duration.coerceAtLeast(0)
    val at = p.currentPosition.takeIf { !screen.live && (length == 0L || it < length - 5_000) } ?: 0
    val keep = screen.recordingId?.let { id -> { pos: Long, len: Long -> c.background.launch { c.recordings.setPosition(id, if (len > 0 && pos > len - 30_000) 0 else pos) }; Unit } } ?: if (screen.live) null else c.watchProgress.elsewhere()
    c.caster.cast(d, CastItem(title, line, picture, source, at, lengthMs = if (screen.live) 0 else length, moved = keep ?: { _, _ -> }))
    CastService.start(context)
    return true
}

@Composable
internal fun castLine(n: CastNow): String = when (n.play) {
    CastPlay.LOADING -> stringResource(R.string.cast_connecting, n.device.name)
    CastPlay.ENDED -> stringResource(R.string.cast_ended, n.device.name)
    CastPlay.FAILED -> when (n.trouble) { CastTrouble.AWAY, null -> stringResource(R.string.cast_away, n.device.name); CastTrouble.NOTHING -> stringResource(R.string.cast_nothing); CastTrouble.KIND -> stringResource(R.string.cast_kind, n.device.name) }
    else -> stringResource(R.string.cast_on, n.device.name)
}

/** What a Chromecast plays, over the bottom bar of every page; a tap opens its buttons. */
@Composable
internal fun CastBar(caster: Caster, modifier: Modifier = Modifier) {
    val n = caster.now.collectAsState().value ?: return
    var open by remember { mutableStateOf(false) }
    val c = LocalTheme.current.colors; val shape = RoundedCornerShape(18.dp); val context = LocalContext.current
    Row(modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp).clip(shape).background(Color(0xF0101A1D)).border(1.dp, c.accent.copy(alpha = .5f), shape).clickable { open = true }.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(R.drawable.ic_ph_cast, size = 24.dp, tint = c.accent)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(n.item.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(castLine(n), fontSize = 12.sp, color = if (n.play == CastPlay.FAILED) Color(0xFFFFB4A9) else c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        CastToggle(n, caster, context, 24, 48)
        IconTap(R.drawable.ic_ph_close, stringResource(R.string.cast_stop), size = 20.dp, target = 44.dp, onClick = caster::stop)
    }
    if (open) Sheet(n.item.title, { open = false }) { CastButtons(caster, n) { open = false } }
}

@Composable
private fun CastToggle(n: CastNow, caster: Caster, context: Context, size: Int, target: Int, fill: Color = Color.Transparent) {
    if (n.play == CastPlay.LOADING) Box(Modifier.size(target.dp), contentAlignment = Alignment.Center) { Spinner(size = size.dp) }
    else IconTap(if (n.play == CastPlay.PLAYING) R.drawable.ic_ph_pause else R.drawable.ic_ph_play, stringResource(when (n.play) { CastPlay.PLAYING -> R.string.phone_pause; CastPlay.FAILED -> R.string.cast_again; else -> R.string.vod_btn_play }),
        size = size.dp, target = target.dp, fill = fill) { caster.toggle(); if (n.play == CastPlay.FAILED || n.play == CastPlay.ENDED) CastService.start(context) }
}

@Composable
private fun CastButtons(caster: Caster, n: CastNow, onDone: () -> Unit) {
    val c = LocalTheme.current.colors; val context = LocalContext.current
    var at by remember { mutableLongStateOf(n.position) }
    LaunchedEffect(n) { while (true) { at = n.position; delay(500) } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(listOfNotNull(n.item.line, castLine(n)).joinToString("\n"), fontSize = 14.sp, lineHeight = 19.sp, color = if (n.play == CastPlay.FAILED) Color(0xFFFFB4A9) else c.muted, modifier = Modifier.fillMaxWidth())
        if (n.length > 0) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            var drag by remember { mutableStateOf<Float?>(null) }
            Text(timeLabel(drag?.let { (it * n.length).toLong() } ?: at), fontSize = 13.sp, color = Color.White)
            SeekBar(drag ?: (at.toFloat() / n.length).coerceIn(0f, 1f), Modifier.weight(1f).padding(horizontal = 10.dp), enabled = true, onDrag = { drag = it }) { caster.seek((it * n.length).toLong()); drag = null }
            Text(timeLabel(n.length), fontSize = 13.sp, color = Color.White)
        }
        Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(26.dp), verticalAlignment = Alignment.CenterVertically) {
            if (n.length > 0) IconTap(R.drawable.ic_ph_rewind, stringResource(R.string.phone_skip_back), size = 30.dp, target = 58.dp, fill = Color(0x1FFFFFFF)) { caster.seek(at - 10_000) }
            CastToggle(n, caster, context, 38, 72, Color(0x33FFFFFF))
            if (n.length > 0) IconTap(R.drawable.ic_ph_forward, stringResource(R.string.phone_skip_on), size = 30.dp, target = 58.dp, fill = Color(0x1FFFFFFF)) { caster.seek(at + 30_000) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            var drag by remember { mutableStateOf<Float?>(null) }
            Glyph(R.drawable.ic_ph_volume, size = 22.dp, tint = c.muted)
            SeekBar(drag ?: n.volume, Modifier.weight(1f).padding(horizontal = 10.dp), enabled = true, onDrag = { drag = it }) { caster.volume(it); drag = null }
        }
        Text(stringResource(R.string.cast_keep), fontSize = 13.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
    SheetRow(stringResource(R.string.cast_stop), icon = R.drawable.ic_ph_close) { onDone(); caster.stop() }
}
