package org.imdtv.iptvtv.data

import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.repo.CatchUpHistory
import org.imdtv.iptvtv.data.repo.CatchUpLeft
import org.imdtv.iptvtv.data.repo.playable
import org.imdtv.iptvtv.data.repo.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CatchUpLeftTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun left(ch: Long, start: Long, pos: Long = 60_000) = CatchUpLeft(ch, "News", start = start, stop = start + 3_600_000, positionMs = pos, at = 1)
    private fun ch(id: Long, days: Int?) = ChannelEntity(id = id, providerId = 1, categoryId = null, remoteId = "$id", name = "c$id", logo = null, number = null, tvgId = null, streamUrl = "u", archiveDays = days)

    @Test fun newestFirstOncePerProgrammeAndGoneWhenWatched() {
        val l = emptyList<CatchUpLeft>().with(left(1, 10), false).with(left(1, 20), false).with(left(1, 10, 90_000), false)
        assertEquals(listOf(10L to 90_000L, 20L to 60_000L), l.map { it.start to it.positionMs })
        assertEquals(listOf(20L), l.with(left(1, 10), true).map { it.start })
        assertEquals(20, (1L..30L).fold(emptyList<CatchUpLeft>()) { a, i -> a.with(left(1, i), false) }.size)
    }

    @Test fun onlyWhatTheProviderStillKeeps() {
        val day = 86_400_000L
        val l = listOf(left(1, 9 * day), left(1, 2 * day), left(2, 9 * day), left(3, 9 * day))
        assertEquals(listOf(1L to 9 * day), l.playable(listOf(ch(1, 3), ch(2, null)), 10 * day).map { it.first.id to it.second.start })
    }

    @Test fun keptInItsFileAndADamagedOneStartsEmpty() {
        val f = java.io.File(tmp.root, "l.json")
        CatchUpHistory(f).save(left(1, 10), false)
        assertEquals(10L, CatchUpHistory(f).left.value.single().start)
        f.writeText("{broken")
        assertTrue(CatchUpHistory(f).left.value.isEmpty())
    }
}
