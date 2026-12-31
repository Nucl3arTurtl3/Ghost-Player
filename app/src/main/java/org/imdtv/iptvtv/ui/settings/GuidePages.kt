package org.imdtv.iptvtv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.epg.FreeGuide
import org.imdtv.iptvtv.data.epg.GuideEntry
import org.imdtv.iptvtv.ui.LocalMenuCentred
import org.imdtv.iptvtv.ui.MenuFrame
import org.imdtv.iptvtv.ui.MenuItem
import org.imdtv.iptvtv.ui.theme.LocalTheme

/** TV guide › Free guides by country, Fix missing guides. Both follow VesperTV's (GPL-3.0, see NOTICE). */
enum class GuidePage(@StringRes val title: Int, @StringRes val explanation: Int) {
    FREE(R.string.free_title, R.string.free_expl), MISSING(R.string.miss_title, R.string.miss_expl)
}

@Composable
internal fun GuidePageView(vm: SettingsViewModel, page: GuidePage, modifier: Modifier, first: FocusRequester, onClose: () -> Unit) {
    BackHandler { onClose() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    val id = vm.providerId.collectAsState().value
    Column(modifier) {
        Text(stringResource(page.title), fontSize = 20.sp, color = Color.White, modifier = Modifier.padding(top = 6.dp, bottom = 18.dp))
        if (id != null) when (page) { GuidePage.FREE -> FreeGuidesPage(vm, id, first); GuidePage.MISSING -> MissingGuidesPage(vm, id, first) }
    }
}

@Composable
private fun Note(text: String) = Text(text, fontSize = 14.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))

@Composable
private fun FreeGuidesPage(vm: SettingsViewModel, providerId: Long, first: FocusRequester) {
    var attempt by remember { mutableIntStateOf(0) }
    var guides by remember { mutableStateOf<List<FreeGuide>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var countries by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(attempt) {
        failed = false
        countries = vm.playlistCountries(providerId)
        try { guides = vm.freeGuides() } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; failed = true }
    }
    val s by vm.settings.collectAsState()
    val sources by vm.activeSources.collectAsState()
    val locale = LocalConfiguration.current.locales[0]
    val updating by vm.guideUpdating.collectAsState()
    val progress by vm.guideProgress.collectAsState()
    val shown = guides
    val groups = remember(shown, countries, locale) {
        val all = shown.orEmpty().sortedWith(compareBy(java.text.Collator.getInstance(locale)) { it.name(locale) })
        val near = all.filter { it.country in countries.take(6) }
        listOf(R.string.free_suggested to near, R.string.free_countries to (all - near.toSet()).filter { it.country != null }, R.string.free_networks to all.filter { it.country == null }).filter { it.second.isNotEmpty() }
    }
    val list = rememberLazyListState()
    // `first` goes on a row that is on screen, as in Open-source logos; the top row says how things are and OK starts the update.
    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            SettingRow(stringResource(if (failed) R.string.free_again else R.string.set_a_update_now), if (failed) stringResource(R.string.free_failed) else if (shown == null) stringResource(R.string.free_loading)
                else if (updating) progress?.let { guideProgressText(it) } ?: stringResource(R.string.set_a_updating_guide) else stringResource(R.string.free_note), null,
                if (list.firstVisibleItemIndex == 0) Modifier.focusRequester(first) else Modifier, busy = shown == null && !failed || updating) { if (failed) attempt++ else vm.refreshGuide() }
        }
        groups.forEach { (title, l) ->
            item(key = title) { SettingsHeading(title) }
            items(l, key = { it.code }) { g ->
                val source = sources.find { it.url == g.url }
                val name = g.name(locale)
                val on = source != null && g.url !in s.guidesOff
                val size = g.bytes?.let { "%.1f MB".format(locale, it / 1_048_576.0) }.orEmpty()
                val state = if (on) source?.lastStatus?.let { guideDetail(it) } else null
                SwitchRow(name, listOf(size, state.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "), on,
                    if (list.firstVisibleItemIndex > 0 && list.layoutInfo.visibleItemsInfo.getOrNull(1)?.key == g.code) Modifier.focusRequester(first) else Modifier) { vm.setFreeGuide(providerId, g, name, it) }
            }
        }
    }
}

@Composable
private fun MissingGuidesPage(vm: SettingsViewModel, providerId: Long, first: FocusRequester) {
    LaunchedEffect(providerId) { vm.missingGuides.value = null; vm.findMissing(providerId) }
    val m = vm.missingGuides.collectAsState().value?.takeIf { it.providerId == providerId }
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<MissingChannel?>(null) }
    val rows = remember(m, query) { val w = query.lowercase().split(' ').filter { it.isNotBlank() }; m?.channels.orEmpty().filter { c -> (c.channel.customName ?: c.channel.name).lowercase().let { n -> w.all(n::contains) } } }
    val list = rememberLazyListState()
    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            SettingRow(stringResource(R.string.miss_all), if (m == null) stringResource(R.string.miss_looking) else stringResource(R.string.miss_all_expl), m?.sure?.size?.toString(),
                Modifier.focusRequester(first), busy = m == null) { m?.sure?.takeIf { it.isNotEmpty() }?.let(vm::linkGuides) }
        }
        if (m != null && m.undo.isNotEmpty()) item { SettingRow(stringResource(R.string.miss_undo), stringResource(R.string.miss_undo_expl, m.undo.size), null) { runCatching { first.requestFocus() }; vm.undoLinks() } }
        if (m != null && m.channels.size > 10) item {
            EditRow(stringResource(R.string.miss_find), if (query.isBlank()) stringResource(R.string.live_picker_search_hint) else "“$query”", null, query) { query = it.trim() }
        }
        if (m != null) item { SettingsHeading(stringResource(R.string.miss_count, rows.count { it.channel.id !in m.done })) }
        if (m != null && m.channels.isEmpty()) item { Note(stringResource(R.string.miss_none)) }
        items(rows, key = { it.channel.id }) { c ->
            val done = m?.done?.get(c.channel.id)
            val best = done ?: c.suggestions.firstOrNull()?.entry
            val detail = listOfNotNull(c.category, if (done != null) "✓ ${done.label}" else if (best == null) stringResource(R.string.miss_no_match) else stringResource(R.string.miss_closest, best.label), best?.let { m?.onNow?.get(it.key) }?.let { stringResource(R.string.live_picker_now, it) })
            SettingRow(c.channel.customName ?: c.channel.name, detail.joinToString(" · "), "›") { open = c }
        }
    }
    val c = open
    if (c != null && m != null) GuideChoiceMenu(vm, m, c) { open = null }
}

/** OK on a channel: the closest guide channels with what they show now, or a search through all of them. */
@Composable
private fun GuideChoiceMenu(vm: SettingsViewModel, m: MissingGuides, c: MissingChannel, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<Pair<List<GuideEntry>, Map<String, String>>?>(null) }
    LaunchedEffect(query) { found = if (query.isBlank()) null else vm.searchGuides(query) }
    val shown = if (query.isBlank()) c.suggestions.map { it.entry } to m.onNow else found
    androidx.compose.runtime.CompositionLocalProvider(LocalMenuCentred provides true) {
        MenuFrame(stringResource(R.string.live_picker_title, c.channel.customName ?: c.channel.name), onDismiss) { f ->
            val start = remember { c.suggestions.isNotEmpty() } // the closest match first: OK, OK is all most channels need
            shown?.first?.forEachIndexed { i, e ->
                MenuItem("${e.label} · ${m.sources[e.sourceId].orEmpty()}", if (start && i == 0 && query.isBlank()) Modifier.focusRequester(f) else Modifier,
                    note = shown.second[e.key]?.let { stringResource(R.string.live_picker_now, it) } ?: stringResource(R.string.miss_not_loaded).takeIf { e.key !in m.live }) { vm.linkGuides(listOf(c.channel to e), keepRows = true); onDismiss() }
            }
            if (shown == null) Note(stringResource(R.string.live_looking)) else if (shown.first.isEmpty()) Note(stringResource(if (query.isBlank()) R.string.miss_no_match else R.string.live_picker_none_match))
            EditRow(stringResource(R.string.live_picker_search), if (query.isBlank()) stringResource(R.string.live_picker_search_hint) else "“$query”", null, query, if (start) Modifier else Modifier.focusRequester(f)) { query = it.trim() }
        }
    }
}
