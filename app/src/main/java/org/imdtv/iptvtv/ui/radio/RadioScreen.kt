package org.imdtv.iptvtv.ui.radio

import org.imdtv.iptvtv.ui.live.railLens
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.ui.*
import org.imdtv.iptvtv.ui.home.progressOf
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.imdtv.iptvtv.ui.sports.panel
import org.imdtv.iptvtv.ui.sports.sportsBackground
import org.imdtv.iptvtv.ui.theme.LocalTheme

private val PILL = RoundedCornerShape(50)
private val SLEEP = listOf(15, 30, 45, 60, 90, 120)

/** Radio on a TV: the categories on the left, their stations beside them. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun RadioScreen(live: LiveViewModel, nav: @Composable () -> Unit, onOpen: () -> Unit) {
    val groups = rememberStationGroups(live)
    val open = groups.find { it.key == live.stationGroup } ?: groups.firstOrNull()
    val station by live.station.collectAsState()
    val favs by live.favouriteIds.collectAsState()
    val strip by live.strip.collectAsState()
    val logos by live.logoSource.collectAsState()
    val colors = LocalTheme.current.colors
    val category = remember { FocusRequester() }
    val row = remember { FocusRequester() }
    val list = open?.stations.orEmpty()
    val air by onAir(live, list)
    // Where Left and Right come back to; a list that just changed starts at its top.
    val back = list.find { it.id == live.stationFocus }?.id ?: list.firstOrNull()?.id
    val grid = rememberLazyGridState(list.indexOfFirst { it.id == back }.coerceAtLeast(0) / 2 * 2)
    var shown by remember { mutableStateOf(open?.key) }
    LaunchedEffect(open?.key) { if (shown != open?.key) { shown = open?.key; grid.scrollToItem(0) } }
    // Back from the station's own page: on the station. Opened from the menu: on the category.
    LaunchedEffect(groups.isNotEmpty()) {
        if (groups.isEmpty()) return@LaunchedEffect
        withFrameNanos { }
        runCatching { (if (live.stationFocus != null && list.any { it.id == live.stationFocus }) row else category).requestFocus() }
    }
    Box(Modifier.sportsBackground()) {
        Row(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 80.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LazyColumn(Modifier.width(org.imdtv.iptvtv.ui.live.RAIL_W).fillMaxHeight().panel().focusProperties { enter = { category } }.focusGroup(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(org.imdtv.iptvtv.ui.live.RAIL_GAP)) {
                items(groups, key = { it.key }) { g ->
                    val on = g.key == open?.key
                    FocusBox(onClick = { runCatching { row.requestFocus() } }, onFocused = { if (!on) { live.stationGroup = g.key; live.stationFocus = null } },
                        modifier = if (on) Modifier.focusRequester(category).focusProperties { right = row } else Modifier) { f ->
                        Row(Modifier.fillMaxWidth().railLens(f).clip(PILL).background(when { f -> Color.White; on -> Color(0x33FFFFFF); else -> Color.Transparent }).padding(horizontal = org.imdtv.iptvtv.ui.live.RAIL_SIDE, vertical = org.imdtv.iptvtv.ui.live.RAIL_ROW), verticalAlignment = Alignment.CenterVertically) {
                            Text(g.title(), fontSize = org.imdtv.iptvtv.ui.live.RAIL_TEXT, fontWeight = FontWeight.Medium, color = if (f) Color.Black else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${g.stations.size}", fontSize = org.imdtv.iptvtv.ui.live.RAIL_COUNT, color = if (f) Color(0xB3000000) else colors.muted)
                        }
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f).focusProperties { enter = { row } }.focusGroup(), grid, contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list, key = { it.id }) { ch ->
                        StationPill(ch, ch.displayName(strip), air[ch.id]?.title, on = ch.id == station?.id, fav = ch.id in favs, logo = { StationLogo(ch, logos, it) },
                            modifier = Modifier.then(if (ch.id == back) Modifier.focusRequester(row) else Modifier).onLongOk { live.toggleFavourite(ch) },
                            onFocused = { live.stationFocus = ch.id }) { if (ch.id == station?.id) onOpen() else live.playStation(ch, list) }
                    }
                }
                if (LocalShowNavHints.current) Text(stringResource(R.string.radio_hint), fontSize = 11.sp, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp, top = 6.dp).fillMaxWidth(if (station == null) 1f else .5f))
            }
        }
        Box(Modifier.padding(start = 24.dp, top = 22.dp)) { nav() }
    }
}

@Composable
private fun StationPill(ch: ChannelEntity, name: String, show: String?, on: Boolean, fav: Boolean, logo: @Composable (Modifier) -> Unit, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) =
    FocusBox(onClick, modifier, onFocused) { f ->
        val c = LocalTheme.current.colors
        Row(Modifier.fillMaxWidth().height(58.dp).clip(PILL).background(if (f) Color.White else if (on) c.accent.copy(alpha = .22f) else Color(0x14FFFFFF)).then(if (on) Modifier.border(2.dp, c.accent, PILL) else Modifier)
            .padding(start = 18.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            // Logos are drawn for a dark page: white ones would be gone on the white of the focus.
            Box(Modifier.clip(RoundedCornerShape(10.dp)).background(if (f) Color(0xFF1B2A2E) else Color.Transparent).padding(3.dp)) { logo(Modifier.size(52.dp, 36.dp)) }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (f) Color.Black else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (show != null) Text(show, fontSize = 12.sp, color = if (f) Color(0xB3000000) else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (fav) Text("★", fontSize = 14.sp, color = if (f) Color.Black else c.accent, modifier = Modifier.padding(start = 8.dp))
        }
    }

/** The station on its own: its logo large, the song and the show, and its buttons. */
@Composable
fun StationScreen(live: LiveViewModel, onClose: () -> Unit) {
    val r = onRadio(live)
    val gone = r == null
    // Between two stations there is none for a moment.
    LaunchedEffect(gone) { if (gone) { delay(2_000); onClose() } }
    val logos by live.logoSource.collectAsState()
    val favs by live.favouriteIds.collectAsState()
    val sleepAt by live.sleepAt.collectAsState()
    var sleeping by remember { mutableStateOf(false) }
    val play = remember { FocusRequester() }
    LaunchedEffect(gone) { if (!gone) { withFrameNanos { }; runCatching { play.requestFocus() } } }
    Box(Modifier.sportsBackground(), contentAlignment = Alignment.Center) {
        if (r != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.panel().padding(horizontal = 40.dp, vertical = 26.dp)) { StationLogo(r.ch, logos, Modifier.size(260.dp, 146.dp)) }
            StationText(r, live, Modifier.padding(top = 20.dp).width(620.dp), 28)
            Row(Modifier.padding(top = 22.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundKey(R.drawable.ic_ph_prev, stringResource(R.string.radio_prev)) { live.stepStation(-1) }
                RoundKey(if (r.playing) R.drawable.ic_ph_pause else R.drawable.ic_ph_play, stringResource(if (r.playing) R.string.phone_pause else R.string.vod_btn_play), Modifier.focusRequester(play), big = true) { if (r.playing) live.pauseStation() else live.resumeStation() }
                RoundKey(R.drawable.ic_ph_next, stringResource(R.string.radio_next)) { live.stepStation(1) }
                Spacer(Modifier.width(14.dp))
                val fav = r.ch.id in favs
                RoundKey(if (fav) R.drawable.ic_ph_star else R.drawable.ic_ph_star_off, stringResource(if (fav) R.string.live_menu_fav_remove else R.string.live_menu_fav_add)) { live.toggleFavourite(r.ch) }
                Pill(sleepAt?.let { stringResource(R.string.live_menu_sleep, stringResource(R.string.live_sleep_left, minutesTo(it))) } ?: stringResource(R.string.live_sleep_title)) { sleeping = true }
                Pill(stringResource(R.string.sound_stop)) { live.stopStation(); onClose() }
            }
        }
    }
    if (sleeping) CompositionLocalProvider(LocalMenuCentred provides true) {
        ContextMenu(stringResource(R.string.live_sleep_title), listOf(stringResource(R.string.live_sleep_off) to { live.setSleep(null); sleeping = false }) +
            SLEEP.map { n -> stringResource(R.string.live_sleep_minutes, n) to { live.setSleep(n); sleeping = false } }) { sleeping = false }
    }
}

internal fun minutesTo(t: Long) = ((t - System.currentTimeMillis() + 59_999) / 60_000).toInt().coerceAtLeast(1)

/** Name, song and show, one under the other. */
@Composable
internal fun StationText(r: OnRadio, live: LiveViewModel, modifier: Modifier, size: Int) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    val c = LocalTheme.current.colors
    val now by live.now.collectAsState()
    val buffering by live.player.buffering.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(r.name, fontSize = size.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (buffering && r.playing && r.error == null) { Spacer(Modifier.width(12.dp)); Spinner(size = 18.dp) }
    }
    (r.error ?: r.song)?.let { Text(it, fontSize = 18.sp, color = c.accent, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp)) }
    r.show?.let { p ->
        Text(p.title + "  ·  " + clockTime(p.start) + " – " + clockTime(p.stop), fontSize = 14.sp, color = c.muted, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        Box(Modifier.padding(top = 8.dp).width(220.dp).height(3.dp).clip(PILL).background(Color(0x40FFFFFF))) { Box(Modifier.fillMaxHeight().fillMaxWidth(progressOf(p, now)).background(c.accent)) }
    }
}

@Composable
private fun Pill(text: String, onClick: () -> Unit) = FocusBox(onClick) { f ->
    Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, color = if (f) Color.Black else Color.White,
        modifier = Modifier.clip(PILL).background(if (f) Color.White else Color(0x1FFFFFFF)).padding(horizontal = 18.dp, vertical = 11.dp))
}

@Composable
private fun RoundKey(icon: Int, name: String, modifier: Modifier = Modifier, big: Boolean = false, onClick: () -> Unit) = FocusBox(onClick, modifier.semantics { contentDescription = name.trimStart { !it.isLetterOrDigit() } }) { f ->
    Box(Modifier.size(if (big) 58.dp else 44.dp).clip(PILL).background(if (f) Color.White else Color(0x1FFFFFFF)), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Image(painterResource(icon), null, colorFilter = ColorFilter.tint(if (f) Color.Black else Color.White), modifier = Modifier.size(if (big) 30.dp else 22.dp))
    }
}

/** On a TV, in the corner of the other pages: what is on the radio. The remote's play and pause work it from anywhere. */
@Composable
fun RadioNote(live: LiveViewModel, modifier: Modifier = Modifier) {
    val r = onRadio(live) ?: return
    val c = LocalTheme.current.colors
    val logos by live.logoSource.collectAsState()
    Row(modifier.widthIn(max = 380.dp).clip(PILL).background(Color(0xF0101A1D)).border(1.dp, c.accent.copy(alpha = .6f), PILL).padding(start = 14.dp, end = 20.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        StationLogo(r.ch, logos, Modifier.size(38.dp, 26.dp))
        Column(Modifier.padding(start = 10.dp)) {
            Text((if (r.playing) "" else "❚❚  ") + r.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            r.line?.let { Text(it, fontSize = 11.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Nobody has touched the remote for a while: the page goes dark and only the station is left, never long in one place, so nothing burns in. */
@Composable
fun RadioRest(live: LiveViewModel) {
    val r = onRadio(live) ?: return
    val logos by live.logoSource.collectAsState()
    val time by live.now.collectAsState()
    var at by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); at++ } }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val roomX = (constraints.maxWidth * .5f).toInt(); val roomY = (constraints.maxHeight * .55f).toInt()
        // Steps that share no factor with 100 visit the whole screen before coming back to a place.
        Column(Modifier.offset { IntOffset(roomX * (at * 37 % 100) / 100, roomY * (at * 61 % 100) / 100) }.padding(24.dp).width(380.dp)) {
            StationLogo(r.ch, logos, Modifier.size(120.dp, 68.dp))
            Text(r.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB9C4C6), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
            r.line?.let { Text(it, fontSize = 15.sp, color = Color(0xFF7F8A8C), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
            Text(clockTime(time), fontSize = 15.sp, color = Color(0xFF7F8A8C), modifier = Modifier.padding(top = 8.dp))
        }
    }
}
