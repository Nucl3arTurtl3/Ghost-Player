package org.imdtv.iptvtv.data.repo

import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.EpgLinkEntity
import org.imdtv.iptvtv.data.db.EpgSourceEntity
import org.imdtv.iptvtv.data.db.ProgrammeEntity
import org.imdtv.iptvtv.data.db.inMemoryDb
import org.imdtv.iptvtv.data.db.insertTestProvider

@RunWith(RobolectricTestRunner::class)
class GuideRepositoryTest {
    private lateinit var db: AppDatabase
    private var p = 0L
    private val min = 60_000L

    @Before fun setUp() = runTest { db = inMemoryDb(); p = db.insertTestProvider() }
    @After fun tearDown() { db.close() }

    private suspend fun channel(remoteId: String, offset: Int? = null): ChannelEntity {
        db.channelDao().upsert(listOf(ChannelEntity(providerId = p, categoryId = null, remoteId = remoteId, name = remoteId,
            logo = null, number = null, tvgId = null, streamUrl = "http://h/$remoteId", epgOffsetMinutes = offset)))
        return db.channelDao().byProvider(p).single { it.remoteId == remoteId }
    }

    private suspend fun prog(source: Long, id: String, startMin: Long, stopMin: Long, title: String) =
        db.programmeDao().insertAll(listOf(ProgrammeEntity(sourceId = source, epgChannelKey = ProgrammeEntity.key(source, id),
            start = startMin * min, stop = stopMin * min, title = title, desc = null, episodeNum = null, icon = null)))

    @Test
    fun linkedChannelGetsProgrammesInWindowUnlinkedGetsNone() = runTest {
        val s = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "u", priority = 0))
        val a = channel("a")
        val b = channel("b")
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(a.id, s, "x", manual = false)))
        prog(s, "x", 0, 50, "Before")
        prog(s, "x", 50, 120, "Now")
        prog(s, "x", 120, 180, "Next")
        prog(s, "x", 300, 360, "Later")

        val rows = GuideRepository(db).programmes(listOf(a, b), from = 60 * min, to = 240 * min)

        assertEquals(listOf("Now", "Next"), rows[a.id]!!.map { it.title })
        assertEquals(emptyList<GuideProgramme>(), rows[b.id] ?: emptyList<GuideProgramme>())
    }

    @Test
    fun offsetShiftsProgrammeTimes() = runTest {
        val s = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "u", priority = 0, offsetMinutes = 30))
        val a = channel("a")          // uses source offset +30
        val b = channel("b", offset = -60) // own offset wins
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(a.id, s, "x", manual = false), EpgLinkEntity(b.id, s, "x", manual = false)))
        prog(s, "x", 600, 660, "Show")

        val rows = GuideRepository(db).programmes(listOf(a, b), from = 0, to = 2000 * min)

        assertEquals(630 * min, rows[a.id]!!.single().start)
        assertEquals(540 * min, rows[b.id]!!.single().start)
        assertEquals(600 * min, rows[b.id]!!.single().stop)
    }

    @Test
    fun anotherPlaylistsChannelUsesItsOwnGuide() = runTest { // Home's favourites, Multi-Watch: channels of several playlists in one list
        val other = db.insertTestProvider()
        val s = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "u", priority = 0))
        val s2 = db.epgDao().insertSource(EpgSourceEntity(providerId = other, url = "u2", priority = 0))
        val a = channel("a")
        db.channelDao().upsert(listOf(a.copy(id = 0, providerId = other, remoteId = "o")))
        val o = db.channelDao().byProvider(other).single()
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(a.id, s, "x", manual = false), EpgLinkEntity(o.id, s2, "y", manual = false)))
        prog(s, "x", 0, 60, "Mine")
        prog(s2, "y", 0, 60, "Theirs")

        val rows = GuideRepository(db).programmes(listOf(a, o), from = 0, to = 60 * min)

        assertEquals("Mine", rows[a.id]?.single()?.title)
        assertEquals("Theirs", rows[o.id]?.single()?.title)
    }

    /** Rows are taken from the table behind the cache's back: what still shows was kept in memory. */
    @Test
    fun guideStaysLoadedUntilItIsUpdated() = runTest {
        val s = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "u", priority = 0))
        val a = channel("a")
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(a.id, s, "x", manual = true)))
        prog(s, "x", 0, 60, "One"); prog(s, "x", 60, 120, "Two")
        val guide = GuideRepository(db)
        suspend fun titles(from: Long, to: Long) = guide.programmes(listOf(a), from * min, to * min)[a.id].orEmpty().map { it.title }
        assertEquals(listOf("One", "Two"), titles(0, 120))
        db.programmeDao().deleteAll()
        assertEquals(listOf("One", "Two"), titles(0, 120))
        assertEquals(listOf("Two"), titles(70, 110)) // a part of it
        // An update: the new generation, not what was kept.
        db.programmeDao().insertAll(listOf(ProgrammeEntity(sourceId = s, epgChannelKey = ProgrammeEntity.key(s, "x"), start = 0, stop = 120 * min, title = "New", desc = null, episodeNum = null, icon = null, gen = 1)))
        db.epgDao().setGenBlocking(s, 1, 5L)
        assertEquals(listOf("New"), titles(0, 120))
        // Clear guide data.
        org.imdtv.iptvtv.data.epg.clearGuide(db)
        assertEquals(emptyList<String>(), titles(0, 120))
    }

    @Test
    fun movingThroughTheGuideAddsToWhatIsKept() = runTest {
        val s = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "u", priority = 0))
        val a = channel("a")
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(a.id, s, "x", manual = false)))
        for (i in 0L until 48) prog(s, "x", i * 45, i * 45 + 45, "P$i") // not on the half-hours: some lie across every seam
        val guide = GuideRepository(db)
        for (from in listOf(600L, 630L, 780L, 570L, 300L, 1500L, 0L, 600L)) {
            val rows = guide.programmes(listOf(a), from * min, (from + 150) * min)[a.id]!!
            assertEquals((0L until 48).filter { it * 45 + 45 > from && it * 45 < from + 150 }.map { "P$it" }, rows.map { it.title })
        }
        val all = guide.programmes(listOf(a), 0, 2160 * min)[a.id]!!
        assertEquals(48, all.size)
    }

    @Test
    fun aFullCacheStillAnswersAndReadsOnlyWhatItLacks() = runTest {
        fun row(k: String, i: Long) = ProgrammeEntity(id = k.hashCode() * 100L + i, sourceId = 1, epgChannelKey = k, start = i * 10, stop = i * 10 + 10, title = "$k$i", desc = null, episodeNum = null, icon = null)
        val reads = ArrayList<List<String>>()
        val read: suspend (List<String>, Long, Long) -> List<ProgrammeEntity> = { keys, from, to -> reads += keys; keys.flatMap { k -> (0L until 5).map { row(k, it) } }.filter { it.stop > from && it.start < to } }
        val cache = GuideCache(maxRows = 12) // two channels of 5 (6 each)
        val three = listOf("a", "b", "c").associateWith { 0 }
        assertEquals(setOf(5), cache.window(three, 0, 50, read).values.map { it.size }.toSet())
        assertEquals(3, cache.window(three, 0, 50, read).size)
        assertEquals(2, reads.size); assertEquals(3, reads[0].size)
        assertEquals(1, reads[1].size) // the one that had to go
        cache.clear(); cache.window(three, 0, 50, read)
        assertEquals(3, reads.last().size)
    }
}
