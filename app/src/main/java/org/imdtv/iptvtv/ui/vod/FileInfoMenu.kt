package org.imdtv.iptvtv.ui.vod

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.model.Episode
import org.imdtv.iptvtv.data.source.FileInfo
import org.imdtv.iptvtv.data.source.FileLine
import org.imdtv.iptvtv.data.source.lines
import org.imdtv.iptvtv.ui.LocalMenuCentred
import org.imdtv.iptvtv.ui.MenuFrame
import org.imdtv.iptvtv.ui.MenuItem
import org.imdtv.iptvtv.ui.phone.Sheet
import org.imdtv.iptvtv.ui.theme.LocalTheme

private val FileLine.label get() = when (this) {
    FileLine.RESOLUTION -> R.string.file_resolution; FileLine.HDR -> R.string.file_hdr; FileLine.FRAMES -> R.string.file_frames; FileLine.VIDEO -> R.string.file_video; FileLine.SOUND -> R.string.file_sound
    FileLine.SUBTITLES -> R.string.file_subtitles; FileLine.SIZE -> R.string.file_size; FileLine.LENGTH -> R.string.file_length; FileLine.BITRATE -> R.string.file_bitrate; FileLine.TYPE -> R.string.file_type
}

/** File Info: what a movie's or [ep]isode's file is made of. */
@Composable
internal fun FileInfoMenu(vm: VodViewModel, item: VodItem, ep: Episode?, phone: Boolean, onDismiss: () -> Unit) {
    DisposableEffect(item.id, ep?.remoteId) { vm.loadFile(item, ep); onDispose(vm::closeFile) }
    val file by vm.file.collectAsState()
    val body: @Composable () -> Unit = {
        val lines = file?.info?.lines().orEmpty()
        val small = if (phone) 13.sp else 11.5.sp; val big = if (phone) 15.sp else 13.sp
        lines.forEach { (k, v) -> Row(Modifier.padding(vertical = if (phone) 7.dp else 4.dp)) {
            Text(stringResource(k.label), fontSize = small, color = LocalTheme.current.colors.muted, modifier = Modifier.width(if (phone) 116.dp else 112.dp))
            Text(v, fontSize = big, lineHeight = big * 1.35f, color = Color.White)
        } }
        if (file?.reading != false) Text(stringResource(R.string.file_reading), fontSize = small, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(vertical = 6.dp))
        else if (lines.isEmpty()) Text(stringResource(R.string.file_none), fontSize = big, color = Color.White, modifier = Modifier.padding(vertical = 6.dp))
    }
    val title = ep?.let { stringResource(R.string.vod_episode_title, item.name, it.season, it.number) } ?: item.name
    if (phone) Sheet(title, onDismiss) { Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp)) { body() } }
    else CompositionLocalProvider(LocalMenuCentred provides true) { MenuFrame(title, onDismiss) { first -> Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) { body() }; MenuItem(stringResource(R.string.file_close), Modifier.focusRequester(first), onClick = onDismiss) } }
}

/** What matters most of the file Play would start; empty until known. */
@Composable
internal fun fileStats(vm: VodViewModel, item: VodItem, ep: Episode?): FileInfo? {
    val url = ep?.streamUrl ?: item.streamUrl.takeIf { item.kind == org.imdtv.iptvtv.data.model.Kind.MOVIE }
    DisposableEffect(item.id, url) { if (url != null) vm.loadStats(item, ep); onDispose(vm::stopStats) }
    return vm.stats.collectAsState().value[url]
}

/** Its place is kept while it's empty: Play mustn't move under a finger. */
@Composable
internal fun StatsRow(stats: List<String>, size: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier) =
    Row(modifier.height(with(androidx.compose.ui.platform.LocalDensity.current) { (size * 2.1f).toDp() }).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        stats.forEach { Text(it, fontSize = size, lineHeight = size, maxLines = 1, fontWeight = FontWeight.SemiBold, color = Color.White,
            modifier = Modifier.border(1.dp, LocalTheme.current.colors.accent.copy(alpha = .6f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp)) }
    }
