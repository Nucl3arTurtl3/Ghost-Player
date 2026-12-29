package org.imdtv.iptvtv.data.repo

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.CustomGroupEntity
import org.imdtv.iptvtv.data.db.FavouriteEntity
import org.imdtv.iptvtv.data.db.inMemoryDb
import org.imdtv.iptvtv.data.db.insertTestProvider
import org.imdtv.iptvtv.data.model.Kind

@RunWith(RobolectricTestRunner::class)
class RailRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: RailRepository

    @Before fun setUp() { db = inMemoryDb(); repo = RailRepository(db) }
    @After fun tearDown() { db.close() }

    private suspend fun cat(p: Long, r: String, order: Int, hidden: Boolean = false): Long {
        db.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = r, name = r, sortOrder = order, hidden = hidden)))
        return db.categoryDao().byRemoteIds(p, Kind.LIVE).single { it.remoteId == r }.id
    }

    private suspend fun ch(p: Long, cat: Long, r: String, hidden: Boolean = false): ChannelEntity {
        db.channelDao().upsert(listOf(ChannelEntity(providerId = p, categoryId = cat, remoteId = r, name = r, logo = null,
            number = null, tvgId = null, streamUrl = "http://s/$r", hidden = hidden)))
        return db.channelDao().byProvider(p).single { it.remoteId == r }
    }

    private suspend fun fav(p: Long, c: ChannelEntity, at: Long) = db.favouriteDao().add(FavouriteEntity(p, Kind.LIVE, c.id, at))

    @Test
    fun railOrder() = runTest {
        val p = db.insertTestProvider()
        val c1 = cat(p, "c1", 0)
        val c2 = cat(p, "c2", 1, hidden = true)
        val a = ch(p, c1, "a")
        ch(p, c2, "b")
        fav(p, a, 1)
        val g = db.customGroupDao().create(p, "Mine")
        db.customGroupDao().addChannel(g, a.id)

        val rail = repo.rail(p).first()

        assertEquals(listOf("fav", "g$g", "c$c1"), rail.map { it.entry.key })
        assertEquals(listOf(1, 1, 1), rail.map { it.count })
    }

    /** Reddit, 25 Dec: with Favourites per Playlist on, another playlist's Favourites showed only after switching to it. */
    @Test
    fun otherPlaylistsListTheirOwnFavourites() = runTest {
        val a = db.insertTestProvider(); val b = db.insertTestProvider()
        fav(a, ch(a, cat(a, "a1", 0), "x"), 1)
        val c = cat(b, "b1", 0); fav(b, ch(b, c, "y"), 1); ch(b, c, "z")
        suspend fun ids(title: String?) = otherPlaylists(db, kotlinx.coroutines.flow.flowOf(a), kotlinx.coroutines.flow.flowOf(Kind.LIVE), favourites = kotlinx.coroutines.flow.flowOf(title))
            .first().single().categories.map { it.first.id to it.second }
        assertEquals(listOf(favouritesId(b) to 1, c to 2), ids("Favourites"))
        assertEquals(listOf(c to 2), ids(null))
        assertEquals(listOf("fav", "c$c"), listOf(railKeyOf(favouritesId(b)), railKeyOf(c)))
    }

    /** #252 */
    @Test
    fun allChannelsAreThoseOfTheShownCategoriesInOrder() = runTest {
        val p = db.insertTestProvider()
        val c2 = cat(p, "z", 0); val c1 = cat(p, "a", 1); val gone = cat(p, "g", 2, hidden = true)
        ch(p, c1, "3"); ch(p, c2, "2"); ch(p, c2, "1"); ch(p, c2, "h", hidden = true); ch(p, gone, "x")
        assertEquals(3, repo.rail(p, all = true).first().single { it.entry == RailEntry.All }.count)
        assertEquals(listOf("1", "2", "3"), repo.channels(p, RailEntry.All).first().map { it.name })
    }

    @Test
    fun sortByNumberGoesByTheNumbersShown() {
        fun c(id: Long, n: Int?, custom: Int?) = ChannelEntity(id = id, providerId = 1, categoryId = 1, remoteId = "$id", name = "$id", logo = null, number = n, customNumber = custom, tvgId = null, streamUrl = "")
        val l = listOf(c(1, 5, null), c(2, 9, 1), c(3, null, null), c(4, 3, null))
        assertEquals(listOf(2L, 4L, 1L, 3L), ChannelSort.sorted(l, org.imdtv.iptvtv.data.db.SortBy.NUMBER, emptyList()).map { it.id })
    }

    @Test
    fun globalGroupsShowOtherPlaylistsGroupsWithTheirChannels() = runTest {
        val p1 = db.insertTestProvider("one")
        val p2 = db.insertTestProvider("two")
        val a = ch(p1, cat(p1, "c1", 0), "a")
        val b = ch(p2, cat(p2, "c2", 0), "b")
        val g = db.customGroupDao().create(p2, "Mixed")
        db.customGroupDao().addChannel(g, a.id)
        db.customGroupDao().addChannel(g, b.id)

        assertEquals(false, repo.rail(p1).first().any { it.entry.key == "g$g" })
        val item = repo.rail(p1, globalGroups = true).first().single { it.entry.key == "g$g" }
        assertEquals(2, item.count)
        assertEquals(listOf("a", "b"), repo.channels(p1, item.entry).first().map { it.remoteId }.sorted())
    }

    @Test
    fun placementOrdersRail() = runTest {
        val p = db.insertTestProvider()
        val cp = cat(p, "P", 0)
        val a = ch(p, cp, "a")
        fav(p, a, 1)
        val gA = db.customGroupDao().create(p, "A")
        val gB = db.customGroupDao().create(p, "B")
        val gC = db.customGroupDao().create(p, "C")
        listOf(gA, gB, gC).forEach { db.customGroupDao().addChannel(it, a.id) }
        db.customGroupDao().setPlacement(gA, org.imdtv.iptvtv.data.db.GroupPlacement.TOP)
        db.customGroupDao().setPlacement(gC, org.imdtv.iptvtv.data.db.GroupPlacement.BOTTOM)

        assertEquals(listOf("g$gA", "fav", "g$gB", "c$cp", "g$gC"), repo.rail(p).first().map { it.entry.key })
    }

    @Test
    fun emptyEntriesOmitted() = runTest {
        val p = db.insertTestProvider()
        val c1 = cat(p, "c1", 0)
        cat(p, "empty", 1)
        ch(p, c1, "a")
        db.customGroupDao().create(p, "Nothing yet")

        assertEquals(listOf("c$c1"), repo.rail(p).first().map { it.entry.key })
    }

    @Test
    fun customGroupKeepsInsertionOrder() = runTest {
        val p = db.insertTestProvider()
        val c1 = cat(p, "c1", 0)
        val (x, y, z) = listOf(ch(p, c1, "x"), ch(p, c1, "y"), ch(p, c1, "z"))
        val g = db.customGroupDao().create(p, "Mine")
        listOf(z, x, y).forEach { db.customGroupDao().addChannel(g, it.id) }
        db.customGroupDao().addChannel(g, z.id) // already in: stays where it was

        val entry = repo.rail(p).first().first { it.entry.key == "g$g" }.entry
        assertEquals(listOf("z", "x", "y"), repo.channels(p, entry).first().map { it.remoteId })
        assertEquals(listOf(g), db.customGroupDao().groupsOf(x.id))
    }

    @Test
    fun hiddenChannelExcludedFromFavourites() = runTest {
        val p = db.insertTestProvider()
        val c1 = cat(p, "c1", 0)
        val a = ch(p, c1, "a")
        val b = ch(p, c1, "b", hidden = true)
        val c = ch(p, c1, "c")
        fav(p, a, 1); fav(p, b, 2); fav(p, c, 3)

        assertEquals(listOf("c", "a"), repo.channels(p, RailEntry.Favourites).first().map { it.remoteId })
        assertEquals(2, repo.rail(p).first().first { it.entry == RailEntry.Favourites }.count)
    }

    @Test
    fun deletingChannelRemovesItFromGroups() = runTest {
        val p = db.insertTestProvider()
        val c1 = cat(p, "c1", 0)
        val a = ch(p, c1, "a")
        val g = db.customGroupDao().create(p, "Mine")
        db.customGroupDao().addChannel(g, a.id)

        db.channelDao().deleteMissing(p, emptyList())

        assertEquals(emptyList<Long>(), db.customGroupDao().groupsOf(a.id))
        assertEquals(emptyList<String>(), repo.rail(p).first().map { it.entry.key })
    }

    @Test
    fun railShowsRecentAfterFavourites() = runTest {
        val p = db.insertTestProvider()
        val c1 = cat(p, "c1", 0)
        val a = ch(p, c1, "a")
        fav(p, a, 1)
        db.recentDao().record(p, a.id, 5)

        assertEquals(listOf("fav", "recent", "c$c1"), repo.rail(p).first().map { it.entry.key })
        assertEquals(listOf("a"), repo.channels(p, RailEntry.Recent).first().map { it.remoteId })
    }

    @Test fun catchUpListsChannelsWithAnArchiveInShownCategories() = runTest { // #75
        val p = db.insertTestProvider()
        val shown = cat(p, "a", 0); val hidden = cat(p, "b", 1, hidden = true)
        db.channelDao().upsert(listOf(ch(p, shown, "x").copy(archiveDays = 3), ch(p, hidden, "y").copy(archiveDays = 3)))
        ch(p, shown, "z")
        assertEquals(1, repo.rail(p).first().single { it.entry == RailEntry.CatchUp }.count)
        assertEquals(listOf("x"), repo.channels(p, RailEntry.CatchUp).first().map { it.name })
    }

    @Test fun autoGuideUsesTheGuideAndLeavesOutHiddenAndLocked() = runTest {
        val p = db.insertTestProvider()
        val c1 = cat(p, "Mixed", 0); val locked = cat(p, "Sports locked", 1); db.categoryDao().setParentalLock(locked, true)
        val a = ch(p, c1, "Alpha"); val b = ch(p, c1, "Beta Sports"); ch(p, c1, "Gamma Sports", hidden = true); ch(p, locked, "Delta Sports")
        val s = db.epgDao().insertSource(org.imdtv.iptvtv.data.db.EpgSourceEntity(providerId = p, url = "u", priority = 0))
        db.epgDao().insertChannels(listOf(org.imdtv.iptvtv.data.db.EpgChannelEntity(s, "a", "A", "a", null, genre = "SPORTS")))
        db.epgDao().upsertLinks(listOf(org.imdtv.iptvtv.data.db.EpgLinkEntity(channelId = a.id, sourceId = s, xmltvId = "a", manual = false)))
        val item = repo.autoGuide(p, "").first().single()
        assertEquals("genre:SPORTS", item.entry.key); assertEquals(2, item.count)
        assertEquals(setOf(a.id, b.id), repo.channels(p, item.entry).first().map { it.id }.toSet())
    }
}
