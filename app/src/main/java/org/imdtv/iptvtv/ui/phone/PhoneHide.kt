package org.imdtv.iptvtv.ui.phone

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.toggleable
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.imdtv.iptvtv.ui.theme.LocalTheme

/** What Live TV shows: a tap on the tick hides or shows, a tap on a category's name lists its channels. */
@Composable
internal fun HideSheet(live: LiveViewModel, onDismiss: () -> Unit) {
    val playlist = remember { live.editedPlaylist } ?: return
    val cats by remember { live.editCategories(playlist) }.collectAsState(emptyList())
    val sizes by produceState(emptyMap<Long, Int>()) { value = live.categorySizes(playlist) }
    val strip by live.strip.collectAsState()
    var open by remember { mutableStateOf<Long?>(null) }
    var find by remember(open) { mutableStateOf("") }
    val none = stringResource(R.string.live_uncategorised)
    val cat = cats.find { it.id == open }
    fun fits(name: String) = find.isBlank() || name.contains(find.trim(), ignoreCase = true)
    val places = androidx.compose.foundation.lazy.rememberLazyListState()
    Sheet(cat?.name?.ifEmpty { none } ?: stringResource(R.string.set_a_hide_or_show), { if (cat != null) open = null else onDismiss() }, high = true) {
        if (cat == null) {
            val list = cats.filter { fits(it.name.ifEmpty { none }) }
            Top(stringResource(R.string.live_edit_hint_phone), find, { find = it }, { live.showCategories(list.map { it.id }, true) }) { live.showCategories(list.map { it.id }, false) }
            LazyColumn(state = places) { items(list, key = { it.id }) { c -> val n = sizes[c.id] ?: 0
                Line(c.name.ifEmpty { none }, pluralStringResource(R.plurals.live_edit_channels, n, n), !c.hidden, { live.showCategories(listOf(c.id), c.hidden) }) { open = c.id } } }
        } else {
            val all by remember(cat.id) { live.editChannels(cat.id) }.collectAsState(emptyList())
            Row(Modifier.fillMaxWidth().clickable { open = null }.heightIn(min = 48.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) { Text("‹  " + stringResource(R.string.phone_categories), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = LocalTheme.current.colors.accent) }
            Top(null, find, { find = it }, { live.showChannels(cat, all, true) }) { live.showChannels(cat, all, false) }
            LazyColumn { items(all.filter { fits(it.displayName(strip)) }, key = { it.id }) { ch -> Line(ch.displayName(strip), null, !cat.hidden && !ch.hidden, { live.tapChannel(cat, all, ch) }, null) } }
        }
    }
}

@Composable
private fun Top(hint: String?, find: String, onFind: (String) -> Unit, show: () -> Unit, hide: () -> Unit) {
    if (hint != null) Text(hint, fontSize = 13.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp))
    SearchBox(find, stringResource(R.string.phone_find_channel), Modifier.padding(horizontal = 20.dp), onChange = onFind)
    // All of them: with something typed in, which would be only some, they are away.
    if (find.isBlank()) Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) { Chip(stringResource(R.string.set_a_show_all), onClick = show); Chip(stringResource(R.string.set_a_hide_all), onClick = hide) }
}

@Composable
private fun Line(name: String, note: String?, on: Boolean, onTick: () -> Unit, onOpen: (() -> Unit)?) {
    val c = LocalTheme.current.colors
    Row(Modifier.fillMaxWidth().then(if (onOpen == null) Modifier.toggleable(on, role = Role.Checkbox) { onTick() } else Modifier), verticalAlignment = Alignment.CenterVertically) {
        Box((if (onOpen != null) Modifier.toggleable(on, role = Role.Checkbox) { onTick() } else Modifier).padding(start = 8.dp).size(56.dp, 52.dp), Alignment.Center) { Text(if (on) "✓" else "✕", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (on) c.accent else Color(0x66FFFFFF), textAlign = TextAlign.Center) }
        Row(Modifier.weight(1f).then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).heightIn(min = 52.dp).padding(end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(name, fontSize = 16.sp, color = if (on) Color.White else c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis); if (note != null) Text(note, fontSize = 13.sp, color = c.muted) }
            if (onOpen != null) Text("›", fontSize = 22.sp, color = c.muted)
        }
    }
}
