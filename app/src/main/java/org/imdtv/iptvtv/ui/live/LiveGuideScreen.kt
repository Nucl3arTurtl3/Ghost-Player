package org.imdtv.iptvtv.ui.live

import androidx.compose.ui.res.stringResource
import org.imdtv.iptvtv.R

import org.imdtv.iptvtv.ui.theme.glass
import org.imdtv.iptvtv.ui.theme.LocalGlassBackdrop
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import org.imdtv.iptvtv.ui.theme.LocalTheme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.draw.drawWithCache
import androidx.tv.material3.Text
import org.imdtv.iptvtv.ui.Spinner
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.settings.HeaderSize
import androidx.compose.foundation.border
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

@Composable
fun LiveGuideScreen(vm: LiveViewModel, nav: @Composable () -> Unit, onFullScreen: (ChannelEntity) -> Unit, menuFocus: androidx.compose.ui.focus.FocusRequester, pingMs: Int? = null) {
    val state = rememberGuideState(vm)
    androidx.compose.runtime.LaunchedEffect(vm.openRail) { if (vm.openRail) { vm.openRail = false; state.railOpen = true } }
    val rail by vm.rail.collectAsState()
    val entry by vm.entry.collectAsState()
    val updating by vm.guideUpdating.collectAsState()
    val waiting by vm.guideWaiting.collectAsState()
    val settings = vm.settings.collectAsState().value
    // Header size: everything below the nav moves up by [shift]; the grid gains rows of about the same height.
    val shift = org.imdtv.iptvtv.data.settings.headerShiftDp(settings.headerSize).dp

    var screen by remember { mutableStateOf(Size.Zero) }
    val colors = LocalTheme.current.colors // read here so a theme change re-rasterises the cached background
    val backdrop = LocalGlassBackdrop.current // Liquid Glass: same layout, glass panels over its backdrop
    val inset = if (backdrop != null) 12.dp else 0.dp
    // Liquid's fixed hero panel ends at 312dp - shift (plus its 6dp shadow): the button line sits below that.
    val gridTop = (if (backdrop != null) 342.dp else 312.dp) - shift
    val rows = settings.guideRows // already counts the header size (AppSettings.withHeader)
    // Liquid's framed preview, also Glass's when Preview fade is off: 16:9, as tall as the hero panel.
    // Celestial Stream: the highlighted programme's picture where Celestial Glass has the faded player, which is small, bottom right.
    val stream = LocalTheme.current.id == org.imdtv.iptvtv.data.settings.ThemeId.CELESTIAL_STREAM
    val smallPlayer = stream && state.previewing && vm.player.playingUrl.collectAsState().value != null
    val boxed = backdrop != null || !settings.previewFade && !stream
    val heroH = 232.dp - shift
    // #101: the category list docked on the left of the grid, which moves right to make room. The list reaches up to the
    // menu, so the programme's details sit beside it too, and the framed preview is no bigger than leaves them room.
    val docked = settings.railDocked
    val gridStart = if (docked) 24.dp + 260.dp + 12.dp else 24.dp
    val boxH = if (docked) minOf(heroH, 176.dp) else heroH
    Box(Modifier.fillMaxSize().onSizeChanged { screen = Size(it.width.toFloat(), it.height.toFloat()) }.drawWithCache {
        // The Chromecast GPU is the bottleneck: rasterise the full-screen gradients once, then just blit them.
        val img = backdrop?.sharp ?: backgroundBitmap(colors, this, size, Offset.Zero, size)
        onDrawBehind { drawImage(img) }
    }) {
        if (stream) ProgrammePicture(vm, screen, Modifier.align(Alignment.TopEnd).size((300.dp - shift) * 53 / 30, 300.dp - shift))
        else Preview(vm, visible = state.previewing, screen = screen,
            edge = if (boxed) PreviewEdge.RIM else PreviewEdge.FADE, // rounded like the rest of the glass themes
            // Boxed: a smaller framed preview clear of the description panel; top and height match the hero panel,
            // so the nav pill never overlaps it. Fade: full corner preview, shrunk with the header.
            modifier = Modifier.align(Alignment.TopEnd).then(
                if (boxed) Modifier.padding(top = 80.dp, end = 30.dp).size(boxH * 16 / 9, boxH)
                else Modifier.size((300.dp - shift) * 53 / 30, 300.dp - shift)))
        // #160: categories docked, Down from the top menu goes into them (menu → categories → guide, as TV Friend's Left/Right).
        Box(Modifier.padding(start = 24.dp, top = 22.dp).then(if (docked) Modifier.onPreviewKeyEvent { e ->
            if (e.key != androidx.compose.ui.input.key.Key.DirectionDown) false
            else { if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) state.railOpen = true; true }
        } else Modifier)) { nav() }
        // Medium/Small: the hero runs up to the preview, so the description fits beside the title.
        val previewW = if (boxed) boxH * 16 / 9 + 30.dp else (300.dp - shift) * 53 / 30
        // Celestial Glass with the faded preview: Sky Glass style, text across ~60% of the screen over the faded video.
        val sky = backdrop == null && !boxed
        GuideHero(vm, Modifier.padding(start = gridStart, top = 80.dp)
            .then(if (sky) Modifier.width(if (docked) 430.dp else 575.dp) else if (settings.headerSize == HeaderSize.LARGE && !docked) Modifier.width(450.dp) else Modifier.padding(end = previewW + if (docked) 12.dp else 24.dp).fillMaxWidth())
            // Liquid Glass: a fixed-size panel, so moving focus doesn't re-rasterise it for each description length.
            .then(if (backdrop != null) Modifier.height(heroH) else Modifier).glass().padding(inset), settings.headerSize, sky || docked) // docked: one column of text, there is no room for two

        if (rail?.isEmpty() == true) {
            Text(stringResource(if (vm.hasChannels.collectAsState().value) R.string.live_all_hidden else R.string.live_no_channels), fontSize = 16.sp,
                color = Color.White, modifier = Modifier.padding(start = 24.dp, top = 380.dp))
        }
        // The guide's buttons, as OwnTV's control line: Up from the first channel, or Down from the menu.
        Row(Modifier.padding(start = gridStart, top = gridTop - 24.dp), verticalAlignment = Alignment.CenterVertically) {
            GuideButtons(vm, state, entry)
            val hints = org.imdtv.iptvtv.ui.LocalShowNavHints.current
            if (hints) Text("  " + stringResource(R.string.epg_hold_ok), fontSize = 11.sp, color = colors.muted, maxLines = 1)
            pingMs?.let { Text((if (hints) "  |  " else "  ") + org.imdtv.iptvtv.ui.pingLabel(it), fontSize = 11.sp, color = colors.muted) }
            waiting?.let { Text(guideWaitText(it), fontSize = 11.sp, color = colors.muted) }
            if (waiting == null && updating) {
                Spacer(Modifier.width(16.dp)); Spinner(size = 11.dp, color = colors.muted)
                Text(vm.guideProgress.collectAsState().value?.let { "  " + org.imdtv.iptvtv.ui.settings.guideProgressText(it, short = true) } ?: stringResource(R.string.live_updating_guide),
                    fontSize = 11.sp, color = colors.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }

        // Glass and Liquid: the grid runs off the right edge and stops 12dp above the bottom, so the last row's border shows; GuideGrid splits it into 5–9 whole rows.
        // #187: docked, the list takes ~290dp, so a 1½-hour window (scrolling an hour on) keeps the highlighted programme on screen.
        val grid = (if (backdrop != null) LIQUID_GRID else GLASS_GRID).copy(gap = if (rows > 5) 2.dp else 4.dp).let { if (docked) it.copy(windowMin = 90) else it }
        GuideGrid(vm, state, grid, onFullScreen, onLeftAtStart = { state.railOpen = true }, rows = rows, covered = if (smallPlayer && vm.cursor.collectAsState().value != null) SMALL_PLAYER_TOP - 12.dp else 0.dp, // only a later programme can be under it
            modifier = Modifier.backOpensRail(vm, state).padding(start = gridStart, top = gridTop, bottom = 12.dp).fillMaxSize().glass(blur = false).padding(inset)) // no backdrop patch on the grid: the performance gate (ledger)
        if (smallPlayer) SmallPlayer(vm, screen, Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 27.dp)) // TV-safe: at 16 dp a set that crops the picture cut its right side (user, 29 Dec)
        if (docked) CategoryRail(vm, state, menuFocus, Modifier.padding(start = 24.dp, top = 80.dp, bottom = 12.dp), docked = true)
        else if (state.railOpen) CategoryRail(vm, state, menuFocus)
        GuideMenus(vm, state)
    }
}

/** The hero reads focus, guide and stream format itself, so a key press recomposes only it and the rows, not the screen. */
@Composable
private fun GuideHero(vm: LiveViewModel, modifier: Modifier, size: HeaderSize, sky: Boolean) {
    val channels by vm.channels.collectAsState()
    val programmes by vm.programmes.collectAsState()
    val now by vm.now.collectAsState()
    val focused by vm.focused.collectAsState()
    val strip by vm.strip.collectAsState()
    val logoSource by vm.logoSource.collectAsState()
    val previewingId by vm.previewingId.collectAsState()
    val formats by vm.player.formats.collectAsState()
    val cursor by vm.cursor.collectAsState()
    val hero = channels.find { it.id == focused?.id } ?: focused // the list has the renamed copy
    Hero(hero, hero?.displayName(strip).orEmpty(), heroProgrammes(vm, focused, programmes, channels), now, logoSource, heroBadges(focused?.id, previewingId, formats), modifier, size,
        at = Timeline.cursorAt(cursor, now, vm.inPast.collectAsState().value), sky = sky,
        showName = vm.settings.collectAsState().value.channelWidth.scale > 1f)
}

/** Category ▾ · day ▾ · Now · Sort ▾ above the guide: what was only reachable by holding Left, Right or OK. */
@Composable
private fun GuideButtons(vm: LiveViewModel, state: GuideState, entry: org.imdtv.iptvtv.data.repo.RailEntry?) {
    val now by vm.now.collectAsState()
    val start by vm.windowStart.collectAsState()
    var days by remember { mutableStateOf<List<Long>?>(null) }
    var picking by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    val toGuide = { state.heldFocus = null; state.refocus() }
    val label = @Composable { t: Long -> dayLabel(t, now) }
    Row(Modifier.onPreviewKeyEvent { e ->
        // Down goes to the row the guide was on, not to whichever is nearest this button.
        if (e.key != androidx.compose.ui.input.key.Key.DirectionDown) return@onPreviewKeyEvent false
        if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) toGuide()
        true
    }, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        GuideButton("${entry?.titleText().orEmpty()} ▾") { state.railOpen = true }
        GuideButton("${label(start)} ▾") { picking = true }
        GuideButton(stringResource(R.string.epg_now)) { vm.leavePast(); toGuide() }
        GuideButton(stringResource(R.string.soon_title)) { vm.openSoon.tryEmit(Unit) }
        // Recently watched, Catch-up and the automatic guide have an order of their own.
        if (entry != null && railMenu(entry) != null) GuideButton(stringResource(R.string.live_menu_sort_by).trimEnd('…') + " ▾") { sorting = true }
    }
    androidx.compose.runtime.LaunchedEffect(picking) { days = if (picking) vm.guideDays() else null }
    androidx.compose.runtime.CompositionLocalProvider(org.imdtv.iptvtv.ui.LocalMenuCentred provides true) {
        days?.let { l ->
            org.imdtv.iptvtv.ui.ContextMenu(stringResource(R.string.live_tv_guide), l.map { t -> label(t) to { picking = false; vm.showDay(t); toGuide() } },
                l.indexOfLast { it <= start }.coerceAtLeast(0)) { picking = false }
        }
        if (sorting && entry != null) {
            val by by remember(entry.key) { vm.sortOf(entry) }.collectAsState(null)
            SortMenu(by, { vm.setSort(entry, it) }, { vm.sortAZ(entry) }) { sorting = false }
        }
    }
}

@Composable
private fun GuideButton(text: String, onClick: () -> Unit) = org.imdtv.iptvtv.ui.FocusBox(onClick) { f ->
    val c = LocalTheme.current.colors
    Box(Modifier.widthIn(max = 240.dp).height(20.dp).clip(RoundedCornerShape(10.dp)).background(if (f) c.focus else c.cellDim).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 12.sp, color = if (f) c.onFocus else Color.White, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** Today, Tomorrow, else the date. */
@Composable
internal fun dayLabel(t: Long, now: Long): String = org.imdtv.iptvtv.ui.dayDate(t).let { d -> when (d) {
    org.imdtv.iptvtv.ui.dayDate(now) -> stringResource(R.string.live_today)
    org.imdtv.iptvtv.ui.dayDate(Timeline.days(now, now + 2 * LiveViewModel.DAY)[1]) -> stringResource(R.string.epg_tomorrow)
    else -> d
} }

/** Celestial Stream: the highlighted programme's picture from the guide, else its channel's logo, faded into the page. */
@Composable
private fun ProgrammePicture(vm: LiveViewModel, screen: Size, modifier: Modifier) {
    val channels by vm.channels.collectAsState()
    val programmes by vm.programmes.collectAsState()
    val now by vm.now.collectAsState()
    val focused by vm.focused.collectAsState()
    val cursor by vm.cursor.collectAsState()
    val logoSource by vm.logoSource.collectAsState()
    val ch = channels.find { it.id == focused?.id } ?: focused ?: return
    val at = Timeline.cursorAt(cursor, now, vm.inPast.collectAsState().value)
    val url = heroProgrammes(vm, focused, programmes, channels).firstOrNull { it.start <= at && at < it.stop }?.icon
    // Loaded once the highlight rests, so scrolling the guide doesn't decode a picture for every row.
    val shown by androidx.compose.runtime.produceState<Pair<ChannelEntity, String?>?>(null, ch.id, url) { value = null; kotlinx.coroutines.delay(250); value = ch to url }
    var failed by remember(url) { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        shown?.let { (c, pic) ->
            if (pic != null && !failed) coil.compose.AsyncImage(coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(pic).crossfade(true).build(), null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = androidx.compose.ui.BiasAlignment(0f, -.4f), // a tall poster: nearer its top, where faces are
                onError = { failed = true }, modifier = Modifier.fillMaxSize())
            else org.imdtv.iptvtv.ui.ChannelLogo(c, logoSource, Modifier.align(Alignment.CenterEnd).padding(top = 60.dp, end = 60.dp).size(200.dp, 120.dp), fallback = {})
        }
        PictureFade(screen, origin)
    }
}

/** The small player's top edge from the bottom of the screen: 27 + the hint (20 + 3) + 127. */
private val SMALL_PLAYER_TOP = 177.dp

/** Celestial Stream: the channel playing, small over the guide's bottom right corner, and how to get back to it full screen. */
@Composable
private fun SmallPlayer(vm: LiveViewModel, screen: Size, modifier: Modifier) {
    androidx.compose.foundation.layout.Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // Black behind it: a 4:3 channel gets bars, not the guide's rows showing at its sides.
        Preview(vm, visible = true, screen = screen, edge = PreviewEdge.NONE, liveTop = 6.dp, liveEnd = 6.dp,
            modifier = Modifier.size(226.dp, 127.dp).background(Color.Black).border(1.dp, Color(0x66FFFFFF)))
        if (org.imdtv.iptvtv.ui.LocalShowNavHints.current) {
            val hint = returnHint(vm.settings.collectAsState().value)
            val text = stringResource(when (hint) { ReturnHint.BACK -> R.string.live_return_press; ReturnHint.HOLD_BACK -> R.string.live_return_hold; ReturnHint.OK -> R.string.live_return_ok }, "\u0000")
            Row(Modifier.padding(top = 3.dp).clip(RoundedCornerShape(10.dp)).background(LocalTheme.current.colors.panel).padding(horizontal = 9.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text.substringBefore('\u0000').trim(), fontSize = 10.sp, color = Color.White, maxLines = 1)
                Text(if (hint == ReturnHint.OK) "OK" else stringResource(R.string.live_return_key_back), fontSize = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Color.White, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp).border(1.dp, Color(0xB3FFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                Text(text.substringAfter('\u0000').trim(), fontSize = 10.sp, color = Color.White, maxLines = 1)
            }
        }
    }
}

/** The key that takes the guide back to the channel playing full screen, as Settings has it (MainActivity's Back handling). */
internal enum class ReturnHint { BACK, HOLD_BACK, OK }
internal fun returnHint(s: org.imdtv.iptvtv.data.settings.AppSettings) = when { s.backToFullScreen -> ReturnHint.BACK; s.holdBackOther -> ReturnHint.HOLD_BACK; else -> ReturnHint.OK }

/** The guide status line for [EpgRefreshWorker.waiting]. */
@Composable
fun guideWaitText(waiting: Long): String =
    if (waiting == org.imdtv.iptvtv.work.EpgRefreshWorker.WAITING_FOR_NETWORK) stringResource(R.string.live_guide_waiting)
    else stringResource(R.string.live_guide_retry, android.text.format.DateFormat.getTimeFormat(androidx.compose.ui.platform.LocalContext.current).format(java.util.Date(waiting)))

/** What Left and Right do in the guide, as Settings has them: Hold Left for Catch-Up swaps the tap and the hold. */
@Composable
internal fun leftHint(): String {
    val c = (androidx.compose.ui.platform.LocalContext.current.applicationContext as org.imdtv.iptvtv.IptvApp).container
    val s by c.settings.settings.collectAsState(null)
    return stringResource(if (s?.leftHoldCatchUp == true && s?.catchUpOn == true) R.string.live_press_left_catch_up else R.string.live_press_left)
}
