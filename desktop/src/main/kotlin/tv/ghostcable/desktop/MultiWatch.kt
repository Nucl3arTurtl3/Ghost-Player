@file:OptIn(ExperimentalComposeUiApi::class)
package tv.ghostcable.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.data.model.Channel

/** Up to four live channels at once, each in a player of its own; one of them is heard. */
class MultiWatch(private val app: App, private val scope: CoroutineScope) {
    class Tile(val channel: Channel, val player: Player)
    var on by mutableStateOf(false); private set
    val tiles = mutableStateListOf<Tile>()
    var sound by mutableStateOf<Tile?>(null); private set
    var picking by mutableStateOf(false)
    var muted by mutableStateOf(false); private set
    /** As many as the login allows, less what is recording; four when the provider doesn't say. */
    val most: Int get() = minOf(4, (app.limit ?: 4) - app.recorder.running.size - if (app.casting) 1 else 0).coerceAtLeast(0)

    /** Begins with [c], or with the channels of last time. */
    fun open(c: Channel?) {
        val lib = app.library ?: return
        if (most < 2) return app.say(if (app.recorder.running.isNotEmpty()) "Something is recording, and your playlist has no streams left for Multi-Watch." else "Your playlist allows one stream at a time, so Multi-Watch can't work with it.")
        val old = app.config.multi[lib.playlist.id].orEmpty(); val all = app.catalogue?.channels.orEmpty()
        val first = if (c != null) listOf(c) else old.mapNotNull { id -> all.find { it.remoteId == id } }.take(most)
        app.stop(); if (app.player.muted) app.player.mute()
        muted = false; on = true; first.forEach { add(it) }; picking = tiles.isEmpty()
    }
    fun has(c: Channel) = tiles.any { it.channel.remoteId == c.remoteId }
    fun toggle(c: Channel) { val t = tiles.find { it.channel.remoteId == c.remoteId }; if (t != null) remove(t) else add(c) }
    private fun add(c: Channel) {
        val lib = app.library ?: return; if (has(c)) return
        if (c.drm != null) return app.say("${c.name} is copy-protected, which the computer app can't play yet.")
        if (tiles.size >= most) return app.say(if (most >= 4) "Four channels at once is the most." else "Your playlist allows no more than $most at once right now.")
        // About the size a tile has: four whole HD pictures would be work for nothing.
        val lines = (runCatching { java.awt.Toolkit.getDefaultToolkit().screenSize.height }.getOrDefault(1080) * 2 / 3).coerceIn(540, 1080)
        val t = Tile(c, Player(app.config.volume, app.config.hardware, lines, app.config.night)); tiles += t
        if (sound == null) sound = t
        t.player.heard(sound === t && !muted); t.player.play(lib.stream(c.streamUrl), live = true); save()
    }
    fun remove(t: Tile) { tiles -= t; if (sound === t) tiles.firstOrNull()?.let(::hear) ?: run { sound = null }; end(listOf(t)); save() }
    /** A recording began and needs a stream: the last channel gives up its own. */
    fun makeRoom() { while (on && tiles.size > most.coerceAtLeast(1)) { val t = tiles.last(); remove(t); app.say("${t.channel.name} was closed: a recording needs its stream.") } }
    fun hear(t: Tile) { sound = t; muted = false; sounds() }
    fun mute() { muted = !muted; sounds() }
    private fun sounds() = tiles.forEach { it.player.heard(it === sound && !muted) }
    fun level(v: Int) { if (on) { muted = false; tiles.forEach { it.player.level(v) }; sounds() } }
    private fun save() { val id = app.library?.playlist?.id ?: return; if (tiles.isNotEmpty()) app.set { c -> c.copy(multi = c.multi + (id to tiles.map { it.channel.remoteId })) } }

    /** VLC takes a moment to let go of a stream: never waited for on the screen's thread. */
    private fun end(l: List<Tile>) = scope.launch(Dispatchers.IO) { l.forEach { t -> runCatching { t.player.close() } } }
    private fun off(): List<Tile> { val l = tiles.toList(); tiles.clear(); sound = null; on = false; picking = false; return l }
    fun close() { if (on) end(off()) }
    /** Back to one picture: [c], in the whole window when [full], once the others have let go of their streams. */
    fun leave(c: Channel? = sound?.channel, full: Boolean = false) {
        if (!on) return
        val l = off(); if (!full) { app.fullscreen = false; app.page = Page.LIVE }
        scope.launch { withContext(Dispatchers.IO) { l.map { t -> launch { runCatching { t.player.close() } } } }; if (c != null && !on && app.playing == null) { app.watch(c); app.theatre = full } }
    }
}

/** Where the [i]th of [n] goes: left, top, width and height, as parts of the window. [large]: the [main] one fills most of it, the others are beside it. */
internal fun tilePlace(i: Int, n: Int, large: Boolean, main: Int): List<Float> = when {
    n <= 1 -> listOf(0f, 0f, 1f, 1f)
    large -> if (i == main) listOf(0f, 0f, .75f, 1f) else { val k = if (i < main) i else i - 1; val h = 1f / maxOf(3, n - 1); val top = (1 - h * (n - 1)) / 2; listOf(.75f, top + k * h, .25f, h) }
    n == 2 -> listOf(i * .5f, 0f, .5f, 1f)
    n == 3 && i == 2 -> listOf(.25f, .5f, .5f, .5f)
    else -> listOf(i % 2 * .5f, i / 2 * .5f, .5f, .5f)
}

@Composable
fun MultiPage(app: App) { val m = app.multi
    var stirred by remember { mutableStateOf(0) }; var shown by remember { mutableStateOf(true) }; var over by remember { mutableStateOf(false) }
    LaunchedEffect(stirred, over, m.tiles.size) { shown = true; delay(3500); if (!over) shown = false }
    Box(Modifier.fillMaxSize().background(Color.Black).onPointerEvent(PointerEventType.Move) { stirred++ }.onPointerEvent(PointerEventType.Scroll) { e -> if (!m.picking) { app.volume(app.player.volume - (e.changes.first().scrollDelta.y * 5).toInt()); stirred++ } }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val more = m.tiles.size < 2; // from two on, the + below: the pictures mustn't change size with the mouse
            val n = m.tiles.size + if (more) 1 else 0; val main = m.tiles.indexOf(m.sound).coerceAtLeast(0)
            @Composable fun place(i: Int): Modifier { val (x, y, w, h) = tilePlace(i, n, app.config.multiLarge, main); return Modifier.offset(maxWidth * x, maxHeight * y).size(maxWidth * w, maxHeight * h).padding(2.dp) }
            m.tiles.forEachIndexed { i, t -> key(t) { TileBox(app, t, i, place(i), shown) } }
            if (more) Column(place(m.tiles.size).pressable(radius = 10.dp, idle = C.cell) { m.picking = true }, Arrangement.Center, Alignment.CenterHorizontally) { Icon(Icons.Filled.Add, null, Modifier.size(40.dp), C.accent); T("Add a channel", Modifier.padding(top = 6.dp), 15.sp, weight = FontWeight.Medium) }
        }
        AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.padding(bottom = 16.dp).clip(RoundedCornerShape(30.dp)).background(Color(0xE60C262B)).border(1.dp, C.line, RoundedCornerShape(30.dp)).onPointerEvent(PointerEventType.Enter) { over = true }.onPointerEvent(PointerEventType.Exit) { over = false }.padding(10.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.AutoMirrored.Filled.ArrowBack, "Leave Multi-Watch") { m.leave() }
                IconBtn(Icons.Filled.Add, "Add a channel") { m.picking = true }
                IconBtn(if (app.config.multiLarge) Icons.Filled.GridView else Icons.Filled.ViewSidebar, if (app.config.multiLarge) "All the same size" else "One large") { app.set { it.copy(multiLarge = !it.multiLarge) } }
                IconBtn(if (m.muted || app.player.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Mute") { m.mute() }
                Slider(if (m.muted) 0f else app.player.volume / 100f, { app.volume((it * 100).toInt()) }, Modifier.width(120.dp))
                IconBtn(if (app.fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, "Full screen") { app.fullscreen = !app.fullscreen }
            }
        }
        if (m.picking) MultiPicker(app)
    }
}

@Composable
private fun TileBox(app: App, t: MultiWatch.Tile, i: Int, modifier: Modifier, shown: Boolean) { val m = app.multi; val p = t.player; val heard = m.sound === t
    var over by remember { mutableStateOf(false) }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF05090A)).then(if (heard && m.tiles.size > 1 && shown) Modifier.border(2.dp, C.accent, RoundedCornerShape(10.dp)) else Modifier)
        .onPointerEvent(PointerEventType.Enter) { over = true }.onPointerEvent(PointerEventType.Exit) { over = false }
        .pointerInput(t) { detectTapGestures(onDoubleTap = { m.leave(t.channel, full = true) }, onTap = { m.hear(t) }) }, Alignment.Center) {
        PictureOf(p)
        when { p.broken != null -> T(p.broken!!, Modifier.padding(16.dp), lines = 3); p.state == PlayState.LOADING -> CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 3.dp)
            p.state == PlayState.FAILED -> Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) { T(p.trouble?.title ?: "This doesn't play right now", weight = FontWeight.SemiBold, lines = 2); p.trouble?.let { T(it.body, Modifier.padding(top = 4.dp, bottom = 8.dp), 12.sp, C.muted, lines = 4) }; Btn("Try again", main = false) { p.retry() } } }
        if (shown || p.state == PlayState.FAILED) Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent))).padding(12.dp, 6.dp, 6.dp, 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (heard && !m.muted) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Heard", Modifier.size(18.dp), C.accent); Spacer(Modifier.width(8.dp)) }
            Column(Modifier.weight(1f).heightIn(min = 36.dp), Arrangement.Center) { T(t.channel.name, size = 13.5.sp, weight = FontWeight.SemiBold); app.guide?.at(t.channel, LocalNow.current)?.let { T(it.title, size = 11.5.sp, color = C.muted) } }
            if (over) { IconBtn(Icons.Filled.OpenInFull, "Only this one", size = 18.dp) { m.leave(t.channel, full = true) }; IconBtn(Icons.Filled.Close, "Remove", size = 18.dp) { m.remove(t) } }
        }
    }
}

/** Every channel, by category; a click adds one or takes it away. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MultiPicker(app: App) { val c = app.catalogue ?: return; val m = app.multi
    var text by remember { mutableStateOf("") }; var at by remember { mutableStateOf(app.liveCategory) }
    val counts = remember(c) { c.channels.groupingBy { it.categoryRemoteId }.eachCount() }; val favourites = remember(c, app.config.favourites) { app.channelsIn(FAVOURITES).size }
    val inCategory = remember(c, at, app.config.favourites) { app.channelsIn(at) }; val list = found(if (text.isBlank()) inCategory else c.channels, text) { it.name }.filter { !isDivider(it) && !app.isStation(it) }
    Popup(860.dp, { m.picking = false }) {
        Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { T("Multi-Watch", size = 20.sp, weight = FontWeight.Bold); T("${m.tiles.size} of ${m.most} chosen. Click a channel to add it, and again to take it away.", Modifier.padding(top = 4.dp), 12.5.sp, C.muted) }; Btn("Done") { m.picking = false } }
        Spacer(Modifier.height(14.dp)); Search(text, "Search all channels") { text = it }; Spacer(Modifier.height(10.dp))
        Row(Modifier.height(420.dp), Arrangement.spacedBy(12.dp)) {
            Categories(c.liveCategories, if (text.isBlank()) at else "", counts, c.channels.size, favourites) { text = ""; at = it }
            Box(Modifier.weight(1f)) { val s = rememberLazyListState()
                LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), s, verticalArrangement = Arrangement.spacedBy(3.dp)) { items(list, key = { it.remoteId }) { ch -> val on = m.has(ch)
                    Row(Modifier.fillMaxWidth().height(50.dp).pressable(on, idle = C.cell) { m.toggle(ch) }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Picture(ch.logo, ch.name, Modifier.size(46.dp, 34.dp), fit = true, small = true); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { T(ch.name, size = 13.5.sp, weight = FontWeight.Medium); app.guide?.at(ch, LocalNow.current)?.let { T(it.title, size = 11.5.sp, color = C.muted) } }
                        Icon(if (on) Icons.Filled.Check else Icons.Filled.Add, null, tint = if (on) C.accent else C.muted) } } }
                Bar(s, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) }
        }
    }
}

/** The keys in Multi-Watch; true = used. */
fun multiKey(app: App, e: KeyEvent): Boolean { val m = app.multi
    if (!m.on || e.type != KeyEventType.KeyDown) return false
    if (m.picking) return if (e.key == Key.Escape) { m.picking = false; true } else false
    when (e.key) {
        Key.One, Key.Two, Key.Three, Key.Four, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4 -> m.tiles.getOrNull(when (e.key) { Key.One, Key.NumPad1 -> 0; Key.Two, Key.NumPad2 -> 1; Key.Three, Key.NumPad3 -> 2; else -> 3 })?.let(m::hear)
        Key.F, Key.F11 -> app.fullscreen = !app.fullscreen
        Key.Escape -> if (app.fullscreen) app.fullscreen = false else m.leave()
        Key.Backspace -> m.leave()
        Key.Enter, Key.NumPadEnter -> m.leave(full = true)
        Key.M -> m.mute()
        Key.DirectionUp -> app.volume(app.player.volume + 5); Key.DirectionDown -> app.volume(app.player.volume - 5)
        else -> return false
    }
    return true
}
