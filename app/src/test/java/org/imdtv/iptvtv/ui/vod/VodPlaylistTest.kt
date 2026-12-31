package org.imdtv.iptvtv.ui.vod

import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.StreamFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class VodPlaylistTest {
    private fun p(id: Long, off: String = "", enabled: Boolean = true) = ProviderEntity(id = id, name = "$id", type = ProviderType.M3U, url = "http://e/$id", username = null, password = null,
        userAgent = null, streamFormat = StreamFormat.TS, epgOverrideUrls = emptyList(), lastSync = null, contentOff = off, enabled = enabled)
    private fun pick(active: ProviderEntity, others: List<ProviderEntity>, vararg filled: Long) = vodPlaylist(active, listOf(active) + others, Kind.MOVIE, filled.toList())?.id

    @Test fun theOneInUseWhenItHasFilms() = assertEquals(1L, pick(p(1), listOf(p(2)), 1, 2))
    @Test fun aTvListWithoutFilmsGivesWay() = assertEquals(2L, pick(p(1), listOf(p(3, enabled = false), p(2)), 2, 3))
    @Test fun switchedOffGivesWay() = assertEquals(2L, pick(p(1, off = "MOVIE"), listOf(p(2)), 1, 2))
    @Test fun nothingLoadedYetStays() = assertEquals(1L, pick(p(1), listOf(p(2))))
}
