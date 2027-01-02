package org.imdtv.iptvtv.ui.vod

import org.imdtv.iptvtv.ui.live.railLens
import org.imdtv.iptvtv.ui.live.railPanel
import org.imdtv.iptvtv.ui.settings.vodRailFits
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import org.imdtv.iptvtv.ui.live.marquee
import org.imdtv.iptvtv.ui.live.railSide

import org.imdtv.iptvtv.ui.onTouchTap
import org.imdtv.iptvtv.ui.live.railFocusTrap
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.onFocusChanged
import org.imdtv.iptvtv.ui.theme.themeBackground

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.model.Episode
import org.imdtv.iptvtv.data.downloads.canDownload
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.widthIn
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.source.short
import org.imdtv.iptvtv.player.nextEpisode
import org.imdtv.iptvtv.player.resumeAt
import org.imdtv.iptvtv.ui.ContextMenu
import org.imdtv.iptvtv.ui.onLongOk
import org.imdtv.iptvtv.ui.FocusBox
import org.imdtv.iptvtv.ui.duration
import org.imdtv.iptvtv.ui.live.RailCategory
import org.imdtv.iptvtv.ui.live.SectionRowBox
import org.imdtv.iptvtv.ui.live.otherPlaylistItems
import org.imdtv.iptvtv.ui.live.railTitle
import org.imdtv.iptvtv.ui.live.toggled

private val leftKey: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft }

/**
 * Left on a row's first poster: opens the categories. Celestial Q: a tap goes to its menu and a hold opens the categories,
 * as in its guide (user, 15 Dec).
 */
@Composable
private fun rememberRailLeft(openRail: () -> Unit): (androidx.compose.ui.input.key.KeyEvent) -> Boolean {
    val q = org.imdtv.iptvtv.ui.theme.LocalTheme.current.id == org.imdtv.iptvtv.data.settings.ThemeId.CELESTIAL_Q
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val held = remember { booleanArrayOf(false) }
    return { e ->
        if (!q) { if (leftKey(e)) { openRail(); true } else false }
        else if (e.key != Key.DirectionLeft) false
        else {
            when {
                e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 -> held[0] = false
                e.type == KeyEventType.KeyDown -> if (!held[0]) { held[0] = true; openRail() }
                else -> if (!held[0]) focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Left)
            }
            true
        }
    }
}

/** Movies/Series home (mockup 02 screen 1): backdrop + hero for the focused item, rows per category, ← opens the rail. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
/** [twoRows]: Appearance › Movies & Series rows = 2 rows (smaller posters). [onUsePlaylist]: a category of another
 *  playlist was picked in the rail; switch to that playlist. */
fun VodHomeScreen(vm: VodViewModel, nav: @Composable () -> Unit, onOpen: (VodItem) -> Unit, onKind: (Kind) -> Unit, twoRows: Boolean = false,
                  onUsePlaylist: (CategoryEntity) -> Unit = {}, /** The Downloads page; null = its films as a grid. */ onDownloads: (() -> Unit)? = null,
                  /** The menu, for Up from the docked categories. */ menu: FocusRequester? = null) {
    val openCategory = { c: CategoryEntity? -> if (c?.id == VodViewModel.DOWNLOADS_ID && onDownloads != null) onDownloads() else vm.gridCategory.value = c }
    val kind by vm.kind.collectAsState()
    val loaded by vm.categories.collectAsState()
    // Series opened first after a start still has the films' rows for a moment: one of them took the first focus and left with it.
    val cats = loaded.takeIf { it.firstOrNull()?.category?.kind == kind }.orEmpty()
    val gridCat by vm.gridCategory.collectAsState()
    val loadedGrid by vm.gridOf.collectAsState()
    // Never the last category's titles: one of them took the focus and left with it.
    val grid = loadedGrid.second.takeIf { loadedGrid.first == gridCat?.id }.orEmpty()
    val allOneList by vm.allOneList.collectAsState()
    val focused by vm.focused.collectAsState()
    val details by vm.details.collectAsState()
    val query by vm.query.collectAsState()
    val matches by vm.matches.collectAsState()
    val others by vm.otherPlaylists.collectAsState()
    var railOpen by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val firstItem = remember { FocusRequester() }
    val railFocus = remember { FocusRequester() }
    var refocus by remember { mutableStateOf(0) }
    // The categories always beside the posters, as beside the guide: [railOpen] then says the remote is in them.
    val friend = LocalTheme.current.id == org.imdtv.iptvtv.data.settings.ThemeId.TV_FRIEND
    val docked = vm.settings.collectAsState().value.let { it.vodRailDocked && it.vodRailFits() }
    val pageStart = if (docked) 24.dp + org.imdtv.iptvtv.ui.live.RAIL_W + 16.dp else 50.dp
    val columns = if (!docked) 7 else if (friend) 4 else 5
    /** The poster Left was pressed on (its row, or its place in the grid): leaving the categories without picking goes back to it. */
    var cameFrom by remember(kind, gridCat?.id) { mutableStateOf<Any?>(null) }
    val comeBack = remember { FocusRequester() }
    val leaving = remember { arrayOf<RailExit?>(null) }
    fun leaveRail(to: RailExit) {
        // At once when the poster is there, so a quick press after it already moves among the posters.
        leaving[0] = if (docked && to == RailExit.BACK && cameFrom != null && runCatching { comeBack.requestFocus() }.isSuccess) RailExit.DONE else to
        railOpen = false
    }
    val inRail = remember { booleanArrayOf(false) }
    /** Docked, the list is entered at once: a frame later, a quick Left, Down moved among the posters instead (slow boxes). */
    fun openRail(from: Any?) { cameFrom = from; railOpen = true; if (docked) runCatching { railFocus.requestFocus() } }
    // Rows load asynchronously, so the first poster grabs focus itself once it exists (per tab / grid).
    val wantFirst = remember(kind, gridCat?.id) { mutableStateOf(true) }
    // Back from a title: its row/grid scrolled back and the title focused, not the first poster (#55).
    var back by remember(kind, gridCat?.id) { mutableStateOf(vm.reopen?.takeIf { it.kind == kind && it.gridId == gridCat?.id }) }
    // Fresh per tab / category (grid ↔ rows starts at the top, as before); only Back from a title restores a position.
    val rowsState = remember(kind, gridCat?.id) { androidx.compose.foundation.lazy.LazyListState(back?.listIndex ?: 0, back?.listOffset ?: 0) }
    val gridState = remember(kind, gridCat?.id) { androidx.compose.foundation.lazy.grid.LazyGridState(back?.listIndex ?: 0, back?.listOffset ?: 0) }
    fun opened(row: Any?, index: Int, rows: Boolean) {
        vm.reopen = if (rows) VodViewModel.Reopen(kind, null, row, index, rowsState.firstVisibleItemIndex, rowsState.firstVisibleItemScrollOffset)
            else VodViewModel.Reopen(kind, gridCat?.id, null, index, gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
    }

    LaunchedEffect(focused?.detailKey) { val f = focused ?: return@LaunchedEffect; delay(500); vm.loadDetail(f) }
    // Celestial Q: its column shows the categories; closing them with Left/Back goes to its menu.
    val qCats = org.imdtv.iptvtv.ui.celestialq.LocalQCategories.current
    var toMenu by remember { mutableStateOf(false) }
    LaunchedEffect(qCats?.openRail) { if (qCats?.openRail == true) { qCats.openRail = false; railOpen = true } }
    LaunchedEffect(refocus, railOpen, gridCat?.id, kind) {
        val exit = leaving[0].takeIf { docked && !railOpen }; leaving[0] = null
        if (exit == RailExit.DONE || docked && railOpen && inRail[0]) return@LaunchedEffect
        if (exit == RailExit.MENU) { withFrameNanos { }; runCatching { menu?.requestFocus() }; return@LaunchedEffect }
        if (exit == RailExit.BACK && cameFrom != null) { withFrameNanos { }; if (runCatching { comeBack.requestFocus() }.isSuccess) return@LaunchedEffect }
        // A few frames: in Celestial Q the list (or the menu again) is drawn by the column, a frame or two later.
        for (i in 0 until 5) {
            withFrameNanos { }
            if (runCatching { if (railOpen) railFocus.requestFocus() else if (toMenu && qCats != null) qCats.menuFocus.requestFocus() else firstItem.requestFocus() }.isSuccess) { toMenu = false; return@LaunchedEffect }
        }
        toMenu = false
        // Scrolled down, the first poster isn't there to focus.
        if (exit != null) { rowsState.scrollToItem(0); gridState.scrollToItem(0); withFrameNanos { }; runCatching { firstItem.requestFocus() } }
    }
    // Rows can move while away (Continue watching appears after playing), so the opened row is found by its key.
    LaunchedEffect(back) {
        val b = back?.takeIf { it.row != null && wantFirst.value } ?: return@LaunchedEffect
        val keys = buildList<Any> { cats.forEach { add(it.category.id) }; others.forEach { o -> o.categories.forEach { add("o${it.first.id}") } } }
        val at = keys.indexOf(b.row)
        if (at < 0) { back = null; vm.reopen = null; withFrameNanos { }; runCatching { firstItem.requestFocus() } } else rowsState.scrollToItem(at)
    }
    // Favourites and Continue watching can load after the row below them, which then kept the top of the screen and the focus;
    // taking the last title out of Continue watching took its row and the focus away.
    val topRow: Any? = cats.firstOrNull()?.category?.id ?: others.firstOrNull()?.categories?.firstOrNull()?.let { "o${it.first.id}" }
    var shownTop by remember(kind, gridCat?.id) { mutableStateOf<Any?>(null) }
    var inRows by remember { mutableStateOf(false) }
    var dropped by remember { mutableStateOf(false) }
    LaunchedEffect(topRow) {
        val old = shownTop
        shownTop = topRow
        val at = rowsState.layoutInfo.visibleItemsInfo.firstOrNull()?.key
        if (old == null || topRow == null || back != null || at != old && at != topRow || !inRows && !dropped) return@LaunchedEffect
        dropped = false
        rowsState.scrollToItem(0)
        withFrameNanos { }
        runCatching { firstItem.requestFocus() }
    }
    val claim: @Composable () -> Unit = {
        LaunchedEffect(Unit) { if (wantFirst.value) { withFrameNanos { }; runCatching { firstItem.requestFocus(); wantFirst.value = false; vm.reopen = null } } }
    }

    Box(Modifier.fillMaxSize().themeBackground(LocalTheme.current.colors.vodBg)) {
        Box(Modifier.padding(start = if (docked) 276.dp else 0.dp)) { Backdrop(focused?.let { details[it.detailKey]?.backdrop ?: it.poster }) }
        // Where Live TV's top menu starts. Docked, Down goes into the categories, as there.
        Box(Modifier.padding(start = 24.dp, top = 22.dp).then(if (docked) Modifier.onPreviewKeyEvent { e ->
            if (e.key != Key.DirectionDown) false else { if (e.type == KeyEventType.KeyDown) openRail(null); true }
        } else Modifier)) { nav() }
        // On the search bar's line: the nav's clock and ping take the top right.
        Row(Modifier.align(Alignment.TopEnd).padding(top = 66.dp, end = 50.dp), verticalAlignment = Alignment.CenterVertically) {
            if (vm.updating.collectAsState().value) {
                org.imdtv.iptvtv.ui.Spinner(size = 14.dp)
                Text(stringResource(if (kind == Kind.MOVIE) R.string.vod_updating_movies else R.string.vod_updating_series), fontSize = 11.sp, color = Color.White,
                    modifier = Modifier.padding(start = 6.dp, end = 16.dp))
            }
            if (!docked) Text(stringResource(R.string.vod_category), fontSize = 11.sp, color = LocalTheme.current.colors.muted)
            if (!docked) Text(stringResource(R.string.vod_category_pill, gridCat?.name ?: stringResource(if (kind == Kind.MOVIE) R.string.vod_all_movies else R.string.vod_all_series)), fontSize = 11.sp, color = Color.White,
                fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 4.dp).onTouchTap { railOpen = true }.clip(RoundedCornerShape(10.dp))
                    .background(Color(0x1AFFFFFF)).padding(horizontal = 8.dp, vertical = 3.dp))
        }
        // In-category search sits just above the title (search spec); it searches what the rows/grid show.
        LaunchedEffect(kind) { vm.warmSearch(); vm.refreshResume() }
        Row(Modifier.padding(start = pageStart, top = 62.dp).width(430.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        KindChips(kind, if (docked) Modifier.leftOut { openRail(null) } else Modifier, onKind = onKind)
        org.imdtv.iptvtv.ui.search.SearchBar(query, { vm.query.value = it },
            stringResource(R.string.vod_search_in, gridCat?.name ?: stringResource(if (kind == Kind.MOVIE) R.string.vod_all_movies else R.string.vod_all_series)),
            Modifier.weight(1f),
            // Right opens the category rail (#44): nothing to the bar's right takes focus, so Right went nowhere.
            onSide = { if (it > 0) { if (!docked) railOpen = true } else focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Left) })
        }
        focused?.let { Hero(it, details[it.detailKey], Modifier.padding(start = pageStart, top = 100.dp).width(410.dp)) }

        val railLeft = rememberRailLeft { if (!docked) railOpen = true }
        val rowToTop = with(androidx.compose.ui.platform.LocalDensity.current) { remember { rowToTop(6.dp.toPx()) } }
        Box(Modifier.padding(start = pageStart, top = 260.dp).fillMaxSize()) {
            val found = matches
            if (found != null) {
                if (found.isEmpty()) Text(stringResource(R.string.vod_no_matches), fontSize = 15.sp, color = LocalTheme.current.colors.muted)
                else androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides rowToTop) { LazyVerticalGrid(GridCells.Fixed(columns), verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, top = 6.dp, end = 42.dp, bottom = 20.dp),
                    modifier = Modifier.fillMaxSize().offset(x = (-8).dp)) {
                    // Back from detail refocuses the opened match (the screen's first-item focus lands here).
                    val home = found.indexOfFirst { it.id == focused?.id }.coerceAtLeast(0)
                    itemsIndexed(found, key = { _, it -> it.id }) { i, item ->
                        Poster(item, Modifier.then(if (i == home) Modifier.focusRequester(firstItem) else Modifier).then(if (cameFrom == i) Modifier.focusRequester(comeBack) else Modifier)
                            .onPreviewKeyEvent { e -> i % columns == 0 && railLeft(e).also { if (it && docked) openRail(i) } }, onFocused = { vm.focused.value = item }, onClick = { onOpen(item) })
                    }
                } }
            } else if (gridCat != null || allOneList) Column {
                // The category's name, styled like a row title, stays above the grid while it scrolls.
                Text(gridCat?.name ?: stringResource(if (kind == Kind.MOVIE) R.string.vod_all_movies else R.string.vod_all_series), fontSize = 14.sp, lineHeight = 18.sp,
                    maxLines = 1, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.height(ROW_TITLE))
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides rowToTop) { LazyVerticalGrid(GridCells.Fixed(columns), verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, top = 6.dp, end = 42.dp, bottom = 20.dp),
                    state = gridState, modifier = Modifier.fillMaxSize().offset(x = (-8).dp)) {
                    val home = back?.index?.takeIf { it < grid.size } ?: 0
                    itemsIndexed(grid, key = { _, it -> it.id }) { i, item ->
                        if (i == home && item.kind == kind) claim()
                        Poster(item, Modifier.then(if (i == home) Modifier.focusRequester(firstItem) else Modifier)
                            .then(if (cameFrom == i) Modifier.focusRequester(comeBack) else Modifier).onPreviewKeyEvent { e -> i % columns == 0 && railLeft(e).also { if (it && docked) openRail(i) } },
                            onFocused = { vm.focused.value = item }, onClick = { opened(null, i, rows = false); onOpen(item) })
                    }
                } }
            } else {
                // The focused row scrolls to the top, whole: the TV pivot left the row above half showing under the hero.
                // Bottom padding lets the last row reach the top too. Rows keep the TV scroll sideways ([sideways]).
                val sideways = androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current
                val poster = if (twoRows) 90.dp else 165.dp
                val gap = if (twoRows) 8.dp else 18.dp
                val density = androidx.compose.ui.platform.LocalDensity.current
                val rowSpec = remember(density) { with(density) { rowToTop((ROW_TITLE + 12.dp).toPx()) } }
                val settings by vm.settings.collectAsState()
                var drop by remember { mutableStateOf<VodItem?>(null) }
                drop?.let { ContinueMenu(vm, it) { drop = null; dropped = true } }
                val catRow: @Composable (RailCategory, Boolean) -> Unit = { rc, leads ->
                    val cont = rc.category.id == VodViewModel.CONTINUE_ID
                    val own = vm.ownList(rc.category.id)
                    val items by if (own != null) own.collectAsState()
                        else produceState<List<VodItem>?>(null, rc) { value = vm.inCategory(rc.category.id, ROW_SHOWN + 1) }
                    val rows by vm.progress.collectAsState()
                    PosterRow(rc.category.name.ifEmpty { stringResource(R.string.vod_uncategorised) }, items, firstItem.takeIf { back == null && leads }, vm, onOpen, { openRail(rc.category.id) }, claim, comeBack = comeBack.takeIf { cameFrom == rc.category.id },
                        progress = { if (cont) progressFraction(it, rows) else null }, poster = poster, gap = gap, sideways = sideways,
                        back = back?.takeIf { it.row == rc.category.id }?.index?.let { it to firstItem }, onOpened = { opened(rc.category.id, it, rows = true) },
                        onMore = { openCategory(rc.category) }, wide = cont && settings.continueWide, onLong = if (cont) ({ drop = it }) else null)
                }
                BoxWithConstraints(Modifier.fillMaxSize()) { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides rowSpec) {
                LazyColumn(Modifier.fillMaxSize().onFocusChanged { inRows = it.hasFocus }, state = rowsState, contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    bottom = (maxHeight - rowHeight(poster, gap)).coerceAtLeast(0.dp))) {
                    itemsIndexed(cats, key = { _, c -> c.category.id }) { i, rc -> catRow(rc, i == 0) }
                    // All covers every playlist in use: the other playlists' categories follow, "Plex (Home) › Films".
                    others.forEach { o ->
                        items(o.categories, key = { "o${it.first.id}" }) { (cat, _) ->
                            val items by produceState<List<VodItem>?>(null, cat.id) { value = vm.inCategory(cat.id, ROW_SHOWN + 1) }
                            PosterRow("${o.provider.railTitle()} › ${cat.name.ifEmpty { stringResource(R.string.vod_uncategorised) }}", items, firstItem.takeIf { back == null && cats.isEmpty() && o === others.first() && cat == o.categories.first().first },
                                vm, onOpen, { openRail("o${cat.id}") }, claim, comeBack = comeBack.takeIf { cameFrom == "o${cat.id}" }, poster = poster, gap = gap, sideways = sideways,
                                back = back?.takeIf { it.row == "o${cat.id}" }?.index?.let { it to firstItem }, onOpened = { opened("o${cat.id}", it, rows = true) },
                                onMore = { if (vm.openOther(cat)) onUsePlaylist(cat) })
                        }
                    }
                } } }
            }
        }
        var catMenu by remember { mutableStateOf<CategoryEntity?>(null) }
        var renaming by remember { mutableStateOf<CategoryEntity?>(null) }
        val parentalOn by vm.parentalOn.collectAsState()
        catMenu?.takeIf { it.ownListId() != null }?.let { l -> ListManager(vm, false, l.ownListId()!!, l.name) { catMenu = null } }
        catMenu?.takeIf { it.ownListId() == null }?.let { cat -> org.imdtv.iptvtv.ui.ContextMenu(cat.name, listOfNotNull(
            stringResource(R.string.live_menu_rename) to { renaming = cat; catMenu = null },
            if (kind != Kind.MOVIE || org.imdtv.iptvtv.ui.simpleMode) null else stringResource(R.string.check_films_title) to { vm.checkFilms(cat); catMenu = null },
            if (!parentalOn) null else
                stringResource(if (cat.parentalLock) R.string.live_menu_parental_off else R.string.live_menu_parental_on) to { vm.setParentalLock(cat, !cat.parentalLock); catMenu = null })) { catMenu = null } }
        renaming?.let { cat -> org.imdtv.iptvtv.ui.TextPrompt(stringResource(R.string.set_a_rename_title, cat.name), cat.name, stringResource(R.string.live_menu_rename_hint),
            onSave = { vm.renameCategory(cat, it); renaming = null }) { renaming = null } }
        val expanded by vm.expandedPlaylists.collectAsState()
        val activeTitle = vm.activeProvider.collectAsState().value?.railTitle()
        val activeId = vm.activeProvider.collectAsState().value?.id
        val rail = @Composable { inColumn: Boolean ->
            androidx.compose.runtime.CompositionLocalProvider(org.imdtv.iptvtv.ui.live.LocalHeaderPlaylist provides activeId) { VodRail(cats, gridCat?.id, railFocus, onLongPress = { c -> catMenu = c },
                onPick = { val same = it?.id == gridCat?.id; openCategory(it); leaveRail(if (same) RailExit.BACK else RailExit.PICKED) },
                // Celestial Q: Left/Back fold the list back into the menu, as in its guide.
                onClose = { if (inColumn) toMenu = true; leaveRail(RailExit.BACK); refocus++ },
                others = others, expanded = expanded,
                onToggle = { id -> vm.expandedPlaylists.value = vm.expandedPlaylists.value.toggled(id) },
                onPickOther = { cat -> if (vm.openOther(cat)) onUsePlaylist(cat); leaveRail(RailExit.PICKED) },
                activeTitle = activeTitle.takeIf { !docked || others.isNotEmpty() }, inColumn = inColumn, docked = docked, enterable = !docked || railOpen,
                onLeft = if (!docked) null else if (friend) { { leaveRail(RailExit.MENU) } } else { { } }, // docked under the top menu, Left has nowhere to go
                mayEnter = { !docked || railOpen },
                onUpOut = if (docked && !friend && menu != null) { { leaveRail(RailExit.MENU) } } else null,
                onRightIn = if (docked && friend) { { cameFrom = null; railOpen = true; railFocus } } else null) }
        }
        if (qCats != null) {
            val heading = stringResource(if (kind == org.imdtv.iptvtv.data.model.Kind.SERIES) R.string.live_tab_series else R.string.live_tab_movies)
            androidx.compose.runtime.SideEffect {
                qCats.content = if (railOpen) { _ -> rail(true) } else null
                qCats.heading = heading
                qCats.onClose = { toMenu = true; railOpen = false; refocus++ }
            }
            androidx.compose.runtime.DisposableEffect(qCats) { onDispose { qCats.content = null } }
        } else if (docked) Box(Modifier.padding(start = 24.dp, top = 66.dp, bottom = 12.dp).onFocusChanged { inRail[0] = it.hasFocus }) { rail(false) }
        else if (railOpen) rail(false)
    }
}

private const val PLACEHOLDERS = 6

/** Out of the docked categories: into the menu, back to the poster, or to the category just picked. */
private enum class RailExit { MENU, BACK, PICKED, /** Focused already. */ DONE }

/** Left with nothing further left calls [go]. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.leftOut(go: () -> Unit): Modifier {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    return onKeyEvent { e ->
        if (e.key != Key.DirectionLeft || e.type != KeyEventType.KeyDown) false else { if (!focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Left)) go(); true }
    }.focusProperties { exit = { if (it == androidx.compose.ui.focus.FocusDirection.Left) FocusRequester.Cancel else FocusRequester.Default } }.focusGroup()
}

/** Poster grids put the focused row at the top, whole; Android TV's default pivot left half a row above it. [padPx]: room for the focus scale. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun rowToTop(padPx: Float) = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - padPx
}

private val ROW_TITLE = 18.dp
/** Title + gap + the LazyRow's 6dp focus padding top and bottom + poster with its 3dp frame + [gap] below. */
private fun rowHeight(poster: androidx.compose.ui.unit.Dp, gap: androidx.compose.ui.unit.Dp) = ROW_TITLE + 6.dp + 12.dp + poster + 6.dp + gap

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PosterRow(title: String, items: List<VodItem>?, focus: FocusRequester?, vm: VodViewModel, onOpen: (VodItem) -> Unit, openRail: () -> Unit, claim: @Composable () -> Unit,
                      progress: (VodItem) -> Float? = { null }, poster: androidx.compose.ui.unit.Dp = 165.dp, gap: androidx.compose.ui.unit.Dp = 18.dp,
                      sideways: androidx.compose.foundation.gestures.BringIntoViewSpec,
                      back: Pair<Int, FocusRequester>? = null, onOpened: (Int) -> Unit = {}, onMore: (() -> Unit)? = null, wide: Boolean = false, onLong: ((VodItem) -> Unit)? = null, /** Goes on the first poster. */ comeBack: FocusRequester? = null) {
    val railLeft = rememberRailLeft(openRail)
    // [back]: the poster opened before (#55) takes the screen's first focus, with the row scrolled to it.
    val target = (back?.first ?: 0).let { if (items != null) it.coerceAtMost(items.lastIndex.coerceAtLeast(0)) else it }
    val req = back?.second ?: focus
    val rowState = androidx.compose.foundation.lazy.rememberLazyListState(target)
    // A row still loading has only placeholders: scroll to the opened poster once its titles are in.
    if (back != null) LaunchedEffect(items != null) { if (items != null) rowState.scrollToItem(target) }
    Column(Modifier.padding(bottom = gap)) {
        // Fixed line height: the column's scroll-to-top offset counts on it ([ROW_TITLE]).
        Text(title, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.height(ROW_TITLE))
        Spacer(Modifier.height(6.dp))
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides sideways) {
        // Padding leaves room for the focused poster's 1.06× scale and outline, which a LazyRow would clip.
        LazyRow(horizontalArrangement = Arrangement.spacedBy(11.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, end = 50.dp, top = 6.dp, bottom = 6.dp),
            state = rowState, modifier = Modifier.padding(start = 0.dp).offset(x = (-8).dp)) {
            // While loading (null) the row shows focusable placeholders: an empty row has nothing to focus, so a fast
            // Down made the focus search lay out every remaining row in one key event (ANR). Keyed by position so the
            // placeholder that has focus becomes the real poster in the same slot and keeps it.
            itemsIndexed((if (onMore != null) items?.take(ROW_SHOWN) else items) ?: List(PLACEHOLDERS) { null }, key = { i, _ -> i }) { i, item ->
                if (i == target && req != null) claim()
                Poster(item, Modifier.then(if (i == target && req != null) Modifier.focusRequester(req) else Modifier)
                    .then(if (i == 0 && comeBack != null) Modifier.focusRequester(comeBack) else Modifier)
                    .onPreviewKeyEvent { i == 0 && railLeft(it) }.then(if (onLong != null && item != null) Modifier.onLongOk { onLong(item) } else Modifier),
                    progress = item?.let(progress), height = poster, wide = if (wide && item != null) vm else null, onFocused = { item?.let { vm.focused.value = it } }, onClick = { item?.let { onOpened(i); onOpen(it) } })
            }
            // User, 21 Dec: a row stops at six posters and a See More card opens the whole category (less to lay out per row).
            if (onMore != null && items != null && items.size > ROW_SHOWN) item(key = "more") { SeeMore(poster, onMore) }
        }
        }
    }
}

/** Posters a row shows before its See More card. */
private const val ROW_SHOWN = 6

/** The see-through card after a row's sixth poster: an arrow and See More, the size of a poster. */
@Composable
private fun SeeMore(height: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val width = height * 2 / 3
    FocusBox(onClick = onClick) { f -> Column(Modifier.width(width + 6.dp)) {
        Box(Modifier.graphicsLayer { val s = if (f) 1.06f else 1f; scaleX = s; scaleY = s }
            .border(2.dp, if (f) Color.White else Color.White.copy(alpha = .3f), RoundedCornerShape(8.dp)).padding(3.dp)
            .size(width, height).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = if (f) .16f else .06f)),
            contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("→", fontSize = 30.sp, color = Color.White)
                Text(stringResource(R.string.vod_see_more), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }
    } }
}

/** #292: hold OK on a film's poster; null = External Player is off. */
val LocalFilmHold = androidx.compose.runtime.compositionLocalOf<((VodItem) -> Unit)?> { null }

/** [item] null = a placeholder card while its row loads. */
@Composable
/** [progress] 0–1 draws a watched-so-far bar along the bottom. */
fun Poster(item: VodItem?, modifier: Modifier = Modifier, caption: Boolean = false, progress: Float? = null, source: String? = null,
           height: androidx.compose.ui.unit.Dp = 165.dp, /** #247: a landscape card with the title's backdrop (its poster until that is known), from this view model. */ wide: VodViewModel? = null,
           onFocused: () -> Unit, onClick: () -> Unit) {
    val width = if (wide != null) height * 16 / 9 else height * 2 / 3
    if (wide != null && item != null) LaunchedEffect(item.detailKey) { wide.loadDetail(item) }
    val picture = item?.let { wide?.details?.collectAsState()?.value?.get(it.detailKey)?.backdrop ?: it.poster }
    val hold = LocalFilmHold.current?.takeIf { item?.kind == Kind.MOVIE && item.streamUrl != null }
    // After [modifier]: a row's own hold OK (Continue watching) comes first.
    FocusBox(onClick = onClick, onFocused = onFocused, modifier = if (hold != null) modifier.onLongOk { hold(item!!) } else modifier) { f -> Column(Modifier.width(width + 6.dp)) {
        // A placeholder that already has focus becomes this item without a focus change: report it now.
        if (f && item != null) LaunchedEffect(item.detailKey) { onFocused() }
        Box(
            Modifier.graphicsLayer { val s = if (f) 1.06f else 1f; scaleX = s; scaleY = s }
                .border(2.dp, if (f) Color.White else Color.Transparent, RoundedCornerShape(8.dp)).padding(3.dp)
                .size(width, height).clip(RoundedCornerShape(6.dp)).background(LocalTheme.current.colors.vodCard),
            contentAlignment = Alignment.BottomStart,
        ) {
            if (item != null) {
                Text(item.name, fontSize = 11.sp * org.imdtv.iptvtv.ui.LocalVodTitleScale.current, lineHeight = 14.sp * org.imdtv.iptvtv.ui.LocalVodTitleScale.current, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(7.dp))
                if (picture != null) AsyncImage(picture, item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                // User, 21 Dec: the TMDB score as a small tag in the top-right corner (Plex posters can carry a 4K badge top left).
                org.imdtv.iptvtv.ui.LocalTmdbKey.current?.let { key ->
                    val ratings = (androidx.compose.ui.platform.LocalContext.current.applicationContext as org.imdtv.iptvtv.IptvApp).container.tmdb
                    val score by produceState<Double?>(null, item.detailKey, key) { value = ratings.score(key, item.kind == Kind.SERIES, item.name, item.year) }
                    score?.let { Text(androidx.compose.ui.text.buildAnnotatedString {
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = Color(0xFFFFC107))); append("★ "); pop(); append("TMDB ${"%.1f".format(it)}")
                        }, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1,
                        modifier = Modifier.align(Alignment.TopEnd).background(Color(0xCC000000), RoundedCornerShape(bottomStart = 6.dp)).padding(horizontal = 5.dp, vertical = 1.dp)) }
                }
                org.imdtv.iptvtv.ui.posterMark(item)?.let { org.imdtv.iptvtv.ui.MarkTag(it, Modifier.align(Alignment.BottomStart).padding(start = 5.dp, bottom = 7.dp), 9.sp) }
                if (progress != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(Color(0x66FFFFFF))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(LocalTheme.current.colors.accent))
                }
            }
        }
        if (caption && item != null) Text(item.name, fontSize = 12.sp * org.imdtv.iptvtv.ui.LocalVodTitleScale.current, lineHeight = 15.sp * org.imdtv.iptvtv.ui.LocalVodTitleScale.current, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 3.dp, top = 6.dp))
        if (caption && source != null) Text(source, fontSize = 11.sp * org.imdtv.iptvtv.ui.LocalVodTitleScale.current, color = LocalTheme.current.colors.muted, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(start = 3.dp, top = 2.dp)) // #222: its playlist
    } }
}

@Composable
fun Backdrop(url: String?) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
        // Beside a menu column (Celestial Q) the page is narrower and the words reach further into the picture: the fade moves with them.
        val on = ((960.dp - maxWidth) / 700.dp).coerceIn(0f, .3f)
        // Liquid Glass's page isn't one colour to fade into (the picture had a hard left edge): there the picture itself turns clear.
        val clear = org.imdtv.iptvtv.ui.theme.LocalGlassBackdrop.current != null
        Box(Modifier.size(700.dp, 410.dp).then(if (!clear) Modifier else Modifier.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            drawRect(Brush.horizontalGradient(0f to Color.Transparent, .22f to Color.Black.copy(alpha = .15f), .6f to Color.Black.copy(alpha = .8f), 1f to Color.Black), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
            drawRect(Brush.verticalGradient(.45f to Color.Black, .75f to Color.Black.copy(alpha = .4f), 1f to Color.Transparent), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
        })) {
            if (url != null) AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (!clear) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to LocalTheme.current.colors.vodBg, .22f + on to LocalTheme.current.colors.vodBg.copy(alpha = .85f), .6f + on to LocalTheme.current.colors.vodBg.copy(alpha = .2f), 1f to Color.Transparent)))
            if (!clear) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, .75f to LocalTheme.current.colors.vodBg.copy(alpha = .6f), 1f to LocalTheme.current.colors.vodBg)))
        }
    }
}

@Composable
private fun Meta(item: VodItem, d: VodDetail?, extra: String? = null, resolution: String? = null, tmdb: Double? = null, modifier: Modifier = Modifier) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = modifier.padding(top = 11.dp)) {
        item.year?.let { Text(it.toString(), fontSize = 12.sp, color = Color(0xFFDDDDDD)) }
        extra?.let { Text(it, fontSize = 12.sp, color = Color(0xFFDDDDDD)) }
        resolution?.let { Text(it, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
            modifier = Modifier.border(1.dp, Color(0xB3FFFFFF), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp)) }
        d?.durationSecs?.takeIf { it > 0 }?.let { Text(duration(it * 1000L), fontSize = 12.sp, color = Color(0xFFDDDDDD)) }
        item.rating?.takeIf { it > 0 }?.let { Text("★ ${"%.1f".format(it)}", fontSize = 12.sp, color = LocalTheme.current.colors.accent) }
        tmdb?.let { Text("TMDB ${"%.1f".format(it)}", fontSize = 12.sp, color = LocalTheme.current.colors.accent) }
        d?.genre?.let { org.imdtv.iptvtv.ui.ScrollingLine(it.replace(", ", " · "), fontSize = 12.sp, color = Color(0xFFDDDDDD), modifier = Modifier.weight(1f, fill = false)) }
    }
}

private val HERO_WIDE = 560.dp

@Composable
private fun Hero(item: VodItem, d: VodDetail?, modifier: Modifier, extra: String? = null, resolution: String? = null, tmdb: Double? = null, /** #280: a picture of its name. */ logo: String? = null) {
    // User, 21 Dec: the title and the genres run wider than the plot, on one line, and scroll when longer still.
    val wide = Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(HERO_WIDE)
    var noLogo by remember(logo) { mutableStateOf(logo == null) }
    Column(modifier) {
        if (!noLogo) AsyncImage(logo, item.name, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart, onError = { noLogo = true }, modifier = Modifier.height(64.dp).widthIn(max = 400.dp))
        else org.imdtv.iptvtv.ui.ScrollingLine(item.name, fontSize = 40.sp * org.imdtv.iptvtv.ui.LocalVodTitleScale.current, lineHeight = 42.sp * org.imdtv.iptvtv.ui.LocalVodTitleScale.current,
            fontWeight = FontWeight.ExtraBold, color = Color.White, modifier = wide)
        Meta(item, d, extra, resolution, tmdb, wide)
        d?.plot?.let {
            // User, 21 Dec: a long plot scrolls, as Live TV's description does.
            org.imdtv.iptvtv.ui.ScrollingText(it, maxLines = 3, fontSize = 12.5.sp, lineHeight = 18.sp, color = Color(0xFFD6D6D6), modifier = Modifier.padding(top = 10.dp))
        }
    }
}

/**
 * All and Continue watching (every playlist's) on top; then this playlist as a section header ([activeTitle], OK opens
 * or closes it) with its categories under it, then the other playlists' sections.
 */
@Composable
private fun VodRail(cats: List<RailCategory>, selectedId: Long?, focus: FocusRequester, onLongPress: (CategoryEntity) -> Unit, onPick: (CategoryEntity?) -> Unit, onClose: () -> Unit,
                    others: List<org.imdtv.iptvtv.data.repo.OtherPlaylist>, expanded: Set<Long>, onToggle: (Long) -> Unit, onPickOther: (CategoryEntity) -> Unit,
                    activeTitle: String?, /** Celestial Q: in its left column, under the column's own heading. */ inColumn: Boolean = false,
                    /** Always there beside the posters; [enterable] false while the remote is elsewhere. */ docked: Boolean = false, enterable: Boolean = true,
                    /** Null = as [onClose]. */ onLeft: (() -> Unit)? = null, onUpOut: (() -> Unit)? = null, onRightIn: (() -> FocusRequester)? = null, mayEnter: () -> Boolean = { enterable }) {
    var open by remember { mutableStateOf(true) }
    val (lead, own) = (listOf<RailCategory?>(null) + cats).partition { it == null || it.category.id < 0 } // Continue watching, Recently added, Trending, genres
    fun key(rc: RailCategory?) = "v${rc?.category?.id ?: -1L}"
    val shownOwn = if (open || activeTitle == null) own else emptyList()
    // Hold Up/Down jumps by section: the top rows, this playlist, then each other playlist, as on the Live rail.
    val keys = remember(cats, others, expanded, open, activeTitle) {
        lead.map(::key) + listOfNotNull(activeTitle?.let { "pa" }) + shownOwn.map(::key) + org.imdtv.iptvtv.ui.live.otherPlaylistKeys(others, expanded)
    }
    val starts = remember(keys) { keys.indices.filter { it == 0 || keys[it].startsWith("p") } }
    val selectedKey = "v${selectedId ?: -1L}".takeIf { it in keys } ?: "v-1"
    val state = rememberLazyListState(keys.indexOf(selectedKey).coerceAtLeast(0))
    // Celestial Q's column: hold Right jumps down as well (as the guide's list there).
    val both = inColumn && org.imdtv.iptvtv.ui.LocalRailHoldJump.current
    val railKeys = org.imdtv.iptvtv.ui.live.rememberRailKeys(state, keys, starts, both)
    val sides = org.imdtv.iptvtv.ui.LocalRailHoldSides.current || both
    val pressed = remember { arrayOfNulls<Key>(1) }
    if (docked) LaunchedEffect(enterable) { if (!enterable) pressed[0] = null }
    val focusBg = if (docked) LocalTheme.current.colors.focus else Color.White
    val focusFg = if (docked) LocalTheme.current.colors.onFocus else Color.Black
    // While the remote is in the posters, the open category stays in view, so Left can focus it.
    if (docked) LaunchedEffect(selectedKey, enterable) {
        val at = keys.indexOf(selectedKey)
        if (!enterable && at >= 0 && at !in state.layoutInfo.visibleItemsInfo.map { it.index }.drop(1).dropLast(1)) state.scrollToItem((at - 3).coerceAtLeast(0))
    }
    Column(
        Modifier.fillMaxHeight().width(if (inColumn) org.imdtv.iptvtv.ui.celestialq.QCOL - 22.dp else org.imdtv.iptvtv.ui.live.RAIL_W).railFocusTrap(enterable, trapUp = !inColumn, onUpOut = onUpOut, mayEnter = mayEnter,
            // Scrolled away for a moment it can't be focused: opening the list then does it.
            onRightIn = onRightIn?.let { go -> { go().takeIf { state.layoutInfo.visibleItemsInfo.any { it.key == selectedKey } } ?: FocusRequester.Cancel } })
            .then(if (inColumn) Modifier else if (docked) Modifier.railPanel().padding(12.dp) else Modifier.shadow(30.dp).background(Color(0xF515171D)).padding(horizontal = 20.dp, vertical = 35.dp))
            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown) pressed[0] = e.key
                // The release of the press that came in here isn't one for the list.
                if (docked && e.type == KeyEventType.KeyUp && pressed[0] != e.key) true else if (railKeys.onKey(e)) true else if (e.type == KeyEventType.KeyDown && e.key == Key.Back || onLeft == null && e.railSide(Key.DirectionLeft, sides)) { onClose(); true } else if (e.railSide(Key.DirectionLeft, sides)) { onLeft?.invoke(); true } else false },
    ) {
        if (!inColumn && !docked) Text(stringResource(R.string.vod_categories_header), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = LocalTheme.current.colors.muted, letterSpacing = 2.sp, modifier = Modifier.padding(bottom = 12.dp))
        if (others.isNotEmpty() && !docked && org.imdtv.iptvtv.ui.LocalRailHoldJump.current && org.imdtv.iptvtv.ui.LocalShowNavHints.current) Text(stringResource(if (org.imdtv.iptvtv.ui.LocalRailHoldSides.current) R.string.live_rail_jump_hint_sides else R.string.live_rail_jump_hint), fontSize = 11.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(bottom = 8.dp))
        @Composable
        fun CatRow(rc: RailCategory?, nested: Boolean) {
            // Right picks, as on the Live rail; unhandled it moved focus behind the rail and left the rail open.
            FocusBox(onClick = { onPick(rc?.category) }, modifier = (if (key(rc) == selectedKey) Modifier.focusRequester(focus) else Modifier).then(railKeys.track(key(rc)))
                .then(rc?.category?.takeIf { it.id >= 0 || it.ownListId() != null }?.let { c -> Modifier.onLongOk { onLongPress(c) } } ?: Modifier)
                .onPreviewKeyEvent { e -> if (e.railSide(Key.DirectionRight, sides)) { onPick(rc?.category); true } else false }) { f ->
                Row(Modifier.fillMaxWidth().railLens(f).clip(org.imdtv.iptvtv.ui.live.railRowShape()).background(if (f) focusBg else if (docked && key(rc) == selectedKey) Color(0x1FFFFFFF) else Color.Transparent)
                    .padding(start = if (nested) 20.dp else org.imdtv.iptvtv.ui.live.RAIL_SIDE, end = org.imdtv.iptvtv.ui.live.RAIL_SIDE, top = org.imdtv.iptvtv.ui.live.RAIL_ROW, bottom = org.imdtv.iptvtv.ui.live.RAIL_ROW), verticalAlignment = Alignment.CenterVertically) {
                    val fg = if (f) focusFg else Color.White
                    Text(rc?.category?.name?.ifEmpty { stringResource(R.string.vod_uncategorised) } ?: stringResource(R.string.vod_all), fontSize = org.imdtv.iptvtv.ui.live.RAIL_TEXT, color = fg, maxLines = 1,
                        fontWeight = if (docked && key(rc) == selectedKey) FontWeight.SemiBold else null,
                        overflow = if (f) TextOverflow.Clip else TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).then(if (f) Modifier.marquee(3) else Modifier)) // bounded, as the Live rail (#36)
                    rc?.takeIf { org.imdtv.iptvtv.ui.LocalShowCategoryCounts.current }?.let { Text(it.count.toString(), fontSize = org.imdtv.iptvtv.ui.live.RAIL_COUNT, color = if (f) fg else LocalTheme.current.colors.muted) }
                }
            }
        }
        LazyColumn(state = state, contentPadding = org.imdtv.iptvtv.ui.live.RAIL_ENDS, verticalArrangement = Arrangement.spacedBy(org.imdtv.iptvtv.ui.live.RAIL_GAP)) {
            items(lead, key = ::key) { CatRow(it, nested = false) }
            if (activeTitle != null) item(key = "pa") {
                Box(railKeys.track("pa")) { SectionRowBox(activeTitle, if (open) "⌃" else "⌄", true, false, { open = !open }, focusBg, focusFg) }
            }
            items(shownOwn, key = ::key) { CatRow(it, nested = activeTitle != null) }
            otherPlaylistItems(others, expanded, onToggle, onPickOther, railKeys::track) { title, trailing, header, nested, onClick ->
                SectionRowBox(title, trailing, header, nested, onClick, focusBg, focusFg)
            }
        }
    }
}

/** Play / Resume is one button whose label changes: swapping it for another once the details load drops its focus onto Favourite. */
@Composable
internal fun PlayButtons(label: String, focus: FocusRequester, onFromStart: (() -> Unit)?, /** #292: null = External Player is off. */ onExternal: (() -> Unit)?, onPlay: () -> Unit) {
    Btn(label, Modifier.focusRequester(focus), onClick = onPlay)
    // Just an arrow until it's focused, so the row stays tidy.
    if (onExternal != null) stringResource(R.string.set_b_external_player).let { name ->
        Btn("↗", Modifier.semantics { contentDescription = name }, focusedText = "↗  $name", onClick = onExternal) }
    if (onFromStart != null) Btn(stringResource(R.string.vod_btn_from_start), onClick = onFromStart)
}

@Composable
internal fun Btn(text: String, modifier: Modifier = Modifier, focusedText: String = text, onClick: () -> Unit) {
    FocusBox(onClick = onClick, modifier = modifier) { f ->
        Text(
            if (f) focusedText else text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (f) Color.Black else Color.White,
            modifier = Modifier.graphicsLayer { val s = if (f) 1.05f else 1f; scaleX = s; scaleY = s }
                .clip(RoundedCornerShape(6.dp)).background(if (f) Color.White else Color(0x1FFFFFFF))
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun WatchlistBtn(vm: VodViewModel, item: VodItem) {
    val on = item.kind to item.id in vm.savedKeys.collectAsState().value
    Btn(stringResource(if (on) R.string.watchlist_in else R.string.watchlist_add)) { vm.toggleWatchlist(item) }
}

/** Movie detail (mockup 02 screen 3) and series detail with season tabs and episode cards (screen 2). */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun VodDetailScreen(vm: VodViewModel, item: VodItem, onStart: (item: VodItem, url: String, title: String, episode: String, startMs: Long) -> Unit, onOpen: (VodItem) -> Unit,
                    onActor: (org.imdtv.iptvtv.data.addons.CastMember) -> Unit = {}, onDownloads: () -> Unit = {}, onMulti: (org.imdtv.iptvtv.data.db.ChannelEntity) -> Unit = {},
                    /** #292: in another player app; null = External Player is off. */ onExternal: ((url: String, title: String, episode: String, startMs: Long) -> Unit)? = null) {
    val details by vm.details.collectAsState()
    val allRows by vm.progress.collectAsState()
    val d = details[item.detailKey]
    LaunchedEffect(item.id, d) { vm.opened(item, d) }
    val versions = vm.versions.collectAsState().value[item.detailKey].orEmpty()
    // Watched in one quality counts for the others.
    val rows = if (versions.size < 2) allRows else remember(allRows, versions, details) { sharedProgress(item, d?.episodes.orEmpty(), versions, allRows) { details[it.detailKey] } }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun episodeTitle(ep: Episode) = context.getString(R.string.vod_episode_title, item.name, ep.season, ep.number)
    val play = remember { FocusRequester() }
    LaunchedEffect(item.id) { vm.loadDetail(item); vm.loadTmdb(item); vm.loadVersions(item); vm.loadExtras(item); vm.loadTmdbDetails(item); vm.loadSimilar(item); withFrameNanos { }; runCatching { play.requestFocus() } }
    val tmdb = vm.tmdb.collectAsState().value[item.detailKey]
    val logo = vm.tmdbDetails.collectAsState().value[item.detailKey]?.logo?.takeIf { vm.settings.collectAsState().value.tmdbDetails }
    // #41 Stremio: Choose source lists every link the add-ons give (Play keeps taking the first); (title, episode, start, links).
    var sources by remember { mutableStateOf<SourcePick?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun chooseSource(url: String, title: String, episode: String, startMs: Long) = scope.launch {
        val links = vm.sourceChoices(url, item)
        if (links.isEmpty()) android.widget.Toast.makeText(context, R.string.vod_stremio_no_stream, android.widget.Toast.LENGTH_LONG).show()
        else sources = SourcePick(title, episode, startMs, links)
    }
    // The same title in several qualities: ask which. Focus starts on the one watched last, else the best.
    var qualities by remember { mutableStateOf<QualityPick?>(null) }
    var asking by remember { mutableStateOf(false) }
    fun onPlay(url: String, title: String, episode: String, startMs: Long) {
        if (asking) return
        asking = true
        scope.launch {
            try {
                val choices = vm.choicesFor(item, d?.episodes?.firstOrNull { it.remoteId == episode })
                if (choices.size < 2) onStart(item, url, title, episode, startMs)
                else qualities = QualityPick(title, startMs, choices, choices.indexOfFirst { c -> c.item.id == allRows.filter { r -> r.kind == item.kind && choices.any { it.item.id == r.itemId } }.maxByOrNull { it.updatedAt }?.itemId }.coerceAtLeast(0))
            } finally { asking = false }
        }
    }
    /** Unwatched clears every version's row, or another's would still count. */
    fun setWatched(watched: Boolean, episode: String = "") {
        vm.setWatched(item, watched, episode)
        if (watched) return
        val ep = d?.episodes?.firstOrNull { it.remoteId == episode }
        versions.filter { it.item.id != item.id }.forEach { v ->
            val theirs = if (item.kind == Kind.MOVIE) "" else details[v.item.detailKey]?.episodes?.firstOrNull { it.season == ep?.season && it.number == ep.number }?.remoteId ?: return@forEach
            if (allRows.any { it.kind == item.kind && it.itemId == v.item.id && it.episode == theirs }) vm.setWatched(v.item, false, theirs)
        }
    }
    val more = rememberTitleButtons(vm, item)
    val stremio = item.streamUrl?.startsWith(org.imdtv.iptvtv.data.source.STREMIO_PLAY) == true || item.kind == Kind.SERIES && d?.episodes?.firstOrNull()?.streamUrl?.startsWith(org.imdtv.iptvtv.data.source.STREMIO_PLAY) == true
    val fav = item.kind to item.id in vm.favouriteKeys.collectAsState().value
    vm.learnedHeights.collectAsState().value // recompose when a height is learned
    val resolution = (d?.height ?: vm.learnedHeight(item))?.let { org.imdtv.iptvtv.player.resolutionLabel(it) }

    val similar = vm.similar.collectAsState().value[item.detailKey].orEmpty()
    // Ones like this: over the page, which is there again on Back.
    val at = vm.similarAt.collectAsState().value[item.detailKey]
    var listClosed by remember { mutableStateOf(false) }
    LaunchedEffect(listClosed) { if (listClosed) { withFrameNanos { }; runCatching { play.requestFocus() }; listClosed = false } }
    if (at != null && similar.isNotEmpty()) {
        TitleListPage(stringResource(R.string.vod_more_like_this), similar, at, onOpen = { i, m -> vm.similarAt.value += item.detailKey to i; onOpen(m) }) { vm.similarAt.value -= item.detailKey; listClosed = true }
        return
    }

    Box(Modifier.fillMaxSize().themeBackground(LocalTheme.current.colors.vodBg)) {
        Backdrop(d?.backdrop ?: item.poster)
        if (item.kind == Kind.MOVIE) {
            Column(Modifier.padding(start = 50.dp, top = 55.dp).width(430.dp)) {
                val about = fileStats(vm, item, null)?.short(length = (d?.durationSecs ?: 0) <= 0).orEmpty()
                Hero(item, d, Modifier, resolution = resolution.takeIf { about.isEmpty() }, tmdb = tmdb, logo = logo)
                listOfNotNull(d?.director?.let { stringResource(R.string.vod_director, it) }, d?.cast?.let { stringResource(R.string.vod_cast, it) }).takeIf { it.isNotEmpty() }?.let {
                    Text(it.joinToString("  ·  "), fontSize = 10.5.sp, color = LocalTheme.current.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
                }
                StatsRow(about, 10.5.sp, Modifier.padding(top = 10.dp))
                ButtonRow {
                    val row = rows.find { it.kind == item.kind && it.itemId == item.id && it.episode == "" }
                    val at = resumeAt(row)
                    PlayButtons(if (at > 0) stringResource(R.string.vod_btn_resume_from, duration(at)) else stringResource(R.string.vod_btn_play), play,
                        onFromStart = if (at > 0) ({ item.streamUrl?.let { onPlay(it, item.name, "", 0) } }) else null,
                        onExternal = onExternal?.let { ext -> { item.streamUrl?.let { ext(it, item.name, "", at) } } }) { item.streamUrl?.let { onPlay(it, item.name, "", at) } }
                    if (stremio) Btn(stringResource(R.string.vod_btn_choose_source)) { item.streamUrl?.let { chooseSource(it, item.name, "", at) } }
                    Btn(stringResource(if (fav) R.string.vod_btn_favourited else R.string.vod_btn_favourite)) { vm.toggleFavourite(item) }
                    WatchlistBtn(vm, item)
                    Btn(stringResource(if (row?.completed == true) R.string.vod_btn_watched else R.string.vod_btn_mark_watched)) { setWatched(row?.completed != true) }
                    more.Buttons(canDownload(item.streamUrl), downloadText(context, vm.downloads.collectAsState().value.let { more.saved.of(null) })) { more.saved.press(null, item.name) }
                    if (!org.imdtv.iptvtv.ui.simpleMode && canDownload(item.streamUrl)) item.streamUrl?.let { url -> Btn(stringResource(R.string.multi_add)) { onMulti(vm.tile(item, item.name, url)) } }
                }
            }
            DownloadMenus(vm, more.saved, item, null, emptyList(), phone = false, onAll = onDownloads)
            item.categoryId?.let { catId ->
                val category by produceState(emptyList<VodItem>(), catId) { value = vm.inCategory(catId).filter { it.id != item.id } }
                val alike = remember(similar, category) { (similar + category).distinctBy { it.id } } // TMDB's recommendations first
                // Bottom-anchored inside the TV-safe area; padding leaves room for the focused poster's scale and outline.
                Column(Modifier.align(Alignment.BottomStart).padding(start = 50.dp, bottom = 20.dp)) {
                    Text(stringResource(R.string.vod_more_like_this), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.padding(bottom = 2.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(11.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, end = 50.dp, top = 6.dp, bottom = 6.dp),
                        modifier = Modifier.offset(x = (-8).dp)) {
                        // By place: TMDB's arriving in front mustn't leave the row scrolled past them.
                        items(alike) { m -> Poster(m, onFocused = {}, onClick = { onOpen(m) }) }
                    }
                }
            }
        } else {
            val eps = d?.episodes.orEmpty()
            val seasons = eps.map { it.season }.distinct().sorted()
            var season by remember(item.id) { mutableStateOf<Int?>(null) }
            val seriesRows = rows.filter { it.kind == item.kind && it.itemId == item.id }
            val next = nextEpisode(eps, seriesRows)
            val sel = season ?: next?.episode?.season ?: seasons.firstOrNull()
            var menuFor by remember(item.id) { mutableStateOf<Episode?>(null) }
            LaunchedEffect(item.id, sel) { sel?.let { delay(300); vm.loadTmdbSeason(item, it) } } // not for every season passed on the way
            val tmdbEps = vm.tmdbEpisodes.collectAsState().value[item.id to (sel ?: -1)].orEmpty()
            Column(Modifier.padding(start = 50.dp, top = 55.dp).width(430.dp)) {
                val about = fileStats(vm, item, next?.episode)?.short(length = true).orEmpty()
                Hero(item, d, Modifier, extra = seasons.size.takeIf { it > 0 }?.let { androidx.compose.ui.res.pluralStringResource(R.plurals.vod_seasons, it, it) }, resolution = resolution.takeIf { about.isEmpty() }, tmdb = tmdb, logo = logo)
                StatsRow(about, 10.5.sp, Modifier.padding(top = 10.dp))
                ButtonRow {
                    val ne = next?.episode
                    val ntitle = ne?.let { episodeTitle(it) }
                    PlayButtons(when {
                        ne == null -> stringResource(R.string.vod_btn_play)
                        next.resume -> stringResource(R.string.vod_btn_resume_episode, ne.season, ne.number)
                        else -> stringResource(R.string.vod_btn_play_episode, ne.season, ne.number)
                    }, play, onFromStart = if (ne != null && next.resume) ({ onPlay(ne.streamUrl, ntitle!!, ne.remoteId, 0) }) else null,
                        onExternal = if (ne != null && onExternal != null) ({ onExternal(ne.streamUrl, ntitle!!, ne.remoteId, if (next.resume) next.startMs else 0) }) else null) {
                        if (ne != null) onPlay(ne.streamUrl, ntitle!!, ne.remoteId, if (next.resume) next.startMs else 0)
                    }
                    Btn(stringResource(if (fav) R.string.vod_btn_favourited else R.string.vod_btn_favourite)) { vm.toggleFavourite(item) }
                    WatchlistBtn(vm, item)
                    if (ne != null) Btn(stringResource(R.string.vod_btn_mark_episode_watched, ne.number)) { setWatched(true, ne.remoteId) }
                    if (eps.size > 1) Btn(stringResource(R.string.shuffle_btn)) { vm.shuffle(item)?.let { onPlay(it.streamUrl, episodeTitle(it), it.remoteId, 0) } }
                    more.Buttons(canDownload(eps.firstOrNull()?.streamUrl), stringResource(R.string.dl_add)) { more.saved.series = true }
                    if (similar.isNotEmpty()) Btn(stringResource(R.string.vod_more_like_this)) { vm.similarAt.value += item.detailKey to 0 }
                }
            }
            Column(Modifier.padding(start = 50.dp, top = 300.dp)) {
                if (d == null) Text(stringResource(R.string.vod_loading_episodes), fontSize = 12.sp, color = LocalTheme.current.colors.muted)
                // Scrolls (#73): in a plain Row the chips past the edge were squeezed to a sliver, whose tall wrapped text pushed the episodes off the screen.
                val seasonState = androidx.compose.foundation.lazy.rememberLazyListState()
                val selFocus = remember { FocusRequester() }
                // Up from an episode and Down from Play land on the season shown, not the nearest chip (focusing one picks it).
                LaunchedEffect(seasons, season == null, next?.episode?.season) { if (season == null && sel != null) seasonState.scrollToItem(seasons.indexOf(sel).coerceAtLeast(0)) }
                LazyRow(state = seasonState, horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 50.dp),
                    modifier = Modifier.padding(bottom = 13.dp).focusProperties { enter = { selFocus } }.focusGroup()) {
                    items(seasons, key = { it }) { s ->
                        FocusBox(onClick = { season = s }, onFocused = { season = s }, modifier = if (s == sel) Modifier.focusRequester(selFocus) else Modifier) { f ->
                            Text(stringResource(R.string.vod_season_tab, s), fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                                color = if (s == sel) Color.Black else LocalTheme.current.colors.muted,
                                modifier = Modifier.border(1.5.dp, if (f) Color.White else Color.Transparent, RoundedCornerShape(17.dp)).padding(2.dp)
                                    .clip(RoundedCornerShape(15.dp)).background(if (s == sel) Color.White else Color(0x14FFFFFF))
                                    .padding(horizontal = 13.dp, vertical = 5.dp))
                        }
                    }
                }
                // As the poster rows: room for the first episode's scale and outline.
                LazyRow(horizontalArrangement = Arrangement.spacedBy(13.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, end = 50.dp), modifier = Modifier.offset(x = (-8).dp)) {
                    items(eps.filter { it.season == sel }, key = { it.remoteId }) { ep ->
                        val r = seriesRows.find { it.episode == ep.remoteId }
                        val t = tmdbEps[ep.number]
                        FocusBox(onClick = { onPlay(ep.streamUrl, episodeTitle(ep), ep.remoteId, resumeAt(r)) },
                            modifier = Modifier.width(216.dp).onLongOk { menuFor = ep }) { f ->
                            Column {
                                Box(
                                    Modifier.graphicsLayer { val s = if (f) 1.06f else 1f; scaleX = s; scaleY = s }
                                        .border(2.dp, if (f) Color.White else Color.Transparent, RoundedCornerShape(8.dp)).padding(3.dp)
                                        .size(210.dp, 118.dp).clip(RoundedCornerShape(6.dp)).background(LocalTheme.current.colors.vodCard),
                                ) {
                                    (ep.thumb ?: t?.still ?: d?.backdrop)?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                                    Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.CenterVertically) {
                                        Chip(stringResource(R.string.vod_episode_short, ep.number), Modifier)
                                        org.imdtv.iptvtv.ui.episodeMark(item, ep.remoteId)?.let { org.imdtv.iptvtv.ui.MarkTag(it, size = 9.sp) }
                                    }
                                    ep.durationSecs?.takeIf { it > 0 }?.let { Chip(duration(it * 1000L), Modifier.align(Alignment.BottomEnd)) }
                                    if (r != null && !r.completed && r.durationMs > 0) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(Color(0x66FFFFFF))) {
                                        Box(Modifier.fillMaxHeight().fillMaxWidth((r.positionMs.toFloat() / r.durationMs).coerceIn(0f, 1f)).background(LocalTheme.current.colors.accent))
                                    }
                                    if (vm.downloads.collectAsState().value.let { more.saved.of(ep)?.status } == org.imdtv.iptvtv.data.downloads.DownloadStatus.DONE) Chip("⬇", Modifier.align(Alignment.TopStart))
                                    if (r?.completed == true) Chip("✓", Modifier.align(Alignment.TopEnd))
                                }
                                Text(ep.title, fontSize = 12.sp * org.imdtv.iptvtv.ui.LocalVodTitleScale.current, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, bottom = 3.dp))
                                val muted = LocalTheme.current.colors.muted
                                // Discord, 25 Dec: TMDB's score and first showing, and its description where the playlist has none.
                                listOfNotNull(t?.score?.let { "★ %.1f".format(it) }, t?.aired?.let(::airDate)).takeIf { it.isNotEmpty() }?.let {
                                    Text(it.joinToString(" · "), fontSize = 9.5.sp, color = muted, maxLines = 1) }
                                (ep.plot?.takeIf { it.isNotBlank() } ?: t?.plot)?.let {
                                    if (f) org.imdtv.iptvtv.ui.ScrollingText(it, maxLines = 2, fontSize = 9.5.sp, lineHeight = 13.sp, color = muted)
                                    else Text(it, fontSize = 9.5.sp, lineHeight = 13.sp, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            DownloadMenus(vm, more.saved, item, next?.episode, eps.filter { it.season == sel }, phone = false, onAll = onDownloads)
            menuFor?.let { ep ->
                val r = seriesRows.find { it.episode == ep.remoteId }
                val items = listOfNotNull<Pair<String, () -> Unit>>(
                    onExternal?.let { ext -> stringResource(R.string.set_b_external_player) to { menuFor = null; ext(ep.streamUrl, episodeTitle(ep), ep.remoteId, resumeAt(r)) } },
                    if (r != null && !r.completed && r.positionMs > 0) stringResource(R.string.vod_menu_play_from_start) to { menuFor = null; onPlay(ep.streamUrl, episodeTitle(ep), ep.remoteId, 0) } else null,
                    if (stremio) stringResource(R.string.vod_btn_choose_source) to { menuFor = null; chooseSource(ep.streamUrl, episodeTitle(ep), ep.remoteId, resumeAt(r)) } else null,
                    if (r?.completed == true) stringResource(R.string.vod_menu_mark_unwatched) to { menuFor = null; setWatched(false, ep.remoteId) }
                    else stringResource(R.string.vod_btn_mark_watched) to { menuFor = null; setWatched(true, ep.remoteId) },
                    stringResource(R.string.file_info) to { menuFor = null; more.file = FileOf(ep) },
                    if (canDownload(ep.streamUrl)) downloadText(context, more.saved.of(ep)) to { menuFor = null; more.saved.press(ep, episodeTitle(ep)) } else null,
                    if (!org.imdtv.iptvtv.ui.simpleMode && canDownload(ep.streamUrl)) stringResource(R.string.multi_add) to { menuFor = null; onMulti(vm.tile(item, episodeTitle(ep), ep.streamUrl, ep.remoteId)) } else null,
                )
                ContextMenu(stringResource(R.string.vod_season_episode, ep.season, ep.number), items) { menuFor = null }
            }
        }
        more.file?.let { f -> FileInfoMenu(vm, item, f.ep, phone = false) { more.file = null } }
        if (more.lists) ListsMenu(vm, item, phone = false) { more.lists = false }
        if (more.cast) CastPanel(vm.extras.collectAsState().value[item.detailKey]?.cast.orEmpty(), { more.cast = false }) { more.cast = false; onActor(it) }
        sources?.let { pick ->
            ContextMenu(stringResource(R.string.vod_btn_choose_source), pick.links.map { (label, url) -> label to { sources = null; onStart(item, url, pick.title, pick.episode, pick.startMs) } }) { sources = null }
        }
        qualities?.let { pick -> QualityMenu(pick.title, item.poster, pick.choices, pick.focus, onDismiss = { qualities = null }) { c -> qualities = null; onStart(c.item, c.url, pick.title, c.episode, pick.startMs) } }
    }
}

/** The title page's buttons: they run past the text's column, and scroll where a language needs more than the screen. */
@Composable
private fun ButtonRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.padding(top = 16.dp).wrapContentWidth(Alignment.Start, unbounded = true).widthIn(max = 890.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()), content = content)

internal class FileOf(val ep: Episode?)

/** The trailer, the cast, saving and lists: the same on a film's and a series' page. */
private class TitleButtons(val vm: VodViewModel, val item: VodItem, val saved: DownloadActions) {
    var lists by mutableStateOf(false)
    var cast by mutableStateOf(false)
    /** File Info is up: for this episode, or the film. */
    var file by mutableStateOf<FileOf?>(null)

    @Composable
    fun Buttons(download: Boolean, downloadLabel: String, onDownload: () -> Unit) {
        val context = androidx.compose.ui.platform.LocalContext.current
        if (!vm.kidsInUse.collectAsState().value) Btn(stringResource(R.string.trailer_btn)) { playTrailer(context, vm, item) }
        if (!vm.extras.collectAsState().value[item.detailKey]?.cast.isNullOrEmpty()) Btn(stringResource(R.string.cast_btn)) { cast = true }
        if (item.kind == Kind.MOVIE) Btn(stringResource(R.string.file_info)) { file = FileOf(null) }
        if (download) Btn(downloadLabel, onClick = onDownload)
        Btn(stringResource(R.string.lists_add)) { lists = true }
    }
}

@Composable
private fun rememberTitleButtons(vm: VodViewModel, item: VodItem): TitleButtons { val a = rememberDownloadActions(vm, item); return remember(a) { TitleButtons(vm, item, a) } }

private class QualityPick(val title: String, val startMs: Long, val choices: List<VersionChoice>, val focus: Int)

/** Which quality of [title] to play, best first: a window in the middle of the screen, the page dimmed behind it. */
@Composable
internal fun QualityMenu(title: String, poster: String?, choices: List<VersionChoice>, focus: Int, onDismiss: () -> Unit, onPick: (VersionChoice) -> Unit) {
    val c = LocalTheme.current.colors
    val first = remember { FocusRequester() }
    val grow = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, androidx.compose.animation.core.tween(180)) }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    val shape = RoundedCornerShape(18.dp)
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        // Touch: a tap beside the window closes it.
        Box(Modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures { onDismiss() } }, contentAlignment = Alignment.Center) {
            Row(Modifier.graphicsLayer { alpha = grow.value; val k = .94f + .06f * grow.value; scaleX = k; scaleY = k }
                .shadow(30.dp, shape).clip(shape).background(Color(0xFA101A1D)).border(1.5.dp, c.accent, shape)
                .pointerInput(Unit) { detectTapGestures { } }.padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                if (poster != null) AsyncImage(poster, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(140.dp, 210.dp).clip(RoundedCornerShape(10.dp)).background(c.vodCard))
                Column(Modifier.width(320.dp).heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp - 110).dp)) {
                    Text(stringResource(R.string.quality_choose), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.accent)
                    Text(title, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp, bottom = 14.dp))
                    Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val standard = stringResource(R.string.quality_standard)
                        choices.forEachIndexed { i, choice ->
                            FocusBox(onClick = { onPick(choice) }, modifier = if (i == focus) Modifier.focusRequester(first) else Modifier) { f ->
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (f) Color.White else Color(0x1AFFFFFF))
                                    .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(choice.label ?: standard, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (f) Color.Black else Color.White, modifier = Modifier.weight(1f))
                                    if (f) Text("▶", fontSize = 12.sp, color = Color.Black)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** TMDB's "2021-03-12" as the TV writes dates; null when it isn't one. */
private fun airDate(iso: String): String? = runCatching {
    java.time.LocalDate.parse(iso).format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)) }.getOrNull()

private class SourcePick(val title: String, val episode: String, val startMs: Long, val links: List<Pair<String, String>>)

/** The playlists' titles like another: a grid with its name above. [at]: the one opened last, focused again. */
@Composable
private fun TitleListPage(name: String, items: List<VodItem>, at: Int, onOpen: (Int, VodItem) -> Unit, onClose: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onClose)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    val home = at.coerceIn(items.indices)
    Column(Modifier.fillMaxSize().themeBackground(LocalTheme.current.colors.vodBg).padding(start = 50.dp, top = 40.dp)) {
        Text(name, fontSize = 26.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
        LazyVerticalGrid(GridCells.Fixed(7), state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(home), verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, top = 14.dp, end = 42.dp, bottom = 20.dp), modifier = Modifier.fillMaxSize().offset(x = (-8).dp)) {
            itemsIndexed(items) { i, m -> Poster(m, if (i == home) Modifier.focusRequester(first) else Modifier, caption = true, onFocused = {}) { onOpen(i, m) } }
        }
    }
}

@Composable
private fun Chip(text: String, modifier: Modifier) {
    Text(text, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White,
        modifier = modifier.padding(7.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x99000000)).padding(horizontal = 5.dp, vertical = 1.5.dp))
}

/** Long OK on a title in Continue watching (Discord, 23 Dec): take just that one out. */
@Composable
fun ContinueMenu(vm: VodViewModel, item: VodItem, onDismiss: () -> Unit) =
    org.imdtv.iptvtv.ui.ContextMenu(item.name, listOf(stringResource(R.string.vod_remove_continue) to { vm.removeFromContinue(item); onDismiss() })) { onDismiss() }
