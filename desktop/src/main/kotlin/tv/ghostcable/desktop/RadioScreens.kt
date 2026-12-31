package tv.ghostcable.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.imdtv.iptvtv.data.model.Channel

/** What is on: the song the station sends, else the guide's programme. */
@Composable
private fun line(app: App, c: Channel): String? = (if (app.radioOn?.remoteId == c.remoteId) org.imdtv.iptvtv.player.songTitle(null, app.player.song, c.name) else null) ?: app.guide?.at(c, LocalNow.current)?.title

@Composable
fun RadioPage(app: App, c: Catalogue) = Row(Modifier.fillMaxSize().padding(14.dp), Arrangement.spacedBy(16.dp)) {
    val categories = remember(c, app.stations) { val used = c.channels.filter(app::isStation).map { it.categoryRemoteId }.toSet(); c.liveCategories.filter { it.remoteId in used } }
    val list = remember(c, app.stations, app.radioCategory, app.config.favourites) { app.stationsIn(app.radioCategory) }
    Column(Modifier.weight(1f)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Chip("All stations", app.radioCategory == ALL) { app.radioCategory = ALL } }; item { Chip("Favorites", app.radioCategory == FAVOURITES) { app.radioCategory = FAVOURITES } }
            items(categories) { Chip(it.name, app.radioCategory == it.remoteId) { app.radioCategory = it.remoteId } }
        }
        Spacer(Modifier.height(12.dp))
        if (list.isEmpty()) Hint("No stations here", "Use the star on a station to add it to Favorites.")
        else LazyVerticalGrid(GridCells.Adaptive(170.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.remoteId }) { s ->
                Column(Modifier.pressable(app.radioOn?.remoteId == s.remoteId, 12.dp, C.cell) { app.watch(s) }.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Picture(s.logo, s.name, Modifier.size(84.dp), fit = true, small = true); T(s.name, Modifier.padding(top = 8.dp), 13.5.sp, weight = FontWeight.SemiBold); T(line(app, s).orEmpty(), size = 12.sp, color = C.muted)
                }
            }
        }
    }
    Column(Modifier.width(320.dp).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(C.panel).padding(22.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        val on = app.radioOn
        if (on == null) { T("Pick a station", size = 18.sp, weight = FontWeight.SemiBold); T("It plays on while you look around the app.", Modifier.padding(top = 6.dp), color = C.muted, lines = 2); return@Column }
        Picture(on.logo, on.name, Modifier.size(190.dp), fit = true); T(on.name, Modifier.padding(top = 18.dp), 20.sp, weight = FontWeight.Bold, lines = 2)
        T(status(app) ?: line(app, on).orEmpty(), Modifier.padding(top = 4.dp, bottom = 16.dp), color = C.muted, lines = 3)
        Buttons(app, on)
    }
}

private fun status(app: App): String? = when (app.player.state) { PlayState.LOADING -> "Loading…"; PlayState.PAUSED -> "Paused"; PlayState.FAILED -> app.player.trouble?.title ?: "This doesn't play right now"; else -> null }

@Composable
private fun Buttons(app: App, on: Channel) = Row(verticalAlignment = Alignment.CenterVertically) {
    IconBtn(Icons.Filled.SkipPrevious, "Previous station") { app.zap(-1) }
    IconBtn(if (app.player.state == PlayState.PLAYING) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause", size = 30.dp) { app.player.toggle() }
    IconBtn(Icons.Filled.SkipNext, "Next station") { app.zap(1) }; IconBtn(Icons.Filled.Stop, "Stop") { app.stop() }
    IconBtn(if (app.player.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Mute", size = 20.dp) { app.player.mute() }
    val f = app.isFavourite(on); IconBtn(if (f) Icons.Filled.Star else Icons.Outlined.StarBorder, "Favorite", tint = if (f) C.accent else C.text, size = 20.dp) { app.favourite(on) }
}

/** What you hear, on the other pages. */
@Composable
fun RadioBar(app: App, modifier: Modifier) { val on = app.radioOn ?: return
    Row(modifier.padding(20.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF20C262B)).border(1.dp, C.line, RoundedCornerShape(16.dp)).padding(12.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(on.logo, on.name, Modifier.size(38.dp), fit = true, small = true); Spacer(Modifier.width(10.dp))
        Column(Modifier.widthIn(max = 220.dp)) { T(on.name, size = 13.sp, weight = FontWeight.SemiBold); T(status(app) ?: line(app, on).orEmpty(), size = 11.5.sp, color = C.muted) }
        Spacer(Modifier.width(8.dp)); Buttons(app, on)
    }
}
