@file:OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
package tv.ghostcable.desktop

import org.imdtv.iptvtv.data.settings.AppZone
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.StarBorder
import org.imdtv.iptvtv.data.source.FileLine
import org.imdtv.iptvtv.data.source.lines
import org.imdtv.iptvtv.data.source.short
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.addons.SkipMode
import org.imdtv.iptvtv.ui.vod.*
import org.imdtv.iptvtv.data.model.Category
import org.imdtv.iptvtv.data.model.Channel
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.Movie
import org.imdtv.iptvtv.data.model.Series
import org.imdtv.iptvtv.data.search.looseForSearch
import org.imdtv.iptvtv.data.search.looseWords
import org.imdtv.iptvtv.data.search.matchesLoose

/** The time, kept current for "now" and the progress bars. */
val LocalNow = compositionLocalOf { 0L }

@Composable
fun Shell(app: App, onClose: () -> Unit) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = System.currentTimeMillis() } }
    CompositionLocalProvider(LocalNow provides now) {
        Box(Modifier.fillMaxSize().background(C.backdrop)) {
            when {
                app.who -> WhoPage(app)
                app.multi.on -> MultiPage(app)
                app.theatre && app.playing != null -> Theatre(app)
                app.config.playlists.isEmpty() || app.adding || app.editing != null -> PlaylistForm(app)
                else -> Row(Modifier.fillMaxSize()) { Rail(app); Box(Modifier.weight(1f).fillMaxHeight()) { PageContent(app) } }
            }
            if (app.radioOn != null && (app.page != Page.RADIO && app.page != Page.LIVE)) RadioBar(app, Modifier.align(Alignment.BottomEnd))
            if (app.theatre) { UpNext(app, Modifier.align(Alignment.BottomEnd)); SkipButton(app, Modifier.align(Alignment.BottomEnd)) }
            if (app.hiding && !app.who) HideWindow(app)
            if (!app.who) app.fileInfo?.let { FileWindow(app, it) }
            app.choosingVpn?.let { VpnWindow(app, it) }
            app.signIn?.let { SignInWindow(app, it) }; if (app.sync.choosing) SyncWindow(app); if (app.remote.showing) RemoteWindow(app)
            if (app.choosingCast) CastWindow(app); if (!app.who && !app.multi.on) CastBar(app, Modifier.align(Alignment.BottomCenter).padding(bottom = if (app.theatre) 150.dp else 20.dp))
            app.pin?.let { a -> PinWindow(a.title, a.hint, a.check, { app.pin = null }) { app.pin = null; a.done(it) } }
            app.ask?.let { QualityWindow(it) { app.ask = null } }
            app.notice?.let { Box(Modifier.align(Alignment.BottomCenter).padding(bottom = if (app.theatre) 130.dp else 26.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xF20E2A30)).border(1.dp, C.line, RoundedCornerShape(12.dp)).padding(20.dp, 13.dp)) { T(it, weight = FontWeight.Medium, lines = 3) } }
            if (app.closing) CloseWindow(app, onClose)
        }
    }
}

@Composable
private fun Rail(app: App) = Column(Modifier.width(92.dp).fillMaxHeight().background(C.panel).padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Image(painterResource("mark.png"), "Ghost Cable TV", Modifier.size(62.dp)); Spacer(Modifier.height(16.dp))
    @Composable fun tab(p: Page, icon: ImageVector, name: String) {
        val on = app.page == p
        Column(Modifier.padding(vertical = 2.dp).size(82.dp, 60.dp).pressable(on, 12.dp) {
            // A film goes on only in the big player; a channel keeps playing small, on Live TV.
            if (p != Page.LIVE && app.playing != null && app.radioOn == null) app.stop()
            if (on) app.closeDetail(); app.choose.close(); app.page = p
        }, Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(24.dp), if (on) C.accent else C.muted); Spacer(Modifier.height(4.dp)); T(name, size = 12.sp, color = if (on) C.text else C.muted)
        }
    }
    tab(Page.LIVE, Icons.Filled.LiveTv, "Live TV"); if (app.stations.isNotEmpty()) tab(Page.RADIO, Icons.Filled.Radio, "Radio"); tab(Page.GUIDE, Icons.Filled.CalendarViewDay, "Guide")
    tab(Page.SPORTS, Icons.Filled.EmojiEvents, "Sports")
    tab(Page.MOVIES, Icons.Filled.Movie, "Movies"); tab(Page.SERIES, Icons.Filled.VideoLibrary, "TV Shows")
    tab(Page.RECORDINGS, Icons.Filled.FiberSmartRecord, "Recordings")
    Spacer(Modifier.weight(1f))
    if (app.config.profiles.size > 1) app.config.profiles.find { it.id == app.config.profile }?.let { p -> Column(Modifier.size(82.dp, 64.dp).pressable(radius = 12.dp) { app.askWho() }, Arrangement.Center, Alignment.CenterHorizontally) {
        ProfileGhost(p.colour, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))); Spacer(Modifier.height(4.dp)); T(p.name, size = 12.sp, color = C.muted) } }
    tab(Page.SETTINGS, Icons.Filled.Settings, "Settings")
}

@Composable
private fun PageContent(app: App) {
    val c = app.catalogue
    if (app.page == Page.SETTINGS) return SettingsPage(app)
    if (app.page == Page.RECORDINGS) return RecordingsPage(app)
    if (c == null) return if (app.step != null) Hint(app.step!!, "Big playlists can take a minute.", busy = true)
        else Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            T("The playlist didn't load", size = 18.sp, weight = FontWeight.SemiBold); Spacer(Modifier.height(8.dp)); T(app.problem.orEmpty(), Modifier.widthIn(max = 480.dp), color = C.muted, lines = 4); Spacer(Modifier.height(16.dp))
            Btn("Try again") { app.config.active?.let(app::choose) }; Spacer(Modifier.height(8.dp)); Btn("Playlists", main = false) { app.page = Page.SETTINGS }
        }
    when (app.page) {
        Page.LIVE -> LivePage(app, c); Page.RADIO -> RadioPage(app, c); Page.GUIDE -> GuidePage(app, c); Page.SPORTS -> SportsPage(app); Page.MOVIES -> if (app.movie != null) MoviePage(app) else if (app.choose.on) ChoosePage(app) else MoviesPage(app, c)
        Page.SERIES -> if (app.show != null) ShowPage(app) else if (app.choose.on) ChoosePage(app) else SeriesPage(app, c); else -> {}
    }
}

@Composable
internal fun Search(value: String, hint: String, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, modifier.height(52.dp), singleLine = true, placeholder = { Text(hint, color = C.muted, fontSize = 14.sp) }, leadingIcon = { Icon(Icons.Filled.Search, null, tint = C.muted) },
        trailingIcon = if (value.isEmpty()) null else ({ IconBtn(Icons.Filled.Close, "Clear", size = 18.dp) { onChange("") } }), shape = RoundedCornerShape(12.dp))

@Composable
internal fun Bar(state: LazyListState, modifier: Modifier) = VerticalScrollbar(rememberScrollbarAdapter(state), modifier, style = bar)
private val bar = ScrollbarStyle(40.dp, 8.dp, RoundedCornerShape(4.dp), 200, C.line, C.accent)

@Composable
internal fun Categories(list: List<Category>, chosen: String, counts: Map<String?, Int>, total: Int, favourites: Int?, begun: Int = 0, onChoose: (String) -> Unit) = Box(Modifier.width(230.dp).fillMaxHeight()) {
    val state = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), state) {
        @Composable fun line(id: String, name: String, n: Int) = Row(Modifier.fillMaxWidth().height(40.dp).pressable(id == chosen) { onChoose(id) }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            T(name, Modifier.weight(1f), 13.5.sp, weight = if (id == chosen) FontWeight.SemiBold else FontWeight.Normal); T("$n", Modifier.padding(start = 8.dp), 11.sp, C.muted)
        }
        item { line(ALL, "All", total) }
        if (favourites != null) item { line(FAVOURITES, "Favorites", favourites) }
        if (begun > 0) item { line(CONTINUE, "Continue Watching", begun) }
        items(list) { line(it.remoteId, it.name, counts[it.remoteId] ?: 0) }
    }
    Bar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
}

/** [items] whose name fits [text] as people type it ("spiderman" finds Spider-Man), off the UI thread as lists can hold 100,000. */
@Composable
internal fun <X> found(items: List<X>, text: String, name: (X) -> String): List<X> {
    val folded = remember(items) { lazy { items.map { looseForSearch(name(it)) } } }
    val r by produceState(items, items, text) {
        val words = looseWords(text)
        value = if (words.isEmpty()) items else { delay(150); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { val f = folded.value; items.filterIndexed { i, _ -> matchesLoose(f[i], words) } } }
    }
    return if (text.isBlank()) items else r
}

@Composable
private fun LivePage(app: App, c: Catalogue) {
    var text by remember { mutableStateOf("") }
    val counts = remember(c) { c.channels.groupingBy { it.categoryRemoteId }.eachCount() }
    val inCategory = remember(c, app.liveCategory, if (app.liveCategory == FAVOURITES) app.config.favourites else null) { app.channelsIn(app.liveCategory) }
    val list = found(if (text.isBlank()) inCategory else c.channels, text) { it.name }
    val favourites = remember(c, app.config.favourites) { app.channelsIn(FAVOURITES).size }
    Row(Modifier.fillMaxSize().padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Categories(c.liveCategories, if (text.isBlank()) app.liveCategory else "", counts, c.channels.size, favourites) { text = ""; app.liveCategory = it }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Search(text, "Search all channels", Modifier.weight(1f)) { text = it }; Spacer(Modifier.width(10.dp))
                val on = app.checking
                if (on == null) Btn("Check Channels", main = false, enabled = list.isNotEmpty()) { app.checkChannels(list) } else Btn("Stop (${on.first + 1} of ${on.second})", icon = Icons.Filled.StopCircle) { app.stopCheck() }
                if (on == null) { Spacer(Modifier.width(8.dp)); Btn("Edit", main = false, icon = Icons.Filled.VisibilityOff) { app.hiding = true } }
            }; Spacer(Modifier.height(10.dp))
            if (list.isEmpty()) Hint(if (text.isNotBlank()) "Nothing found" else "No channels here", if (app.liveCategory == FAVOURITES) "Use the star beside a channel to add it to Favorites." else if (c.channels.isEmpty() && app.whole?.channels?.isNotEmpty() == true) "Everything is hidden. Press Edit to bring some back." else "Try another category or search.")
            else Box {
                val state = rememberLazyListState()
                LaunchedEffect(app.liveCategory) { state.scrollToItem(0) }
                LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state, verticalArrangement = Arrangement.spacedBy(4.dp)) { items(list, key = { it.remoteId }) { ChannelRow(app, it) } }
                Bar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
        Column(Modifier.width(400.dp).fillMaxHeight()) { Preview(app) }
    }
}

/** What a row needs on top of one line of names of [sp]. */
private fun nameRoom(app: App, sp: Float) = (sp * 1.35f * (app.config.nameSize * (if (app.config.twoLineNames) 2 else 1) - 1)).coerceAtLeast(0f).dp

@Composable
private fun ChannelRow(app: App, c: Channel) {
    if (isDivider(c)) return Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) { T(c.name.trim(' ', '#'), color = C.accent, weight = FontWeight.SemiBold) }
    val now = LocalNow.current; val on = app.guide?.at(c, now)
    Row(Modifier.fillMaxWidth().height(58.dp + nameRoom(app, 14f)).pressable(app.playing?.channel?.remoteId == c.remoteId, idle = C.cell) { app.watch(c, asked = app.playing?.channel?.remoteId == c.remoteId) }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(c.logo, c.name, Modifier.size(54.dp, 40.dp), fit = true, small = true); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) { T(c.name, Modifier.weight(1f, false), 14.sp * app.config.nameSize, weight = FontWeight.Medium, lines = if (app.config.twoLineNames) 2 else 1); app.markOf(c)?.let { Spacer(Modifier.width(8.dp)); Mark(it) } }
            if (on != null) { Spacer(Modifier.height(2.dp)); T(on.title, size = 12.sp, color = C.muted); Spacer(Modifier.height(4.dp)); Progress((now - on.start).toFloat() / (on.stop - on.start)) }
        }
        val fav = app.isFavourite(c)
        IconBtn(if (fav) Icons.Filled.Star else Icons.Outlined.StarBorder, if (fav) "Remove from Favorites" else "Add to Favorites", tint = if (fav) C.accent else C.muted, size = 20.dp) { app.favourite(c) }
    }
}

@Composable
internal fun Progress(part: Float, modifier: Modifier = Modifier.fillMaxWidth()) = Box(modifier.height(3.dp).clip(RoundedCornerShape(2.dp)).background(C.line)) { Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(C.accent)) }

@Composable
private fun ColumnScope.Preview(app: App) {
    val c = app.playing?.channel; val now = LocalNow.current
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(12.dp)).background(Color.Black).clickable(enabled = c != null && !app.isStation(c)) { app.theatre = true }, Alignment.Center) {
        if (c == null) Image(painterResource("mark.png"), null, Modifier.size(130.dp), alpha = .5f) else if (app.isStation(c)) Picture(c.logo, c.name, Modifier.size(150.dp), fit = true) else Screen(app)
    }
    Spacer(Modifier.height(12.dp))
    if (c == null) { app.problem?.let { T(it, color = C.bad, lines = 4) } ?: T("Choose a channel to watch it here. Click it again for the full window.", color = C.muted, lines = 3)
        Spacer(Modifier.height(14.dp)); Btn("Multi-Watch", main = false, icon = Icons.Filled.GridView) { app.multi.open(null) }; T("Up to four channels at once", Modifier.padding(top = 6.dp), 12.5.sp, C.muted); return }
    Row(verticalAlignment = Alignment.CenterVertically) {
        T(c.name, Modifier.weight(1f), 17.sp, weight = FontWeight.SemiBold)
        IconBtn(if (app.player.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Mute", size = 20.dp) { app.player.mute() }
        app.isRecording(c).let { rec -> IconBtn(if (rec) Icons.Filled.StopCircle else Icons.Filled.FiberManualRecord, if (rec) "Stop recording" else "Record", tint = if (rec) C.record else C.text, size = 20.dp) { app.recordNow(c) } }
        IconBtn(Icons.Filled.VisibilityOff, "Hide this channel", size = 20.dp) { app.stop(); app.tap(c); app.say("${c.name} is hidden. Edit, above the list, brings it back.") }
        if (!app.isStation(c)) IconBtn(Icons.Filled.GridView, "Multi-Watch", size = 20.dp) { app.multi.open(c) }
        IconBtn(Icons.Filled.Stop, "Stop", size = 20.dp) { app.stop() }; if (!app.isStation(c)) IconBtn(Icons.Filled.OpenInFull, "Full window", size = 20.dp) { app.theatre = true }
    }
    val day = remember(app.guide, c, now) { app.guide?.day(c).orEmpty().filter { it.stop > now } }
    if (day.isEmpty()) T(if (app.guideLoading) "Loading the guide…" else "No guide for this channel", color = C.muted)
    else LazyColumn(Modifier.weight(1f)) {
        items(day.take(30)) { p ->
            val on = p.start <= now
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row { T(clock(p.start), Modifier.width(76.dp), 13.sp, if (on) C.accent else C.muted); T(p.title, size = 13.5.sp, weight = if (on) FontWeight.SemiBold else FontWeight.Normal, lines = 2) }
                if (on && p.about != null) T(p.about, Modifier.padding(start = 76.dp, top = 4.dp), 12.sp, C.muted, lines = 5)
            }
        }
    }
}

/** What can be done with [p] on [ch]: watch it, from the start or from the past, and record it. */
@Composable
internal fun ProgrammeButtons(app: App, ch: Channel, p: Programme) {
    val now = LocalNow.current; val past = ch.archiveDays?.let { now - p.start < it * 86_400_000L } == true
    if (p.stop <= now) {
        if (past) { Btn("Watch", icon = Icons.Filled.PlayArrow) { app.watchPast(ch, p) }; Btn("Save to this computer", main = false, icon = Icons.Filled.Download) { app.record(ch, p.title, p.start, p.stop) } }
        else T("Over", color = C.muted)
        return
    }
    if (p.start <= now) { Btn("Watch channel", icon = Icons.Filled.PlayArrow) { app.watch(ch, asked = true) }; if (past) Btn("From the start", main = false, icon = Icons.Filled.Replay) { app.watchPast(ch, p) } }
    val rec = app.recording(ch, p.start, p.stop)
    if (rec == null) Btn("Record", main = false, icon = Icons.Filled.FiberManualRecord) { app.record(ch, p.title, p.start, p.stop) } else Btn(if (rec.state == RecState.RUNNING) "Stop recording" else "Don't record", main = false, icon = Icons.Filled.StopCircle) { app.recorder.stop(rec.id) }
}

@Composable
internal fun Chip(name: String, on: Boolean, onClick: () -> Unit) = Box(Modifier.pressable(on, 18.dp, C.cell, onClick).padding(14.dp, 7.dp)) { T(name, size = 13.sp, weight = if (on) FontWeight.SemiBold else FontWeight.Medium) }
internal fun dayOf(ms: Long): java.time.LocalDate = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
internal fun dayName(d: java.time.LocalDate): String = when (d.toEpochDay() - java.time.LocalDate.now().toEpochDay()) { 0L -> "Today"; 1L -> "Tomorrow"; -1L -> "Yesterday"; else -> java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH).format(d) }

/** A small window in the middle; clicking beside it is [onAway]. */
@Composable
internal fun Popup(wide: androidx.compose.ui.unit.Dp, onAway: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onAway), Alignment.Center) {
    Column(Modifier.width(wide).clip(RoundedCornerShape(20.dp)).background(Color(0xFF0C262B)).border(1.dp, C.line, RoundedCornerShape(20.dp)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}.padding(26.dp), content = content)
}

@Composable
private fun CloseWindow(app: App, onClose: () -> Unit) = Popup(500.dp, { app.closing = false }) {
    val n = app.recorder.running.size
    T(if (n > 0) "A recording is running" else if (app.casting) "Your TV is playing from here" else "A recording is coming up", size = 20.sp, weight = FontWeight.Bold)
    T(if (n > 0) "Closing the app ends it. What's saved so far is kept." else if (app.casting) "Closing the app stops it. You can minimise the app instead." else "The app records only while it's open. You can minimise it instead.", Modifier.padding(top = 8.dp, bottom = 20.dp), color = C.muted, lines = 3)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Btn("Keep it open") { app.closing = false }; Btn("Close anyway", main = false, onClick = onClose) }
}

@Composable
private fun RecordingsPage(app: App) = Column(Modifier.fillMaxSize().padding(24.dp)) {
    val now = LocalNow.current; var deleting by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { T("Recordings", size = 26.sp, weight = FontWeight.Bold); T("Saved in ${app.recordFolder().path}", Modifier.padding(top = 2.dp), 12.5.sp, C.muted) }
        Btn("Open folder", main = false, icon = Icons.Filled.FolderOpen) { if (!openFolder(app.recordFolder().apply { mkdirs() })) app.say("The folder couldn't be opened.") }
        Spacer(Modifier.width(8.dp)); Btn("Change folder", main = false) { chooseFolder(app.recordFolder())?.let { f -> app.set { it.copy(recordTo = f.path) } } }
    }
    Spacer(Modifier.height(16.dp)); val all = app.config.recordings
    if (all.isEmpty()) return@Column Hint("No recordings yet", "Click a programme in the Guide and choose Record, or press the round button while watching a channel. The app must stay open while it records.")
    val state = rememberLazyListState()
    val waiting = all.filter { it.state == RecState.RUNNING || it.state == RecState.PLANNED }.sortedBy { it.start }; val saved = all.filter { it !in waiting }.sortedByDescending { it.start }
    Box { LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((name, l) in listOf("Now and coming up" to waiting, "Saved" to saved)) if (l.isNotEmpty()) {
            item(name) { T(name, Modifier.padding(top = 8.dp, bottom = 4.dp), 16.sp, weight = FontWeight.SemiBold) }
            items(l, key = { it.id }) { r ->
                val ready = r.there && r.state != RecState.RUNNING
                Row(Modifier.fillMaxWidth().pressable(idle = C.cell) { if (ready) app.play(r) }.padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Picture(r.logo, r.channel, Modifier.size(54.dp, 40.dp), fit = true, small = true); Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        T(r.title, size = 15.sp, weight = FontWeight.SemiBold); T("${r.channel} · ${dayName(dayOf(r.start))}, ${clock(r.start)} – ${clock(r.stop)}", Modifier.padding(top = 2.dp), 12.5.sp, C.muted)
                        val bytes = app.recorder.sizes[r.id] ?: r.size
                        val line = when (r.state) { RecState.RUNNING -> if (r.past) "Saving, ${megabytes(bytes)}" else "Recording, ${megabytes(bytes)}"; RecState.PLANNED -> if (r.start <= now) "Starting…" else "Will record"
                            RecState.DONE -> megabytes(bytes) + if (r.drive != null) ", in Google Drive" else ""; RecState.CUT -> "Not whole, ${megabytes(bytes)}. ${r.note.orEmpty()}"; RecState.FAILED -> "Failed. ${r.note.orEmpty()}"; RecState.MISSED -> "Missed. ${r.note.orEmpty()}" }
                        T(app.saved.doing?.takeIf { it.id == r.id }?.let { "$line. ${it.step}, ${it.percent}%" } ?: line, Modifier.padding(top = 2.dp), 12.5.sp, when (r.state) { RecState.RUNNING -> C.record; RecState.FAILED, RecState.MISSED -> C.bad; else -> C.muted }, lines = 2)
                    }
                    when {
                        r.state == RecState.RUNNING -> Btn("Stop", main = false, icon = Icons.Filled.StopCircle) { app.recorder.stop(r.id) }
                        r.state == RecState.PLANNED -> Btn("Don't record", main = false) { app.recorder.stop(r.id) }
                        deleting == r.id -> { Btn("Delete") { deleting = null; app.recorder.delete(r.id) }; Spacer(Modifier.width(8.dp)); Btn("Keep", main = false) { deleting = null } }
                        else -> { if (ready) { IconBtn(Icons.Filled.PushPin, if (r.keep) "Kept as it is, whatever its age" else "Always keep", tint = if (r.keep) C.accent else C.muted, size = 20.dp) { app.set { c -> c.copy(recordings = c.recordings.map { if (it.id == r.id) it.copy(keep = !r.keep) else it }) } }; IconBtn(Icons.Filled.PlayArrow, "Play") { app.play(r) } }; IconBtn(Icons.Filled.Delete, "Delete", size = 20.dp) { if (r.file == null) app.recorder.delete(r.id) else deleting = r.id } }
                    }
                }
            }
        }
    }; Bar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) }
}
private fun megabytes(b: Long) = if (b >= 1L shl 30) "%.1f GB".format(b / (1L shl 30).toDouble()) else "${b shr 20} MB"
private fun chooseFolder(now: java.io.File): java.io.File? {
    runCatching { javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName()) }
    val c = javax.swing.JFileChooser(now.takeIf { it.isDirectory } ?: java.io.File(System.getProperty("user.home"))).apply { fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY; dialogTitle = "Folder for recordings" }
    return if (c.showDialog(null, "Choose") == javax.swing.JFileChooser.APPROVE_OPTION) c.selectedFile else null
}

private const val HALF = 1_800_000L

@Composable
private fun GuidePage(app: App, c: Catalogue) {
    val now = LocalNow.current
    var from by remember { mutableStateOf(now / HALF * HALF) }
    var chosen by remember { mutableStateOf<Pair<Channel, Programme>?>(null) }
    val counts = remember(c) { c.channels.groupingBy { it.categoryRemoteId }.eachCount() }
    val list = remember(c, app.liveCategory, app.config.favourites) { app.channelsIn(app.liveCategory).filterNot(::isDivider) }
    val favourites = remember(c, app.config.favourites) { app.channelsIn(FAVOURITES).size }
    Row(Modifier.fillMaxSize().padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Categories(c.liveCategories, app.liveCategory, counts, c.channels.size, favourites) { app.liveCategory = it }
        BoxWithConstraints(Modifier.weight(1f)) {
            // As far back as the furthest catch-up of the channels listed.
            val back = remember(list) { maxOf(2 * HALF, (list.maxOfOrNull { it.archiveDays ?: 0 } ?: 0).coerceAtMost(7) * 48 * HALF) }
            val names = 210.dp; val span = 6 * HALF; val wide = maxWidth - names - 12.dp
            fun x(t: Long) = wide * ((t - from).toFloat() / span)
            Column {
                Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.width(names)) {
                        IconBtn(Icons.Filled.ChevronLeft, "Earlier", size = 22.dp) { from = maxOf(from - 3 * HALF, now / HALF * HALF - back) }
                        TextButton({ from = now / HALF * HALF }) { Text("Now") }
                        IconBtn(Icons.Filled.ChevronRight, "Later", size = 22.dp) { from = minOf(from + 3 * HALF, now + 46 * 2 * HALF) }
                    }
                    for (i in 0 until 6) T(clock(from + i * HALF), Modifier.width(wide / 6), 13.sp, C.muted)
                }
                val today = java.time.LocalDate.now(); val shown = dayOf(from)
                Row(Modifier.padding(bottom = 8.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                    for (d in dayOf(now - back).toEpochDay()..today.toEpochDay() + 2) { val day = java.time.LocalDate.ofEpochDay(d)
                        Chip(dayName(day), day == shown) { from = if (day == today) now / HALF * HALF else (from + (d - shown.toEpochDay()) * 48 * HALF).coerceIn(now / HALF * HALF - back, now + 46 * 2 * HALF) } }
                }
                if (app.guide == null || app.guide!!.channels == 0) T(if (app.guideLoading) "Loading the guide…" else "This playlist has no guide. You can add an XMLTV guide link to it in Settings.", Modifier.padding(8.dp), color = C.muted, lines = 2)
                Box(Modifier.weight(1f)) {
                    val state = rememberLazyListState()
                    LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(list, key = { it.remoteId }) { ch ->
                            Row(Modifier.fillMaxWidth().height(50.dp + ((app.config.nameSize - 1) * 35).coerceAtLeast(0f).dp)) {
                                Row(Modifier.width(names - 6.dp).fillMaxHeight().pressable(idle = C.cell) { app.watch(ch, asked = true) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Picture(ch.logo, ch.name, Modifier.size(40.dp, 30.dp), fit = true, small = true); Spacer(Modifier.width(8.dp)); T(ch.name, Modifier.weight(1f), 13.sp * app.config.nameSize, weight = FontWeight.Medium, lines = 2); Mark(app.markOf(ch), Modifier.padding(start = 4.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.width(wide).fillMaxHeight().clip(RoundedCornerShape(8.dp))) {
                                    for (p in app.guide?.day(ch).orEmpty()) if (p.stop > from && p.start < from + span) {
                                        val a = maxOf(p.start, from); val b = minOf(p.stop, from + span)
                                        Box(Modifier.offset(x = x(a)).width((x(b) - x(a) - 3.dp).coerceAtLeast(2.dp)).fillMaxHeight()
                                            .pressable(chosen?.second === p, 6.dp, if (now in p.start until p.stop) C.hover else C.cell) { if (chosen?.second === p && now in p.start until p.stop) app.watch(ch, asked = true) else chosen = ch to p }.padding(horizontal = 8.dp), Alignment.CenterStart) { Row(verticalAlignment = Alignment.CenterVertically) { if (app.recording(ch, p.start, p.stop) != null) Icon(Icons.Filled.FiberManualRecord, "Will record", Modifier.padding(end = 4.dp).size(12.dp), C.record); T(p.title, size = 12.5.sp, lines = 2, color = if (p.stop <= now && ch.archiveDays == null) C.muted else C.text) } }
                                    }
                                }
                            }
                        }
                    }
                    if (now in from until from + span) Box(Modifier.offset(x = names + x(now)).width(2.dp).fillMaxHeight().background(C.accent))
                    Bar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
                chosen?.let { (ch, p) ->
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(12.dp)).background(C.panel).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            T(p.title, size = 16.sp, weight = FontWeight.SemiBold); T("${ch.name} · ${clock(p.start)} – ${clock(p.stop)}", size = 12.5.sp, color = C.accent)
                            p.about?.let { T(it, Modifier.padding(top = 4.dp), 12.5.sp, C.muted, lines = 3) }
                        }
                        Spacer(Modifier.width(12.dp)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ProgrammeButtons(app, ch, p) }
                    }
                }
            }
        }
    }
}

@Composable
private fun <X> Posters(app: App, categories: List<Category>, chosen: String, all: List<X>, hint: String, category: (X) -> String?, id: (X) -> String, name: (X) -> String, poster: (X) -> String?, year: (X) -> Int?, mark: (X) -> String?, liked: (X) -> Boolean, begun: List<X>,
                        grid: LazyGridState, text: String, onText: (String) -> Unit, onCategory: (String) -> Unit, onOpen: (X) -> Unit) {
    val counts = remember(all) { all.groupingBy(category).eachCount() }
    val likes = remember(all, app.config.favourites) { all.count(liked) }
    val inCategory = remember(all, chosen, if (chosen == FAVOURITES) likes else 0, if (chosen == CONTINUE) begun else null) { when (chosen) { ALL -> all; FAVOURITES -> all.filter(liked); CONTINUE -> begun; else -> all.filter { category(it) == chosen } } }
    val list = found(if (text.isBlank()) inCategory else all, text, name)
    Row(Modifier.fillMaxSize().padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Categories(categories, if (text.isBlank()) chosen else "", counts, all.size, likes, begun.size) { onText(""); onCategory(it) }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Search(text, hint, Modifier.weight(1f), onText); Spacer(Modifier.width(10.dp)); Btn(words(R.string.discover_help), main = false, icon = Icons.Filled.AutoAwesome) { app.choose.open() } }; Spacer(Modifier.height(10.dp))
            if (list.isEmpty()) Hint(if (all.isEmpty() || text.isBlank()) "Nothing here" else "Nothing found", if (all.isEmpty()) "This playlist doesn't have any." else if (text.isBlank() && chosen == FAVOURITES) "Open one and press the star to keep it here." else "Try another word or category.")
            else Box {
                LazyVerticalGrid(GridCells.Adaptive(142.dp), Modifier.fillMaxSize().padding(end = 14.dp), grid, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(list, key = id) { x ->
                        Column(Modifier.pressable(radius = 10.dp) { onOpen(x) }.padding(5.dp)) {
                            Box {
                                Picture(poster(x), name(x), Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(RoundedCornerShape(8.dp)).background(C.cell))
                                Mark(mark(x), Modifier.align(Alignment.TopEnd).padding(6.dp)); if (liked(x)) Icon(Icons.Filled.Star, "Favorite", Modifier.align(Alignment.TopStart).padding(6.dp).size(18.dp), C.accent)
                            }
                            T(name(x), Modifier.padding(top = 6.dp).height(36.dp), 12.5.sp, weight = FontWeight.Medium, lines = 2); T(year(x)?.toString().orEmpty(), size = 11.sp, color = C.muted)
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bar)
            }
        }
    }
}

// Kept outside the pages, so going back from a film returns to the same place.
private val movieGrid = LazyGridState(); private val seriesGrid = LazyGridState()
private var movieText by mutableStateOf(""); private var seriesText by mutableStateOf("")

@Composable
private fun MoviesPage(app: App, c: Catalogue) { val scope = rememberCoroutineScope()
    Posters<Movie>(app, c.movieCategories, app.movieCategory, c.movies, "Search all movies", { it.categoryRemoteId }, { it.remoteId }, { it.name }, { it.poster }, { it.year }, app::markOf, app::isFavourite, remember(c, app.config.places) { app.moviesBegun() }, movieGrid, movieText, { movieText = it },
        { app.movieCategory = it; scope.top(movieGrid) }, app::open) }
@Composable
private fun SeriesPage(app: App, c: Catalogue) { val scope = rememberCoroutineScope()
    Posters<Series>(app, c.seriesCategories, app.seriesCategory, c.series, "Search all TV shows", { it.categoryRemoteId }, { it.remoteId }, { it.name }, { it.poster }, { it.year }, app::markOf, app::isFavourite, remember(c, app.config.places) { app.showsBegun() }, seriesGrid, seriesText, { seriesText = it },
        { app.seriesCategory = it; scope.top(seriesGrid) }, app::open) }
private fun kotlinx.coroutines.CoroutineScope.top(g: LazyGridState) { launch { g.scrollToItem(0) } }

@Composable
private fun Back(app: App) = Row(Modifier.pressable { app.closeDetail() }.padding(end = 14.dp, top = 6.dp, bottom = 6.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = C.accent); Spacer(Modifier.width(8.dp)); T("Back", weight = FontWeight.Medium)
}

@Composable
private fun MoviePage(app: App) = Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState())) {
    val m = app.movie!!; val d = app.movieDetail
    Back(app); Spacer(Modifier.height(16.dp))
    Row {
        Picture(m.poster ?: d?.movie?.poster, m.name, Modifier.width(250.dp).aspectRatio(2f / 3).clip(RoundedCornerShape(12.dp)).background(C.cell)); Spacer(Modifier.width(28.dp))
        Column(Modifier.widthIn(max = 760.dp)) {
            T(m.name, size = 28.sp, weight = FontWeight.Bold, lines = 3); Spacer(Modifier.height(8.dp))
            T(listOfNotNull((m.year ?: d?.movie?.year)?.toString(), d?.durationSecs?.takeIf { it > 0 }?.let { "${it / 60} min" }, d?.genre, (m.rating ?: d?.movie?.rating)?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }).joinToString("  ·  "), color = C.muted, lines = 2)
            // Its place is kept while it's empty: Play mustn't move under the mouse.
            Row(Modifier.padding(top = 14.dp).height(26.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                for (x in app.stats[m.streamUrl]?.short((d?.durationSecs ?: 0) <= 0, java.util.Locale.ENGLISH).orEmpty()) Box(Modifier.border(1.dp, C.accent.copy(alpha = .6f), RoundedCornerShape(50)).padding(10.dp, 4.dp)) { T(x, size = 12.sp, weight = FontWeight.SemiBold) }
            }
            Spacer(Modifier.height(16.dp))
            val p = app.place(Kind.MOVIE, m.remoteId)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (p != null && !app.seen(p)) { Btn("Resume at ${span(p.at)}", icon = Icons.Filled.PlayArrow) { app.start(m, true) }; Btn("From the start", main = false, icon = Icons.Filled.Replay) { app.start(m, false) } }
                else Btn("Play", icon = Icons.Filled.PlayArrow) { app.start(m, false) }
                app.isFavourite(m).let { f -> Btn(if (f) "In Favorites" else "Add to Favorites", main = false, icon = if (f) Icons.Filled.Star else Icons.Outlined.StarBorder) { app.favourite(m) } }
                Btn("File Info", main = false, icon = Icons.Outlined.Info) { app.showFile(m.name, d?.file, d?.durationSecs, m.streamUrl) }
            }
            Spacer(Modifier.height(20.dp))
            app.detailProblem?.let { T(it, color = C.bad, lines = 3) }
            d?.plot?.let { T(it, size = 15.sp, lines = 14) }
            d?.director?.takeIf { it.isNotBlank() }?.let { T("Director: $it", Modifier.padding(top = 14.dp), 13.sp, C.muted, lines = 2) }; d?.cast?.takeIf { it.isNotBlank() }?.let { T("Cast: $it", Modifier.padding(top = 6.dp), 13.sp, C.muted, lines = 4) }
        }
    }
}

@Composable
private fun ShowPage(app: App) = Column(Modifier.fillMaxSize().padding(20.dp)) {
    val s = app.show!!; val d = app.showDetail
    Back(app); Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(250.dp)) {
            Picture(s.poster, s.name, Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(RoundedCornerShape(12.dp)).background(C.cell))
            T(listOfNotNull(s.year?.toString(), d?.genre, s.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }).joinToString("  ·  "), Modifier.padding(top = 10.dp, bottom = 10.dp), 13.sp, C.muted, lines = 3)
            app.isFavourite(s).let { f -> Btn(if (f) "In Favorites" else "Add to Favorites", main = false, icon = if (f) Icons.Filled.Star else Icons.Outlined.StarBorder) { app.favourite(s) } }
        }
        Spacer(Modifier.width(28.dp))
        Column(Modifier.weight(1f)) {
            T(s.name, size = 28.sp, weight = FontWeight.Bold, lines = 2); d?.plot?.takeIf { it.isNotBlank() }?.let { T(it, Modifier.padding(top = 8.dp), lines = 4, color = C.muted) }; Spacer(Modifier.height(14.dp))
            when {
                app.detailProblem != null -> T(app.detailProblem!!, color = C.bad, lines = 3)
                d == null -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                d.episodes.isEmpty() -> T("The playlist has no episodes for this show.", color = C.muted)
                else -> {
                    val seasons = remember(d) { d.episodes.map { it.season }.distinct() }
                    // Opens on the season last watched.
                    var season by remember(d) { mutableStateOf(d.episodes.filter { app.place(Kind.SERIES, it.remoteId) != null }.maxByOrNull { app.place(Kind.SERIES, it.remoteId)!!.seen }?.season ?: seasons.first()) }
                    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { for (n in seasons) Box(Modifier.pressable(n == season, idle = C.cell) { season = n }.padding(14.dp, 9.dp)) { T(if (n == 0) "Specials" else "Season $n", weight = FontWeight.Medium) } }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(d.episodes.filter { it.season == season }, key = { it.remoteId }) { e ->
                            val p = app.place(Kind.SERIES, e.remoteId)
                            Row(Modifier.fillMaxWidth().pressable(idle = C.cell) { app.start(s, d.episodes, e, true) }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Picture(e.thumb, "${e.number}", Modifier.size(128.dp, 72.dp).clip(RoundedCornerShape(6.dp)).background(C.cell)); Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    T("${e.number}. ${e.title}", weight = FontWeight.SemiBold); e.plot?.takeIf { it.isNotBlank() }?.let { T(it, Modifier.padding(top = 3.dp), 12.5.sp, C.muted, lines = 2) }
                                    if (p != null && !app.seen(p)) { Spacer(Modifier.height(6.dp)); Progress(p.at.toFloat() / p.length, Modifier.width(180.dp)) }
                                }
                                if (app.seen(p)) Icon(Icons.Filled.CheckCircle, "Watched", tint = C.accent) else e.durationSecs?.takeIf { it > 0 }?.let { T("${it / 60} min", size = 12.sp, color = C.muted) }
                                IconBtn(Icons.Outlined.Info, "File Info") { app.showFile("${s.name} · S${e.season} E${e.number}", e.file, e.durationSecs, e.streamUrl) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val FileLine.label get() = when (this) { FileLine.RESOLUTION -> "Resolution"; FileLine.HDR -> "HDR"; FileLine.FRAMES -> "Frame rate"; FileLine.VIDEO -> "Video"; FileLine.SOUND -> "Sound"
    FileLine.SUBTITLES -> "Subtitles"; FileLine.SIZE -> "Size"; FileLine.LENGTH -> "Length"; FileLine.BITRATE -> "Bitrate"; FileLine.TYPE -> "File type" }

@Composable
private fun FileWindow(app: App, f: App.FileShown) = Popup(480.dp, app::closeFile) {
    T(f.title, size = 20.sp, weight = FontWeight.Bold, lines = 2); Spacer(Modifier.height(14.dp))
    val lines = remember(f) { f.info?.lines(java.util.Locale.ENGLISH).orEmpty() }
    for ((k, v) in lines) Row(Modifier.padding(vertical = 5.dp)) { T(k.label, Modifier.width(120.dp), 13.5.sp, C.muted); T(v, size = 14.sp, lines = 12) }
    if (f.reading) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); T("Reading the file…", size = 13.sp, color = C.muted) }
    else if (lines.isEmpty()) T("The provider gives no details, and the file couldn't be read.", lines = 3)
    Spacer(Modifier.height(18.dp)); Row(Modifier.fillMaxWidth(), Arrangement.End) { Btn("Close", onClick = app::closeFile) }
}

/** What Live TV shows: categories on the left, the chosen one's channels on the right. */
@Composable
private fun HideWindow(app: App) { val c = app.whole ?: return
    val none = remember(c) { c.channels.any { it.categoryRemoteId == null } }
    val cats = remember(c) { c.liveCategories.map { it.remoteId to it.name } + if (none) listOf(null to "Other channels") else emptyList() }
    val counts = remember(c) { c.channels.groupingBy { it.categoryRemoteId }.eachCount() }
    var at by remember(c) { mutableStateOf(cats.find { it.first == app.liveCategory }?.first ?: cats.firstOrNull()?.first) }; var text by remember { mutableStateOf("") }
    val all = remember(c, at) { c.channels.filter { it.categoryRemoteId == at && !isDivider(it) } }; val list = found(if (text.isBlank()) all else c.channels, text) { it.name }
    val states = remember(app.config.hidden, c, text.isBlank(), at, list) { list.map { it.categoryRemoteId }.distinct().associateWith(app::shown) }
    @Composable fun line(name: String, note: String, on: Boolean, chosen: Boolean, onTick: () -> Unit, onRow: () -> Unit) = Row(Modifier.fillMaxWidth().height(42.dp).pressable(chosen, onClick = onRow).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, { onTick() }); T(name, Modifier.weight(1f), 13.5.sp, if (on) C.text else C.muted); T(note, size = 11.sp, color = C.muted) }
    Popup(900.dp, { app.hiding = false }) {
        Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { T("Hide or show channels", size = 20.sp, weight = FontWeight.Bold); T("Only what's ticked shows on Live TV, in the guide and in SportsHub. Nothing is deleted.", Modifier.padding(top = 4.dp), 12.5.sp, C.muted) }; Btn("Done") { app.hiding = false } }
        Spacer(Modifier.height(14.dp)); Search(text, "Find a channel") { text = it }; Spacer(Modifier.height(10.dp))
        Row(Modifier.height(440.dp), Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(360.dp)) {
                Row(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) { Chip("Show all", false) { app.showCategories(cats.map { it.first }, true) }; Chip("Hide all", false) { app.showCategories(cats.map { it.first }, false) } }
                Box { val s = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), s) { items(cats) { (id, name) -> val on = app.isShown(id); line(name, "${counts[id] ?: 0}", on, id == at && text.isBlank(), { app.showCategories(listOf(id), !on) }) { text = ""; at = id } } }; Bar(s, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) }
            }
            Column(Modifier.weight(1f)) {
                if (text.isBlank()) Row(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) { Chip("Show all", false) { app.showChannels(at, true) }; Chip("Hide all", false) { app.showChannels(at, false) } }
                Box { val s = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), s) { items(list, key = { it.remoteId }) { ch -> line(ch.name, "", states[ch.categoryRemoteId]?.isOn(ch.remoteId) != false, false, { app.tap(ch) }) { app.tap(ch) } } }; Bar(s, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) }
            }
        }
    }
}

/** Help Me Choose: one question at a time, then five posters. */
@Composable
private fun ChoosePage(app: App) { val d = app.choose; val five = d.five
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row(Modifier.pressable { d.back() }.padding(end = 14.dp, top = 6.dp, bottom = 6.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = C.accent); Spacer(Modifier.width(8.dp)); T("Back", weight = FontWeight.Medium) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) {
            when {
                d.looking && five == null -> CircularProgressIndicator(Modifier.size(34.dp), strokeWidth = 3.dp)
                five != null -> {
                    T(words(if (five.isEmpty()) R.string.discover_none else if (d.over) R.string.discover_over else R.string.discover_results), size = 24.sp, weight = FontWeight.Bold); Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { for (p in five) Column(Modifier.width(158.dp).pressable(radius = 10.dp) { app.open(p) }.padding(6.dp)) {
                        Picture(p.poster, p.name, Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(RoundedCornerShape(8.dp)).background(C.cell)); T(p.name, Modifier.padding(top = 6.dp).height(36.dp), 12.5.sp, weight = FontWeight.Medium, lines = 2); T(p.year?.toString().orEmpty(), size = 11.sp, color = C.muted) } }
                    Spacer(Modifier.height(20.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { if (five.isNotEmpty() && !d.over) Btn(words(R.string.discover_more), enabled = !d.looking) { d.next() }; Btn(words(R.string.discover_again), main = false) { d.open() } }
                }
                else -> { val q = d.questions[d.step]; val a = d.answers
                    T(words(q.text), size = 26.sp, weight = FontWeight.Bold); Spacer(Modifier.height(22.dp))
                    @Composable fun line(name: String, icon: ImageVector? = null, to: Answers) = Row(Modifier.width(380.dp).padding(vertical = 4.dp).pressable(radius = 24.dp, idle = C.cell) { d.answer(to) }.padding(20.dp, 12.dp), Arrangement.Center, Alignment.CenterVertically) { if (icon != null) { Icon(icon, null, Modifier.size(20.dp), C.accent); Spacer(Modifier.width(10.dp)) }; T(name, size = 15.sp, weight = FontWeight.Medium) }
                    when (q) {
                        Question.KIND -> { line("Movies", Icons.Filled.Movie, a.copy(kind = Kind.MOVIE)); line("TV Shows", Icons.Filled.VideoLibrary, a.copy(kind = Kind.SERIES)) }
                        Question.MOOD -> for (two in Mood.of(a.kind).chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (m in two) line(words(m.label), to = a.copy(mood = m)) }
                        Question.TIME -> for (t in Span.entries) t.label(a.kind)?.let { line(words(it), to = a.copy(time = t)) }
                        Question.AGE -> for (t in Age.entries) line(words(t.label), to = a.copy(age = t))
                    }
                }
            }
            if (d.noKey && (five != null || d.questions[d.step] == Question.AGE)) T(words(R.string.discover_key), Modifier.padding(top = 20.dp), 12.5.sp, C.muted, lines = 2)
        }
    }
}

/** The quality question, in the middle of the window, as on the TV app. */
@Composable
private fun QualityWindow(q: QualityAsk, onClose: () -> Unit) = Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onClose), Alignment.Center) {
    Row(Modifier.width(620.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF0C262B)).border(1.dp, C.line, RoundedCornerShape(20.dp)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}.padding(24.dp)) {
        Picture(q.poster, q.title, Modifier.width(170.dp).aspectRatio(2f / 3).clip(RoundedCornerShape(10.dp)).background(C.cell)); Spacer(Modifier.width(22.dp))
        Column(Modifier.weight(1f)) {
            T("Choose a quality", size = 20.sp, weight = FontWeight.Bold); T(q.title, Modifier.padding(top = 4.dp, bottom = 14.dp), color = C.muted, lines = 2)
            for (c in q.choices) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).pressable(idle = C.cell, onClick = c.start).padding(14.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { T(c.label, Modifier.weight(1f), 15.sp, weight = FontWeight.SemiBold); Icon(Icons.Filled.PlayArrow, null, tint = C.accent) }
        }
    }
}

@Composable
private fun PlaylistForm(app: App) = Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Alignment.TopCenter) {
    val old = app.editing
    var type by remember { mutableStateOf(old?.type ?: PlaylistType.XTREAM) }
    var name by remember { mutableStateOf(old?.name.orEmpty()) }; var url by remember { mutableStateOf(old?.url.orEmpty()) }; var user by remember { mutableStateOf(old?.user.orEmpty()) }
    var password by remember { mutableStateOf(old?.password.orEmpty()) }; var epg by remember { mutableStateOf(old?.epgUrl.orEmpty()) }; var backup by remember { mutableStateOf(old?.backup.orEmpty()) }; var vpn by remember { mutableStateOf(old?.vpn.orEmpty()) }
    val busy = app.step != null
    Column(Modifier.width(520.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource("mark.png"), null, Modifier.size(130.dp)); T(if (old != null) "Change playlist" else "Add your playlist", Modifier.padding(top = 12.dp, bottom = 16.dp), 24.sp, weight = FontWeight.Bold)
        Row(Modifier.clip(RoundedCornerShape(10.dp)).background(C.panel).padding(4.dp)) { for ((t, n) in listOf(PlaylistType.XTREAM to "Xtream Codes", PlaylistType.M3U to "M3U link or file")) Box(Modifier.width(200.dp).pressable(type == t) { type = t }.padding(10.dp), Alignment.Center) { T(n, weight = FontWeight.Medium) } }
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Name (optional)", name) { name = it }
            if (type == PlaylistType.XTREAM) { Field("Server address", url, hint = "http://example.com:8080") { url = it }; Field("Username", user) { user = it }; Field("Password", password, secret = true) { password = it } }
            else Row(verticalAlignment = Alignment.CenterVertically) { Field("Playlist link", url, Modifier.weight(1f), hint = "http://…/playlist.m3u") { url = it }; Spacer(Modifier.width(10.dp)); Btn("Choose file", main = false, icon = Icons.Filled.FolderOpen) { chooseFile()?.let { url = fileLink(it); if (name.isBlank()) name = it.nameWithoutExtension } } }
            Field("Backup address (optional): used when the first one doesn't answer", backup, hint = "http://…") { backup = it }
            Field("TV guide link (optional, XMLTV)", epg) { epg = it }
            val list by vpns.list.collectAsState()
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).pressable(radius = 10.dp, idle = C.cell) { app.choosingVpn = VpnChoice(vpn) { vpn = it } }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.VpnKey, null, Modifier.size(20.dp), if (vpn.isEmpty()) C.muted else C.accent); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { T("VPN (optional)", weight = FontWeight.Medium); T("Send only this playlist through a VPN", size = 12.5.sp, color = C.muted) }
                T(if (vpn.isEmpty()) "Off" else list.find { it.id == vpn }?.name ?: "Missing", color = if (vpn.isEmpty()) C.muted else C.accent); Icon(Icons.Filled.ChevronRight, null, tint = C.muted)
            }
        }
        app.problem?.let { T(it, Modifier.padding(top = 12.dp), color = C.bad, lines = 4) }
        Spacer(Modifier.height(16.dp))
        if (busy) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp); Spacer(Modifier.width(12.dp)); T(app.step!!) }
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (app.config.playlists.isNotEmpty()) Btn("Cancel", main = false) { app.adding = false; app.editing = null; app.problem = null }
            Btn("Save and open", enabled = url.isNotBlank() && (type == PlaylistType.M3U || user.isNotBlank())) {
                val second = backup.trim()
                if (second.isNotEmpty() && org.imdtv.iptvtv.data.net.Backups.backupAddress(Net.kind(type), second) == null) return@Btn app.wrong("That backup address isn't a web address. It looks like http://example.com:8080")
                val link = url.trim().let { if ("://" in it) it else "http://$it" }
                app.add(Playlist(old?.id ?: java.util.UUID.randomUUID().toString().take(8), name.trim().ifEmpty { if (type == PlaylistType.XTREAM) "Xtream" else "M3U playlist" }, type, link, user.trim(), password.trim(), epg.trim(), second, vpn))
            }
        }
        T("No playlist or channel links are built in. You can add and remove as many accounts as you want.", Modifier.padding(top = 18.dp), 12.5.sp, C.muted, lines = 2)
        T("Looking for playlists and services? Visit GhostCable.vip", Modifier.padding(top = 10.dp).pressable { browse("https://ghostcable.vip") }.padding(8.dp), color = C.accent)
    }
}

internal fun chooseFile(title: String = "Choose a playlist", kinds: String = "*.m3u;*.m3u8"): java.io.File? = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.LOAD).run { if (WINDOWS) file = kinds; isVisible = true; files.firstOrNull() }
/** Java itself can't open these on every Linux desktop; xdg-open can. */
private fun handOver(what: String, f: java.awt.Desktop.() -> Unit): Boolean = runCatching { if (WINDOWS) java.awt.Desktop.getDesktop().f() else ProcessBuilder("xdg-open", what).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start(); true }.getOrElse { log("Open: $it"); false }
fun browse(url: String) { handOver(url) { browse(java.net.URI(url)) } }
fun openFolder(f: java.io.File): Boolean = handOver(f.path) { open(f) }

@Composable
private fun SettingsPage(app: App) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 820.dp)) {
    @Composable fun heading(s: String) = T(s, Modifier.padding(top = 22.dp, bottom = 8.dp), 18.sp, weight = FontWeight.SemiBold)
    @Composable fun switch(title: String, about: String, on: Boolean, f: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).pressable(idle = C.cell) { f(!on) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { T(title, weight = FontWeight.Medium); T(about, Modifier.padding(top = 2.dp), 12.5.sp, C.muted, lines = 2) }; Switch(on, f)
    }
    T("Settings", size = 26.sp, weight = FontWeight.Bold)
    app.newVersion?.let { v -> Row(Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(12.dp)).background(C.chosen).padding(14.dp), verticalAlignment = Alignment.CenterVertically) { T("Version ${v.version} is ready", Modifier.weight(1f), weight = FontWeight.SemiBold); Btn("Get it") { browse(v.page) } } }
    heading("Playlists")
    var removing by remember { mutableStateOf<String?>(null) }
    for (p in app.config.playlists) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).pressable(p.id == app.config.active, idle = C.cell) { if (p.id != app.config.active) app.choose(p.id) }.padding(14.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(p.name, weight = FontWeight.Medium)
            val c = app.catalogue
            T(if (p.id != app.config.active) "Click to use" else if (app.step != null) app.step!! else if (c == null) app.problem ?: "Not loaded" else "${c.channels.size} channels · ${c.movies.size} movies · ${c.series.size} TV shows · guide for ${app.guide?.channels ?: 0} channels" + if (p.vpn.isEmpty()) "" else " · through its VPN", Modifier.padding(top = 2.dp), 12.5.sp, C.muted)
        }
        if (removing == p.id) { Btn("Remove") { removing = null; app.remove(p.id) }; Spacer(Modifier.width(8.dp)); Btn("Keep", main = false) { removing = null } }
        else {
            if (p.id == app.config.active) IconBtn(Icons.Filled.Refresh, "Refresh", size = 20.dp) { app.refresh() }
            IconBtn(Icons.Filled.Edit, "Change", size = 20.dp) { app.problem = null; app.editing = p.opened() }; IconBtn(Icons.Filled.Delete, "Remove", size = 20.dp) { removing = p.id }
        }
    }
    if (app.catalogue != null) app.problem?.let { T(it, Modifier.padding(6.dp), color = C.bad, lines = 3) }
    Spacer(Modifier.height(8.dp)); Btn("Add a playlist", icon = Icons.Filled.Add) { app.problem = null; app.adding = true }
    heading("Profiles"); ProfileSettings(app)
    if (app.config.profiles.size > 1) switch("Ask Who's Watching", "Choose a profile each time the app opens. Off: it opens on the last one used, unless that one has a PIN", app.config.askProfile) { on -> app.set { it.copy(askProfile = on) } }
    heading("Playing")
    switch("Ask which quality", "When a movie is in the playlist in more than one quality", app.config.askQuality) { on -> app.set { it.copy(askQuality = on) } }
    switch("Up Next", "Shows what follows in an episode's last 10 seconds, with Play Now", app.config.upNext) { on -> app.set { it.copy(upNext = on) } }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp)).background(C.cell).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { T("Skip Intro", weight = FontWeight.Medium); T(words(if (app.config.tmdbKey.isEmpty()) R.string.skip_expl_no_key else R.string.skip_expl), Modifier.padding(top = 2.dp, end = 12.dp), 12.5.sp, C.muted, lines = 3) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for ((m, n) in listOf(SkipMode.OFF to "Off", SkipMode.BUTTON to words(R.string.skip_button), SkipMode.AUTO to words(R.string.skip_auto))) Chip(n, app.skips.mode == m) { app.set { it.copy(skipIntro = m.name) } } }
    }
    switch(words(R.string.night_title), "Makes quiet voices easier to hear and loud moments softer. Turning it on or off while something plays takes a second", app.config.night, app::nightMode)
    switch("Keep the picture while changing channels", "The last picture stays until the next channel has one", app.config.keepPicture) { on -> app.set { it.copy(keepPicture = on) }; app.player.keepPicture = on }
    switch("Quality marks", "4K, FHD, HD or SD on channels and posters, from what they were when they played. Check Channels on Live TV marks a whole category", app.config.showMarks) { on -> app.set { it.copy(showMarks = on) } }
    switch("Use HLS for live TV", "Try this if Xtream channels stop or won't start. The playlist loads again.", app.config.hls) { on -> app.set { it.copy(hls = on) }; app.refresh() }
    switch("Use the graphics card", "Turn off if the picture is broken or green. Takes effect when the app is next opened.", app.config.hardware) { on -> app.set { it.copy(hardware = on) } }
    heading("Remote control"); RemoteSettings(app) { t, a, on, f -> switch(t, a, on, f) }
    heading("Channel names")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for ((v, n) in listOf(.85f to "Small", 1f to "Medium", 1.2f to "Large", 1.4f to "Extra large")) Chip(n, app.config.nameSize == v) { app.set { it.copy(nameSize = v) } } }
    Spacer(Modifier.height(6.dp)); switch("Two lines", "Long channel names go on to a second line on Live TV instead of being cut off", app.config.twoLineNames) { on -> app.set { it.copy(twoLineNames = on) } }
    heading("Time zone")
    var zones by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    @Composable fun zone(id: String) = Chip(if (id.isEmpty()) "This computer's" else AppZone.city(id) + " · " + clock(now, java.time.ZoneId.of(id)), app.config.timeZone == id) { app.timeZone(id) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { zone(""); if (app.config.timeZone.isNotEmpty()) zone(app.config.timeZone); Chip(if (zones) "Show fewer" else "Choose a place", false) { zones = !zones } }
    if (zones) for (r in AppZone.sorted(now, app.config.timeZone).chunked(4)) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (z in r) zone(z) }
    T("For a clock and guide times that are hours off. Pick a place that shows the right time. Only this app changes.", Modifier.padding(top = 6.dp), 12.5.sp, C.muted, lines = 2)
    heading("Sync"); SyncSettings(app)
    heading("Google Drive"); DriveSettings(app) { t, a, on, f -> switch(t, a, on, f) }
    heading("Make old recordings smaller")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for ((d, n) in listOf(0 to "Never", 7 to "After a week", 30 to "After a month", 90 to "After 3 months")) Chip(n, app.config.shrinkAfter == d) { app.shrinkOld(d) } }
    T("They take about half the room and keep their picture size and sound. Works only while the app is open and nothing plays or records, and can take as long as the recording itself. The first begins a day after you choose this; pinned ones stay as they are.", Modifier.padding(top = 6.dp), 12.5.sp, C.muted, lines = 3)
    if (app.config.shrinkAfter > 0 && !Shrink.ready) T(Shrink.coming?.let { "Getting the free FFmpeg program that does this, $it%" } ?: if (Shrink.trouble) "The FFmpeg program that does this couldn't be downloaded. It will be tried again when a recording is old enough." else "This needs the free FFmpeg program, one download of ${Shrink.MEGABYTES} MB.", Modifier.padding(top = 4.dp), 12.5.sp, if (Shrink.trouble) C.bad else C.muted, lines = 2)
    heading("Delete old recordings")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for ((d, n) in listOf(0 to "Never", 7 to "After a week", 14 to "After 2 weeks", 30 to "After a month", 90 to "After 3 months")) Chip(n, app.config.deleteOldAfter == d) { app.deleteOld(d) } }
    val old = remember(app.config.deleteOldAfter, app.config.recordings) { app.config.deleteOldAfter.takeIf { it > 0 }?.let { app.recorder.old(it).size } ?: 0 }
    T(if (app.config.deleteOldAfter == 0) "Recordings stay until you delete them." else "Pin a recording under Recordings to keep it for good. The first are deleted a day after you choose this." + if (old > 0) " $old ${if (old == 1) "is" else "are"} that old now." else "",
        Modifier.padding(top = 6.dp), 12.5.sp, C.muted, lines = 2)
    heading("Address lookup (DNS)")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (d in org.imdtv.iptvtv.data.settings.DnsChoice.entries) Chip(when (d.name) { "AUTO" -> "Automatic"; "DEVICE" -> "This computer only"; "CLOUDFLARE" -> "Cloudflare"; else -> "Google" }, app.config.dns == d.name) { app.lookup(d) } }
    T("Automatic asks Cloudflare, then Google, when your internet can't find a provider's server. A VPN on this computer covers the app too; one for a single playlist is set where you change the playlist.", Modifier.padding(top = 6.dp), 12.5.sp, C.muted, lines = 2)
    heading("Keys while watching")
    T("Space: pause · F or F11: full screen · M: mute · Up and Down: volume · Left and Right: 10 seconds back or forward · Page Up and Page Down: change channel · R: record · S or Enter: skip the intro · Esc: back", color = C.muted, lines = 4)
    heading("SportsHub")
    var key by remember { mutableStateOf(Vault.open(app.config.sportsDbKey)) }
    Row(verticalAlignment = Alignment.CenterVertically) { Field("Your own TheSportsDB key (optional)", key, Modifier.weight(1f), secret = true) { key = it }; Spacer(Modifier.width(10.dp)); Btn("Save", enabled = key.trim() != Vault.open(app.config.sportsDbKey)) { app.set { it.copy(sportsDbKey = Vault.lock(key.trim())) }; app.say("Saved") } }
    T("SportsHub works without one. With one, the smaller sports load faster and more fully.", Modifier.padding(top = 4.dp), 12.5.sp, C.muted, lines = 2)
    heading("Movies and TV shows")
    var tmdb by remember { mutableStateOf(Vault.open(app.config.tmdbKey)) }; val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically) { Field("Your own TMDB key (optional)", tmdb, Modifier.weight(1f), secret = true) { tmdb = it }; Spacer(Modifier.width(10.dp)); Btn("Save", enabled = tmdb.trim() != Vault.open(app.config.tmdbKey)) {
        val k = tmdb.trim(); app.set { it.copy(tmdbKey = Vault.lock(k)) }
        if (k.isEmpty()) app.say("Saved") else scope.launch { app.say(when (app.tmdb.client.check(k)) { org.imdtv.iptvtv.data.addons.TmdbStatus.OK -> "Saved. The key works."; org.imdtv.iptvtv.data.addons.TmdbStatus.REFUSED -> "Saved, but TMDB doesn't accept this key."; else -> "Saved. TMDB isn't answering right now." }) } } }
    T("Free from themoviedb.org. Better picks in Help Me Choose, and skip times for titles whose number the playlist doesn't give.", Modifier.padding(top = 4.dp), 12.5.sp, C.muted, lines = 2)
    heading("About")
    T("Ghost Cable TV for $SYSTEM $VERSION (test version)"); Spacer(Modifier.height(4.dp))
    T("A player only: it comes with no channels. Based on IMD TV by Jonathan Whittall (github.com/majorleeevil/imd-tv). Free software under the GNU GPL 3; its code is at github.com/Nucl3arTurtl3/Ghost-Player. Plays video with VLC's engine by VideoLAN. Parts from OpenTV and OwnTV. Scores by ESPN and TheSportsDB. Skip times by TheIntroDB, filled in by viewers. This product uses the TMDB API but is not endorsed or certified by TMDB.", color = C.muted, lines = 5)
    Spacer(Modifier.height(10.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Btn("Source code", main = false) { browse("https://github.com/Nucl3arTurtl3/Ghost-Player") }; Btn("Open the log folder", main = false) { openFolder(dataDir) } }
}
