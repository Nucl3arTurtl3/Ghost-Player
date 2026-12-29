package org.imdtv.iptvtv.ui.radio

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.ui.live.LiveViewModel

/** One of Radio's lists. */
internal data class StationGroup(val key: String, /** null = [ALL] or [FAVOURITES]. */ val name: String?, val stations: List<ChannelEntity>)

internal const val ALL = "all"
internal const val FAVOURITES = "fav"

/** Everything (the favourites first), the favourites, then each category that has stations. */
internal fun stationGroups(stations: List<ChannelEntity>, favourites: List<Long>, categories: List<CategoryEntity>): List<StationGroup> {
    if (stations.isEmpty()) return emptyList()
    val at = favourites.withIndex().associate { (i, id) -> id to i }
    val favs = stations.filter { it.id in at }.sortedBy { at[it.id] }
    val by = stations.groupBy { it.categoryId }
    return buildList {
        add(StationGroup(ALL, null, favs + stations.filter { it.id !in at }))
        if (favs.isNotEmpty()) add(StationGroup(FAVOURITES, null, favs))
        categories.forEach { c -> by[c.id]?.let { add(StationGroup("c${c.id}", c.name, it)) } }
    }
}

@Composable
internal fun rememberStationGroups(live: LiveViewModel): List<StationGroup> {
    val stations by live.stations.collectAsState()
    val cats by live.stationGroups.collectAsState()
    val favs by live.favouriteChannels.collectAsState()
    return remember(stations, cats, favs) { stationGroups(stations, favs.map { it.id }, cats) }
}

@Composable
internal fun StationGroup.title() = when (key) { ALL -> stringResource(R.string.radio_all); FAVOURITES -> stringResource(R.string.live_rail_favourites); else -> name.orEmpty() }

/** Its logo; without one a radio, not a channel number. */
@Composable
internal fun StationLogo(ch: ChannelEntity, source: List<org.imdtv.iptvtv.data.settings.LogoKind>, modifier: Modifier) = org.imdtv.iptvtv.ui.ChannelLogo(ch, source, modifier) { RadioSign() }

@Composable
internal fun RadioSign() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Image(painterResource(R.drawable.ic_tab_radio), null, colorFilter = ColorFilter.tint(Color(0xCCFFFFFF)), modifier = Modifier.fillMaxSize(.72f)) }

/** What the guide has on each of [list] now; the old answer stays until the new one is there. */
@Composable
internal fun onAir(live: LiveViewModel, list: List<ChannelEntity>): State<Map<Long, GuideProgramme>> {
    val now by live.now.collectAsState()
    val air = remember { mutableStateOf<Map<Long, GuideProgramme>>(emptyMap()) }
    LaunchedEffect(list, now) { air.value = live.onAir(list) }
    return air
}

/** The station on the radio: its name, and what there is to say about it now. */
internal class OnRadio(val ch: ChannelEntity, val name: String, val playing: Boolean, val song: String?, val show: GuideProgramme?, val error: String?) {
    /** One line under the name. */
    val line: String? get() = error ?: song ?: show?.title
}

@Composable
internal fun onRadio(live: LiveViewModel): OnRadio? {
    val ch by live.station.collectAsState()
    val paused by live.radioPaused.collectAsState()
    val song by live.song.collectAsState()
    val error by live.stationError.collectAsState()
    val strip by live.strip.collectAsState()
    val list = remember(ch?.id) { listOfNotNull(ch) }
    val air by onAir(live, list)
    return ch?.let { OnRadio(it, it.displayName(strip), playing = paused == null, song, air[it.id], error) }
}
