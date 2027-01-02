@file:OptIn(ExperimentalComposeUiApi::class)
package tv.ghostcable.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

@Composable
fun PictureOf(p: Player) = Canvas(Modifier.fillMaxSize()) {
    p.frame // draws again with each picture
    val w: Float; val h: Float
    if (size.width / size.height > p.aspect) { h = size.height; w = h * p.aspect } else { w = size.width; h = w / p.aspect }
    val to = Rect.makeXYWH((size.width - w) / 2, (size.height - h) / 2, w, h)
    drawIntoCanvas { c -> p.withImage { i -> c.nativeCanvas.drawImageRect(i, Rect.makeWH(i.width.toFloat(), i.height.toFloat()), to, SamplingMode.LINEAR, null as Paint?, true) } }
}

/** The picture, whole and in the middle, with what the player is doing over it. */
@Composable
fun Screen(app: App) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    val p = app.player
    PictureOf(p)
    when {
        p.broken != null -> T(p.broken!!, Modifier.padding(24.dp), lines = 3)
        p.state == PlayState.LOADING -> CircularProgressIndicator(Modifier.size(38.dp), strokeWidth = 3.dp)
        p.state == PlayState.FAILED -> Column(horizontalAlignment = Alignment.CenterHorizontally) { T(p.trouble?.title ?: "This doesn't play right now", size = 16.sp, weight = FontWeight.SemiBold); p.trouble?.let { T(it.body, Modifier.widthIn(max = 420.dp).padding(16.dp, 6.dp, 16.dp, 0.dp), 13.sp, C.muted, lines = 3) }; Spacer(Modifier.height(10.dp)); Btn("Try again", icon = Icons.Filled.Refresh) { p.retry() } }
        p.state == PlayState.ENDED && app.playing?.next == null || p.state == PlayState.ENDED && app.noNext -> Btn("Play again", icon = Icons.Filled.Replay) { p.retry() }
    }
}

/** The player filling the window; its controls hide after 3 seconds without the mouse. */
@Composable
fun Theatre(app: App) {
    val p = app.player; val on = app.playing ?: return
    var stirred by remember { mutableStateOf(0) }; var shown by remember { mutableStateOf(true) }; var overControls by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf("") }
    LaunchedEffect(stirred, overControls, menu, on) { shown = true; delay(3000); if (!overControls && menu.isEmpty()) shown = false }
    val hidden = remember { PointerIcon(java.awt.Toolkit.getDefaultToolkit().createCustomCursor(java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(), "none")) }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerHoverIcon(if (shown) PointerIcon.Default else hidden)
        .onPointerEvent(PointerEventType.Move) { stirred++ }.onPointerEvent(PointerEventType.Scroll) { e -> app.volume(p.volume - (e.changes.first().scrollDelta.y * 5).toInt()); stirred++ }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { app.fullscreen = !app.fullscreen }, onTap = { stirred++ }) }) {
        Screen(app)
        AnimatedVisibility(shown || p.state == PlayState.FAILED, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent))).padding(14.dp, 12.dp, 14.dp, 30.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.AutoMirrored.Filled.ArrowBack, "Back") { app.leaveTheatre() }; Spacer(Modifier.width(8.dp)); T(on.title, Modifier.weight(1f), 18.sp, weight = FontWeight.SemiBold); T(p.picture, size = 12.sp, color = C.muted)
                }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onPointerEvent(PointerEventType.Enter) { overControls = true }.onPointerEvent(PointerEventType.Exit) { overControls = false }
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)))).padding(22.dp, 40.dp, 22.dp, 14.dp)) {
                    on.channel?.let { c ->
                        val now = LocalNow.current; val g = app.guide?.at(c, now); val next = app.guide?.next(c, now)
                        if (g != null) { T(g.title, size = 20.sp, weight = FontWeight.SemiBold); T("${clock(g.start)} – ${clock(g.stop)}" + (next?.let { "   ·   Next: ${it.title}" } ?: ""), Modifier.padding(top = 2.dp), 13.sp, C.muted) }
                    }
                    if (on.channel == null && app.length > 0) {
                        var drag by remember { mutableStateOf<Float?>(null) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            T(span(drag?.let { (it * app.length).toLong() } ?: app.position), size = 13.sp)
                            Slider(drag ?: (app.position.toFloat() / app.length).coerceIn(0f, 1f), { drag = it }, Modifier.weight(1f).padding(horizontal = 12.dp), onValueChangeFinished = { drag?.let { app.seek((it * app.length).toLong()) }; drag = null })
                            T(span(app.length), size = 13.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (on.channel != null) IconBtn(Icons.Filled.SkipPrevious, "Previous channel") { app.zap(-1) } else IconBtn(if (on.past != null) Icons.Filled.FastRewind else Icons.Filled.Replay10, if (on.past != null) "A minute back" else "10 seconds back") { app.seek(app.position - app.jump) }
                        IconBtn(if (p.state == PlayState.PLAYING) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause", size = 34.dp) { p.toggle() }
                        if (on.channel != null) IconBtn(Icons.Filled.SkipNext, "Next channel") { app.zap(1) } else IconBtn(if (on.past != null) Icons.Filled.FastForward else Icons.Filled.Forward10, if (on.past != null) "A minute forward" else "10 seconds forward") { app.seek(app.position + app.jump) }
                        on.next?.let { n -> IconBtn(Icons.Filled.SkipNext, "Next episode") { app.keepPlace(); n() } }
                        Spacer(Modifier.width(12.dp)); IconBtn(if (p.muted || p.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Mute") { p.mute() }
                        Slider(if (p.muted) 0f else p.volume / 100f, { app.volume((it * 100).toInt()) }, Modifier.width(130.dp)); Spacer(Modifier.weight(1f))
                        on.channel?.let { c ->
                            app.guide?.at(c, LocalNow.current)?.takeIf { c.archiveDays != null }?.let { g -> IconBtn(Icons.Filled.Replay, "Watch from the start") { app.watchPast(c, g) } }
                            val rec = app.isRecording(c); IconBtn(if (rec) Icons.Filled.StopCircle else Icons.Filled.FiberManualRecord, if (rec) "Stop recording" else "Record", tint = if (rec) C.record else C.text) { app.recordNow(c) }
                        }
                        on.channel?.let { c -> IconBtn(Icons.Filled.GridView, "Multi-Watch: more channels beside this one") { app.multi.open(c) } }
                        on.channel?.let { c -> val f = app.isFavourite(c); IconBtn(if (f) Icons.Filled.Star else Icons.Filled.StarBorder, "Favourite", tint = if (f) C.accent else C.text) { app.favourite(c) } }
                        IconBtn(Icons.Filled.Cast, "Play on a Chromecast", tint = if (app.choosingCast) C.accent else C.text) { app.choosingCast = true }
                        Box {
                            IconBtn(Icons.Filled.Bedtime, "Sleep timer", tint = if (app.sleepAt != null) C.accent else C.text) { menu = "sleep" }
                            DropdownMenu(menu == "sleep", { menu = "" }, shape = RoundedCornerShape(12.dp)) { for (m in listOf(null, 15, 30, 60, 90, 120)) DropdownMenuItem({ T(if (m == null) "Off" else "$m minutes") }, { app.sleepIn(m); menu = "" }) }
                        }
                        Box {
                            IconBtn(Icons.Filled.Subtitles, "Sound and subtitles") { menu = "tracks" }
                            DropdownMenu(menu == "tracks", { menu = "" }, shape = RoundedCornerShape(12.dp)) {
                                @Composable fun line(name: String, chosen: Boolean, f: () -> Unit) = DropdownMenuItem({ T(name, weight = if (chosen) FontWeight.SemiBold else FontWeight.Normal) }, { f(); menu = "" }, trailingIcon = { if (chosen) Icon(Icons.Filled.Check, null, tint = C.accent) })
                                T("Sound", Modifier.padding(14.dp, 6.dp), 12.sp, C.accent); if (p.audio.isEmpty()) T("Nothing to choose", Modifier.padding(14.dp, 6.dp), color = C.muted)
                                for (t in p.audio) line(t.name, t.id == p.audioNow) { app.chooseAudio(t) }
                                line(words(org.imdtv.iptvtv.R.string.night_title), app.config.night) { app.nightMode(!app.config.night) }
                                T("Subtitles", Modifier.padding(14.dp, 6.dp), 12.sp, C.accent); line("Off", p.subtitleNow < 0) { app.chooseSubtitle(null) }
                                for (t in p.subtitles) line(t.name, t.id == p.subtitleNow) { app.chooseSubtitle(t) }
                                @Composable fun step(name: String, value: String, less: () -> Unit, more: () -> Unit) = Row(Modifier.width(290.dp).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) { T(name, Modifier.weight(1f), 13.sp); IconBtn(Icons.Filled.Remove, "$name less", size = 18.dp, onClick = less); T(value, size = 13.sp, color = C.accent); IconBtn(Icons.Filled.Add, "$name more", size = 18.dp, onClick = more) }
                                fun seconds(ms: Long) = if (ms == 0L) "0 s" else "%+.1f s".format(ms / 1000.0)
                                T("Timing", Modifier.padding(14.dp, 6.dp), 12.sp, C.accent)
                                step("Sound later", seconds(p.audioDelay), { p.delayAudio(p.audioDelay - 100) }) { p.delayAudio(p.audioDelay + 100) }
                                if (p.subtitles.isNotEmpty()) step("Subtitles later", seconds(p.subtitleDelay), { p.delaySubtitle(p.subtitleDelay - 500) }) { p.delaySubtitle(p.subtitleDelay + 500) }
                                if (on.channel == null) step("Speed", "%.2f×".format(p.speed), { p.changeSpeed((p.speed - .25f).coerceAtLeast(.5f)) }) { p.changeSpeed((p.speed + .25f).coerceAtMost(2f)) }
                            }
                        }
                        IconBtn(if (app.fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, "Full screen") { app.fullscreen = !app.fullscreen }
                    }
                }
            }
        }
    }
}

/** The small window in an episode's last 10 seconds. */
@Composable
fun UpNext(app: App, modifier: Modifier) {
    val on = app.playing ?: return; val next = on.next ?: return; val p = app.player
    val left = p.length - p.position
    if (!app.config.upNext || app.noNext || p.length < 60_000 || left > 10_500 || p.state != PlayState.PLAYING) return
    Column(modifier.padding(end = 26.dp, bottom = 130.dp).width(280.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xF20C262B)).padding(14.dp)) {
        T("Up next in ${(left / 1000).coerceAtLeast(0)} s", size = 12.sp, color = C.accent); T(on.nextTitle.orEmpty(), Modifier.padding(top = 2.dp, bottom = 10.dp), 14.sp, weight = FontWeight.SemiBold, lines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn("Play Now") { app.keepPlace(ended = true); next() }; Btn("Stop After", main = false) { app.noNext = true } }
    }
}

/** Over an intro, a recap or the end credits. */
@Composable
fun SkipButton(app: App, modifier: Modifier) {
    val p = app.skips.part ?: return; val left = app.player.length - app.player.position
    if (app.playing?.next != null && app.config.upNext && !app.noNext && left <= 10_500) return // Up Next is there
    Box(modifier.padding(end = 26.dp, bottom = 130.dp)) { Btn(nameOf(p.kind), icon = Icons.Filled.SkipNext) { app.skips.skip() } }
}

/** The keys while the big player is up; true = used. */
fun playerKey(app: App, e: KeyEvent): Boolean {
    if (!app.theatre || app.playing == null || e.type != KeyEventType.KeyDown) return false
    val p = app.player; val live = app.playing?.channel != null
    when (e.key) {
        Key.Spacebar, Key.MediaPlayPause -> p.toggle()
        Key.F, Key.F11 -> app.fullscreen = !app.fullscreen
        Key.Escape -> if (app.fullscreen) app.fullscreen = false else app.leaveTheatre()
        Key.Backspace -> app.leaveTheatre()
        Key.M -> p.mute()
        Key.DirectionUp -> app.volume(p.volume + 5); Key.DirectionDown -> app.volume(p.volume - 5)
        Key.DirectionLeft -> if (!live) app.seek(app.position - app.jump); Key.DirectionRight -> if (!live) app.seek(app.position + app.jump)
        Key.S, Key.Enter, Key.NumPadEnter -> return app.skips.skip()
        Key.R -> app.playing?.channel?.let(app::recordNow)
        Key.PageUp -> if (live) app.zap(-1); Key.PageDown -> if (live) app.zap(1)
        else -> return false
    }
    return true
}
