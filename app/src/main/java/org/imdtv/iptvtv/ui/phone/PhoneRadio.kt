package org.imdtv.iptvtv.ui.phone

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.imdtv.iptvtv.ui.radio.*
import org.imdtv.iptvtv.ui.theme.LocalTheme

private val BAR = RoundedCornerShape(26.dp)

/** Radio: the playlist's stations. A tap plays one; it goes on over the other pages and with the screen off. */
@Composable
internal fun PhoneRadio(live: LiveViewModel, onOpen: () -> Unit, onFull: (ChannelEntity) -> Unit) {
    val groups = rememberStationGroups(live)
    val open = groups.find { it.key == live.stationGroup } ?: groups.firstOrNull()
    val station by live.station.collectAsState()
    val favs by live.favouriteIds.collectAsState()
    val strip by live.strip.collectAsState()
    val now by live.now.collectAsState()
    var find by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf<ChannelEntity?>(null) }
    val all = open?.stations.orEmpty()
    val shown = remember(all, find, strip) { if (find.isBlank()) all else all.filter { it.displayName(strip).contains(find.trim(), ignoreCase = true) } }
    val air by onAir(live, all)
    val list = rememberLazyListState()
    var last by rememberSaveable { mutableStateOf(open?.key) }
    LaunchedEffect(open?.key) { if (last != open?.key) { last = open?.key; list.scrollToItem(0) } }
    Column(Modifier.fillMaxSize()) {
        PageBar(stringResource(R.string.radio_title))
        LazyRow(contentPadding = PaddingValues(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
            items(groups, key = { it.key }) { g -> Chip(g.title() + "  ·  ${g.stations.size}", selected = g.key == open?.key) { live.stationGroup = g.key } }
        }
        if (all.size > 8 || find.isNotEmpty()) SearchBox(find, stringResource(R.string.radio_find), Modifier.padding(horizontal = EDGE).padding(bottom = 8.dp)) { find = it }
        LazyColumn(state = list, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(shown, key = { it.id }) { ch ->
                ChannelLine(ch, air[ch.id], now, on = ch.id == station?.id, fav = ch.id in favs, live = live, onStar = { live.toggleFavourite(ch) }, onLong = { menu = ch }) {
                    if (ch.id == station?.id) onOpen() else live.playStation(ch, all)
                }
            }
        }
    }
    menu?.let { ChannelSheet(live, it, onFull = onFull) { menu = null } }
}

/** Over the bottom bar on every page while the radio is on. */
@Composable
internal fun RadioBar(live: LiveViewModel, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val r = onRadio(live) ?: return
    val c = LocalTheme.current.colors
    val logos by live.logoSource.collectAsState()
    Row(modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp).clip(BAR).background(Color(0xF0101A1D)).border(1.dp, c.accent.copy(alpha = .5f), BAR).clickable(onClick = onOpen).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        StationLogo(r.ch, logos, Modifier.size(46.dp, 32.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(r.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            r.line?.let { Text(it, fontSize = 12.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (r.playing) IconTap(R.drawable.ic_ph_pause, stringResource(R.string.phone_pause), onClick = live::pauseStation) else IconTap(R.drawable.ic_ph_play, stringResource(R.string.vod_btn_play), onClick = live::resumeStation)
        IconTap(R.drawable.ic_ph_close, stringResource(R.string.sound_stop), size = 20.dp, target = 44.dp, onClick = live::stopStation)
    }
}

/** The station on its own, for a thumb. */
@Composable
internal fun PhoneStation(live: LiveViewModel, onBack: () -> Unit) {
    val r = onRadio(live)
    val gone = r == null
    LaunchedEffect(gone) { if (gone) { delay(2_000); onBack() } }
    val c = LocalTheme.current.colors
    val logos by live.logoSource.collectAsState()
    val favs by live.favouriteIds.collectAsState()
    val sleepAt by live.sleepAt.collectAsState()
    var sleeping by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        PageBar(stringResource(R.string.radio_title), onBack = onBack) {
            if (r != null) (r.ch.id in favs).let { fav -> IconTap(if (fav) R.drawable.ic_ph_star else R.drawable.ic_ph_star_off, stringResource(if (fav) R.string.live_menu_fav_remove else R.string.live_menu_fav_add),
                tint = if (fav) c.accent else Color.White) { live.toggleFavourite(r.ch) } }
        }
        if (r == null) return@Column
        Box(Modifier.padding(top = 24.dp).padding(horizontal = 32.dp).widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1.25f).clip(RoundedCornerShape(32.dp)).background(VEIL).border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(32.dp)), contentAlignment = Alignment.Center) {
            StationLogo(r.ch, logos, Modifier.fillMaxWidth(.72f).fillMaxHeight(.6f))
        }
        StationText(r, live, Modifier.padding(horizontal = 24.dp, vertical = 28.dp).heightIn(min = 120.dp), 26)
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTap(R.drawable.ic_ph_prev, stringResource(R.string.radio_prev), size = 30.dp, target = 60.dp, fill = VEIL) { live.stepStation(-1) }
            IconTap(if (r.playing) R.drawable.ic_ph_pause else R.drawable.ic_ph_play, stringResource(if (r.playing) R.string.phone_pause else R.string.vod_btn_play), size = 42.dp, target = 84.dp, fill = c.accent,
                tint = if (c.accent.luminance() > .3f) Color.Black else Color.White) { if (r.playing) live.pauseStation() else live.resumeStation() }
            IconTap(R.drawable.ic_ph_next, stringResource(R.string.radio_next), size = 30.dp, target = 60.dp, fill = VEIL) { live.stepStation(1) }
        }
        Row(Modifier.padding(top = 26.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip(sleepAt?.let { stringResource(R.string.live_menu_sleep, stringResource(R.string.live_sleep_left, minutesTo(it))) } ?: stringResource(R.string.live_sleep_title), selected = sleepAt != null) { sleeping = true }
            Chip(stringResource(R.string.sound_stop)) { live.stopStation(); onBack() }
        }
    }
    if (sleeping) listOf(null, 15, 30, 45, 60, 90, 120).let { l ->
        PickSheet(stringResource(R.string.live_sleep_title), l.map { if (it == null) stringResource(R.string.live_sleep_off) else stringResource(R.string.live_sleep_minutes, it) }, if (sleepAt == null) 0 else -1, { sleeping = false }) { live.setSleep(l[it]); sleeping = false }
    }
}
