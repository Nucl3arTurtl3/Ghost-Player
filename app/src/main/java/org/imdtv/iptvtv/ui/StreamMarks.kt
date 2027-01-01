package org.imdtv.iptvtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.ChannelCheckEntity
import org.imdtv.iptvtv.data.db.StreamState
import org.imdtv.iptvtv.ui.vod.VodItem

/** What the small mark in a channel's or poster's corner says. */
enum class StreamMark(val text: String?, val textRes: Int?, val colour: Color, val dark: Boolean = false) {
    UHD("4K", null, Color(0xFFFFC107), dark = true), FHD("FHD", null, Color(0xFF1E88E5)), HD("HD", null, Color(0xFF2E9E5B)), SD("SD", null, Color(0xFF6B7280)),
    DEAD(null, R.string.check_dead_mark, Color(0xFFD32F2F)), BLACK(null, R.string.check_black_mark, Color(0xFF000000)), RADIO("♪", null, Color(0xFF7E57C2));

    companion object {
        /** The same steps as the player's own tag (resolutionLabel). */
        fun of(height: Int) = when { height < 720 -> SD; height == 720 -> HD; height <= 1440 -> FHD; else -> UHD }
        /** As kept for a movie or show: 0 = it doesn't play, below = no picture. */
        fun ofTitle(height: Int) = when { height == 0 -> DEAD; height < 0 -> BLACK; else -> of(height) }
        fun of(c: ChannelCheckEntity): StreamMark? = when (c.state) { StreamState.DEAD -> DEAD; StreamState.BLACK -> BLACK; StreamState.AUDIO -> RADIO; StreamState.OK -> c.height.takeIf { it > 0 }?.let(::of) }
    }
}

/** Channel id → its mark; empty with the setting off. */
val LocalChannelMarks = compositionLocalOf<Map<Long, StreamMark>> { emptyMap() }
/** Film → picture height as measured or as the provider's own information has it (VodViewModel.heightKey); null with the setting off. */
val LocalFilmHeights = compositionLocalOf<Map<String, Int>?> { null }

internal fun heightKey(item: VodItem) = "${item.providerId}:${item.kind}:${item.remoteId}"

/** An episode's own: each keeps what it was when it was played. */
internal fun episodeHeightKey(show: VodItem, episode: String) = "${show.providerId}:EPISODE:$episode"

/** What was measured (a show: its episode played last), else what the title's own name says ("4K | Film"); most say nothing. */
internal fun titleMark(measured: Int?, name: String): StreamMark? =
    if (measured != null) StreamMark.ofTitle(measured) else org.imdtv.iptvtv.ui.vod.nameHeight(name)?.let(StreamMark::of)

@Composable
internal fun posterMark(item: VodItem): StreamMark? {
    val heights = LocalFilmHeights.current ?: return null
    val measured = heights[heightKey(item)]
    return androidx.compose.runtime.remember(measured, item.name) { titleMark(measured, item.name) }
}

/** The mark of an [episode] played before; null = not played yet, or with the setting off. */
@Composable
internal fun episodeMark(show: VodItem, episode: String): StreamMark? = LocalFilmHeights.current?.get(episodeHeightKey(show, episode))?.let(StreamMark::ofTitle)

@Composable
fun MarkTag(mark: StreamMark, modifier: Modifier = Modifier, size: TextUnit = 7.5.sp) {
    val about = when (mark) { StreamMark.DEAD -> stringResource(R.string.check_dead); StreamMark.BLACK -> stringResource(R.string.check_black); else -> mark.text.orEmpty() }
    Text(mark.text ?: stringResource(mark.textRes!!), fontSize = size, lineHeight = size * 1.2f, fontWeight = FontWeight.Bold, color = if (mark.dark) Color.Black else Color.White, maxLines = 1, softWrap = false,
        modifier = modifier.semantics { contentDescription = about }.background(Color(0x66FFFFFF), RoundedCornerShape(3.dp)).padding(.5.dp)
            .background(mark.colour, RoundedCornerShape(2.5.dp)).padding(horizontal = 3.dp, vertical = .5.dp))
}
