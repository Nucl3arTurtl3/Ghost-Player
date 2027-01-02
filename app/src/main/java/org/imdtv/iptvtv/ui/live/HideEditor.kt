package org.imdtv.iptvtv.ui.live

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.ui.MenuFrame
import org.imdtv.iptvtv.ui.MenuItem
import org.imdtv.iptvtv.ui.theme.LocalTheme

internal fun tick(on: Boolean) = if (on) "✓  " else "✕  "

/** What Live TV shows, without going to Settings: OK hides or shows, Right goes into a category, Left or Back comes out. [start] and [at]: open there. */
@Composable
internal fun HideEditor(vm: LiveViewModel, playlist: Long, start: Long?, at: Long?, onDone: () -> Unit) {
    val cats by remember(playlist) { vm.editCategories(playlist) }.collectAsState(null)
    val sizes by produceState(emptyMap<Long, Int>(), playlist) { value = vm.categorySizes(playlist) }
    var open by remember { mutableStateOf(start) }
    var back by remember { mutableStateOf<Long?>(null) } // the category come out of
    val list = cats ?: return
    val cat = list.find { it.id == open }
    key(cat?.id) { if (cat == null) CategoriesPage(vm, list, sizes, back, onDone) { open = it } else ChannelsPage(vm, cat, at) { back = cat.id; open = null } }
}

@Composable
private fun CategoriesPage(vm: LiveViewModel, list: List<CategoryEntity>, sizes: Map<Long, Int>, at: Long?, onDone: () -> Unit, onOpen: (Long) -> Unit) =
    MenuFrame(stringResource(R.string.set_a_hide_or_show), onDone) { first ->
        val here = list.indexOfFirst { it.id == at }.coerceAtLeast(0)
        Hint(R.string.live_edit_hint)
        All({ vm.showCategories(list.map { it.id }, true) }, { vm.showCategories(list.map { it.id }, false) })
        LazyColumn(Modifier.heightIn(max = 330.dp), rememberLazyListState((here - 3).coerceAtLeast(0))) {
            itemsIndexed(list, key = { _, c -> c.id }) { i, c ->
                val n = sizes[c.id] ?: 0
                MenuItem(tick(!c.hidden) + c.name.ifEmpty { stringResource(R.string.live_uncategorised) }, (if (i == here) Modifier.focusRequester(first) else Modifier).on(Key.DirectionRight) { onOpen(c.id) },
                    more = true, note = pluralStringResource(R.plurals.live_edit_channels, n, n)) { vm.showCategories(listOf(c.id), c.hidden) }
            }
        }
    }

@Composable
private fun ChannelsPage(vm: LiveViewModel, cat: CategoryEntity, at: Long?, onBack: () -> Unit) {
    val strip by vm.strip.collectAsState()
    val loaded by remember(cat.id) { vm.editChannels(cat.id) }.collectAsState(null)
    val list: List<ChannelEntity> = loaded ?: return
    MenuFrame(cat.name.ifEmpty { stringResource(R.string.live_uncategorised) }, onBack) { first ->
        val here = list.indexOfFirst { it.id == at }.coerceAtLeast(0)
        Hint(R.string.live_edit_hint_channels)
        All({ vm.showChannels(cat, list, true) }, { vm.showChannels(cat, list, false) }, if (list.isEmpty()) Modifier.focusRequester(first) else Modifier, onBack)
        LazyColumn(Modifier.heightIn(max = 330.dp), rememberLazyListState((here - 3).coerceAtLeast(0))) {
            itemsIndexed(list, key = { _, c -> c.id }) { i, ch ->
                MenuItem(tick(!cat.hidden && !ch.hidden) + ch.displayName(strip), (if (i == here) Modifier.focusRequester(first) else Modifier).on(Key.DirectionLeft, onBack)) { vm.tapChannel(cat, list, ch) }
            }
        }
    }
}

@Composable
private fun Hint(text: Int) = Text(stringResource(text), fontSize = 13.sp, lineHeight = 17.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(bottom = 6.dp))

@Composable
private fun All(show: () -> Unit, hide: () -> Unit, modifier: Modifier = Modifier, onLeft: () -> Unit = {}) {
    MenuItem(stringResource(R.string.set_a_show_all), modifier.on(Key.DirectionLeft, onLeft), onClick = show)
    MenuItem(stringResource(R.string.set_a_hide_all), Modifier.on(Key.DirectionLeft, onLeft), onClick = hide)
}

private fun Modifier.on(key: Key, f: () -> Unit) = onPreviewKeyEvent { e -> (e.key == key).also { if (it && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) f() } }
