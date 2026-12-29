package org.imdtv.iptvtv.data.epg

import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.EpgChannelEntity
import org.imdtv.iptvtv.data.db.EpgLinkEntity
import org.imdtv.iptvtv.data.db.EpgSourceEntity
import org.imdtv.iptvtv.data.db.NameRuleEntity
import org.imdtv.iptvtv.data.db.NameRuleType
import org.imdtv.iptvtv.data.db.inMemoryDb
import org.imdtv.iptvtv.data.db.insertTestProvider
import org.imdtv.iptvtv.data.settings.GuideKind

@RunWith(RobolectricTestRunner::class)
class EpgMatcherTest {
    private lateinit var db: AppDatabase
    private var p = 0L

    @Before fun setUp() = runTest {
        db = inMemoryDb()
        p = db.insertTestProvider()
        db.ruleDao().insertNameRules(BuiltinRule.entries.mapIndexed { i, r ->
            NameRuleEntity(providerId = p, order = i, enabled = true, type = NameRuleType.BUILTIN, pattern = r.name)
        })
    }

    @After fun tearDown() { db.close() }

    private suspend fun source(priority: Int, offset: Int = 0) =
        db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://e/$priority.xml", priority = priority, offsetMinutes = offset))

    private suspend fun xmltv(sourceId: Long, id: String, vararg names: String) =
        db.epgDao().insertChannels(names.map { EpgChannelEntity(sourceId, id, it, it.lowercase(), null) })

    private suspend fun channel(remoteId: String, name: String, tvgId: String? = null): Long {
        db.channelDao().upsert(listOf(ChannelEntity(providerId = p, categoryId = null, remoteId = remoteId, name = name,
            logo = null, number = null, tvgId = tvgId, streamUrl = "http://h/$remoteId")))
        return db.channelDao().byProvider(p).single { it.remoteId == remoteId }.id
    }

    private suspend fun link(channelId: Long) = db.epgDao().link(channelId)

    @Test
    fun manualWins() = runTest {
        val a = source(0)
        val b = source(1)
        xmltv(a, "bbc1.uk", "BBC One")
        xmltv(b, "other", "Other")
        val c = channel("1", "BBC One", tvgId = "bbc1.uk")
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(c, b, "other", manual = true)))

        EpgMatcher(db).rematch(p)

        assertEquals(EpgLinkEntity(c, b, "other", manual = true), link(c))
    }

    @Test
    fun tvgIdBeforeName() = runTest {
        val a = source(0)
        xmltv(a, "bbc1.uk", "Something Else")
        xmltv(a, "bbc1.alt", "BBC One")
        val c = channel("1", "BBC One", tvgId = "bbc1.uk")

        EpgMatcher(db).rematch(p)

        assertEquals(EpgLinkEntity(c, a, "bbc1.uk", manual = false), link(c))
    }

    @Test
    fun sourcePriority() = runTest {
        val low = source(1)
        val high = source(0)
        xmltv(low, "x", "X")
        xmltv(high, "x", "X")
        val c = channel("1", "Whatever", tvgId = "x")

        EpgMatcher(db).rematch(p)

        assertEquals(high, link(c)!!.sourceId)
    }

    @Test
    fun nameFallback() = runTest {
        val a = source(0)
        xmltv(a, "bbc2.uk", "BBC2", "BBC Two")
        val c = channel("1", "UK: BBC Two HD")

        val r = EpgMatcher(db).rematch(p)

        assertEquals(EpgLinkEntity(c, a, "bbc2.uk", manual = false), link(c))
        assertEquals(MatchResult(matched = 1, unmatched = 0), r)
    }

    @Test
    fun namePriorityAcrossSources() = runTest {
        val low = source(1)
        val high = source(0)
        xmltv(low, "low.id", "Film4")
        xmltv(high, "high.id", "Film4 HD")
        val c = channel("1", "UK - Film4")

        EpgMatcher(db).rematch(p)

        assertEquals("high.id", link(c)!!.xmltvId)
    }

    @Test
    fun plusOneGuideNotUsedForMainChannel() = runTest {
        val a = source(0)
        // +1 rows first, so insertion order would favour them.
        xmltv(a, "Channel4+1.uk", "Channel 4 +1")
        xmltv(a, "Channel4.uk", "Channel 4")
        xmltv(a, "E4+1.uk", "E4 +1")
        xmltv(a, "E4.uk", "E4")
        val main = channel("1", "UK: Channel 4 HD")
        val plus = channel("2", "UK: Channel 4 +1 HD")
        val e4 = channel("3", "UK: E4")
        val e4plus = channel("4", "E4 +1")

        EpgMatcher(db).rematch(p)

        assertEquals("Channel4.uk", link(main)!!.xmltvId)
        assertEquals("Channel4+1.uk", link(plus)!!.xmltvId)
        assertEquals("E4.uk", link(e4)!!.xmltvId)
        assertEquals("E4+1.uk", link(e4plus)!!.xmltvId)
    }

    @Test
    fun plusOneChannelFallsBackToMainGuide() = runTest {
        val a = source(0)
        xmltv(a, "Dave.uk", "Dave")
        val c = channel("1", "Dave +1")
        EpgMatcher(db).rematch(p)
        assertEquals("Dave.uk", link(c)!!.xmltvId)
    }

    @Test
    fun autoLinksRewrittenAndUnmatchedCounted() = runTest {
        val a = source(0)
        xmltv(a, "gone.id", "Gone")
        val c = channel("1", "Mystery", tvgId = "gone.id")
        val d = channel("2", "Nothing")
        EpgMatcher(db).rematch(p)
        assertEquals("gone.id", link(c)!!.xmltvId)

        db.epgDao().deleteChannels(a)
        val r = EpgMatcher(db).rematch(p)

        assertNull(link(c))
        assertNull(link(d))
        assertEquals(MatchResult(matched = 0, unmatched = 2), r)
    }

    @Test
    fun offsetResolution() = runTest {
        val src = EpgSourceEntity(id = 1, providerId = p, url = "u", priority = 0, offsetMinutes = -30)
        val ch = ChannelEntity(providerId = p, categoryId = null, remoteId = "1", name = "A", logo = null, number = null, tvgId = null, streamUrl = "u")
        assertEquals(60, effectiveOffsetMinutes(ch.copy(epgOffsetMinutes = 60), src))
        assertEquals(-30, effectiveOffsetMinutes(ch, src))
        assertEquals("a +1 channel, on top of the guide's own", 30, effectiveOffsetMinutes(ch.copy(epgShiftMinutes = 60), src))
        assertEquals("the user's own word wins", 15, effectiveOffsetMinutes(ch.copy(epgShiftMinutes = 60, epgOffsetMinutes = 15), src))
    }

    @Test fun modeDecidesWhichSourcesMatch() = runTest {
        val pl = source(0)
        val share = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://share/uk.xml.gz", priority = 0,
            origin = org.imdtv.iptvtv.data.db.ORIGIN_EPGSHARE))
        xmltv(pl, "a.uk", "A")
        xmltv(share, "a.uk", "A"); xmltv(share, "b.uk", "B")
        val a = channel("1", "A", tvgId = "a.uk"); val b = channel("2", "B", tvgId = "b.uk")
        val m = EpgMatcher(db)

        m.rematch(p, listOf(GuideKind.PLAYLIST))
        assertEquals(pl, link(a)!!.sourceId); assertNull(link(b))
        m.rematch(p, listOf(GuideKind.PLAYLIST, GuideKind.OPEN_SOURCE))
        assertEquals(pl, link(a)!!.sourceId); assertEquals(share, link(b)!!.sourceId)
        m.rematch(p, listOf(GuideKind.OPEN_SOURCE))
        assertEquals(share, link(a)!!.sourceId); assertEquals(share, link(b)!!.sourceId)
        m.rematch(p, listOf(GuideKind.OPEN_SOURCE, GuideKind.PLAYLIST))   // reverse: open-source first, playlist fills
        assertEquals(share, link(a)!!.sourceId); assertEquals(share, link(b)!!.sourceId)
    }

    @Test fun borrowedRecomputedOnRematch() = runTest {
        val s = source(0)
        xmltv(s, "sport.uk", "Sport Channel")  // donor links by tvg-id; the guide's name differs
        val plain = channel("1", "Sport", tvgId = "sport.uk"); val hevc = channel("2", "Sport hevc")
        val r = EpgMatcher(db).rematch(p)
        assertEquals("sport.uk", link(plain)!!.xmltvId); assertEquals("sport.uk", link(hevc)!!.xmltvId)
        assertEquals(1, r.borrowed); assertEquals(2, r.matched)

        db.epgDao().deleteChannels(s)
        EpgMatcher(db).rematch(p)
        assertNull(link(plain)); assertNull(link(hevc))
    }

    @Test fun borrowOffLeavesSiblingsUnlinked() = runTest {
        val s = source(0)
        xmltv(s, "sport.uk", "Sport Channel")  // donor links by tvg-id; the guide's name differs
        channel("1", "Sport", tvgId = "sport.uk"); val hevc = channel("2", "Sport hevc")
        EpgMatcher(db).rematch(p, borrow = false)
        assertNull(link(hevc))
    }

    @Test fun manualUseGuideFromSurvivesRematchAndBorrow() = runTest {
        val s = source(0)
        xmltv(s, "sport.uk", "Sport"); xmltv(s, "news.uk", "News")
        channel("1", "Sport"); val hevc = channel("2", "Sport hevc"); val news = channel("3", "News")
        EpgMatcher(db).rematch(p)
        val donor = link(news)!!
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(hevc, donor.sourceId, donor.xmltvId, manual = true)))
        repeat(2) { EpgMatcher(db).rematch(p, borrow = true) }
        assertEquals("news.uk", link(hevc)!!.xmltvId); assertEquals(true, link(hevc)!!.manual)
    }

    @Test fun useAutomaticGuideRematches() = runTest {
        val s = source(0)
        xmltv(s, "sport.uk", "Sport"); xmltv(s, "news.uk", "News")
        val sport = channel("1", "Sport")
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(sport, s, "news.uk", manual = true)))
        EpgMatcher(db).rematch(p)
        assertEquals("news.uk", link(sport)!!.xmltvId)
        db.epgDao().deleteLink(sport)
        EpgMatcher(db).rematch(p)
        assertEquals("sport.uk", link(sport)!!.xmltvId); assertEquals(false, link(sport)!!.manual)
    }

    /** Open-source files say "BBC Two HD" / "ITV1 HD"; providers say "UK: BBC 2 HEVC HD" / "UK: ITV 1 4K ◉". */
    @Test fun compactNamesMatch() = runTest {
        val s = source(0)
        xmltv(s, "BBC.Two.HD.uk", "BBC Two HD"); xmltv(s, "ITV1.HD.uk", "ITV1 HD"); xmltv(s, "Sky.Sports.10.uk", "Sky Sports 10")
        val bbc2 = channel("1", "UK: BBC 2 HEVC HD"); val itv = channel("2", "UK: ITV 1 4K ◉"); val ss1 = channel("3", "UK: Sky Sports 1 HD")
        EpgMatcher(db).rematch(p, borrow = false)
        assertEquals("BBC.Two.HD.uk", link(bbc2)!!.xmltvId); assertEquals("ITV1.HD.uk", link(itv)!!.xmltvId); assertNull(link(ss1))
    }

    /** #19: the playlist's "Sky Cinema Premier" finds the guide's "Sky Cinema Premiere"; a digit apart never does. */
    @Test fun oneLetterSpellingMatchesLast() = runTest {
        val s = source(0)
        xmltv(s, "SkyPremiere.uk", "Sky Cinema Premiere HD"); xmltv(s, "SkySports1.uk", "Sky Sports 1")
        val prem = channel("1", "UK: Sky Cinema Premier"); val ss2 = channel("2", "UK: Sky Sports 2")
        EpgMatcher(db).rematch(p, borrow = false)
        assertEquals("SkyPremiere.uk", link(prem)!!.xmltvId); assertNull(link(ss2))
    }

    private suspend fun programme(sourceId: Long, xmltvId: String, start: Long, stop: Long) =
        db.programmeDao().insertAll(listOf(org.imdtv.iptvtv.data.db.ProgrammeEntity(sourceId = sourceId,
            epgChannelKey = org.imdtv.iptvtv.data.db.ProgrammeEntity.key(sourceId, xmltvId), start = start, stop = stop,
            title = "t", desc = null, episodeNum = null, icon = null)))

    /** User 2026-11-11: "+ open-source" also fills a channel whose playlist guide has run out. */
    @Test fun runOutPlaylistGuideFilledFromOpenSource() = runTest {
        val now = 1_000_000_000L; val hour = 3_600_000L
        val pl = source(0)
        val share = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://share/uk.xml.gz", priority = 0,
            origin = org.imdtv.iptvtv.data.db.ORIGIN_EPGSHARE))
        xmltv(pl, "cc.uk", "Comedy Central"); xmltv(share, "ComedyCentral.uk", "Comedy Central")
        xmltv(pl, "e4.uk", "E4"); xmltv(share, "E4.uk", "E4")
        programme(pl, "cc.uk", now - 5 * hour, now - 4 * hour)            // ran out
        programme(share, "ComedyCentral.uk", now - hour, now + hour)
        programme(pl, "e4.uk", now - hour, now + hour)                    // still running: playlist stays first
        programme(share, "E4.uk", now - hour, now + hour)
        val cc = channel("1", "Comedy Central", tvgId = "cc.uk"); val e4 = channel("2", "E4", tvgId = "e4.uk")
        val m = EpgMatcher(db, now = { now })
        m.rematch(p, listOf(GuideKind.PLAYLIST, GuideKind.OPEN_SOURCE))
        assertEquals(share, link(cc)!!.sourceId); assertEquals(pl, link(e4)!!.sourceId)
        m.rematch(p, listOf(GuideKind.PLAYLIST))   // nothing to fill from: keep the playlist link
        assertEquals(pl, link(cc)!!.sourceId)
    }

    @Test
    fun countryWordOnlyDroppedOnTheChannelSide() = runTest {
        val a = source(0)
        xmltv(a, "cc.us", "Comedy Central US") // only the US feed in this guide
        xmltv(a, "dunya.uk", "Dunya News")
        val uk = channel("1", "UK: Comedy Central HD")
        val dunya = channel("2", "Dunya News UK")

        EpgMatcher(db).rematch(p)

        assertEquals(null, link(uk)) // unmatched beats another country's schedule
        assertEquals("dunya.uk", link(dunya)?.xmltvId) // the channel's own country word still falls away
    }

    @Test
    fun wantedKeepsOnlyChannelsAShownChannelCanUse() = runTest {
        channel("1", "UK: SKY SPORT ACTION")
        channel("2", "BBC One", tvgId = "bbc1.uk")
        val hidden = channel("3", "Comedy Central")
        db.channelDao().upsert(listOf(db.channelDao().byProvider(p).single { it.id == hidden }.copy(hidden = true)))
        val keep = EpgMatcher(db).wanted(p)(listOf("SkySp.Action.uk" to "SkySp Action", "bbc1.uk" to "BBC 1", "cc.uk" to "Comedy Central", "rai1.it" to "Rai 1")).ids
        assertEquals(setOf("SkySp.Action.uk", "bbc1.uk"), keep) // by alias, by tvg-id; not the hidden channel's, not one nobody has
    }

    /** UK1 lists "SkySp Golf" and "SkySp Golf HD": the same channel twice is no ambiguity (21 Dec: Sport On Now had no pictures). */
    @Test
    fun shortNameTakesTheFirstWhenOnlyTheQualityDiffers() = runTest {
        channel("1", "UK: SKY SPORT GOLF")
        val keep = EpgMatcher(db).wanted(p)(listOf("SkySp.Golf.HD.uk" to "SkySp Golf HD", "SkySp.Golf.uk" to "SkySp Golf", "SkySp.Action.uk" to "SkySp Action")).ids
        assertEquals(setOf("SkySp.Golf.HD.uk", "SkySp.Golf.uk"), keep) // both: only one of them may have programmes
    }

    /** UK1's "SkySp Racing" has no programmes, "SkySp Racing HD" has: the one on air wins, whatever the file's order. */
    @Test fun shortNameVariantOnAirWins() = runTest {
        val now = 1_000_000_000L; val hour = 3_600_000L
        val share = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://share/uk.xml.gz", priority = 0,
            origin = org.imdtv.iptvtv.data.db.ORIGIN_EPGSHARE))
        xmltv(share, "SkySp.Racing.uk", "SkySp Racing"); xmltv(share, "SkySp.Racing.HD.uk", "SkySp Racing HD")
        programme(share, "SkySp.Racing.HD.uk", now - hour, now + hour)
        val c = channel("1", "UK: SKY SPORT RACING")
        EpgMatcher(db, now = { now }).rematch(p, listOf(GuideKind.OPEN_SOURCE))
        assertEquals("SkySp.Racing.HD.uk", link(c)!!.xmltvId)
    }

    /** "SKY SPORT CKRECKT": the playlist's guide knows it by its tvg-id and names it properly; that name finds the pictures. */
    @Test
    fun aMisspeltChannelGetsItsFillByTheNameItsGuideHas() = runTest {
        val own = source(0)
        val open = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://open/uk.xml", priority = 1, origin = org.imdtv.iptvtv.data.db.ORIGIN_EPGSHARE))
        xmltv(own, "cricket.own", "Sky Sports Cricket"); xmltv(open, "Sky.Sports.Cricket.uk", "Sky Sports Cricket")
        val c = channel("1", "SKY SPORT CKRECKT", tvgId = "cricket.own")
        val m = EpgMatcher(db); m.rematch(p, listOf(GuideKind.PLAYLIST, GuideKind.OPEN_SOURCE))
        assertEquals(EpgLinkEntity(c, own, "cricket.own", manual = false, fillSourceId = open, fillXmltvId = "Sky.Sports.Cricket.uk"), link(c))
        assertEquals(setOf("Sky.Sports.Cricket.uk"), m.wanted(p)(listOf("Sky.Sports.Cricket.uk" to "Sky Sports Cricket", "rai1.it" to "Rai 1")).ids) // and the import keeps its programmes
    }

    @Test
    fun idsMatchWhateverTheirCase() = runTest {
        val a = source(0)
        xmltv(a, "ESPN.us", "Something"); xmltv(a, "x.us", "X"); xmltv(a, "X.us", "Big X")
        val c = channel("1", "Unlike", tvgId = "espn.US"); val d = channel("2", "Other", tvgId = "x.us"); val e = channel("3", "Third", tvgId = "X.us")
        EpgMatcher(db).rematch(p)
        assertEquals("ESPN.us", link(c)?.xmltvId)
        assertEquals("x.us", link(d)?.xmltvId); assertEquals("X.us", link(e)?.xmltvId) // as written comes first
        assertEquals(setOf("ESPN.us"), EpgMatcher(db).wanted(p)(listOf("ESPN.us" to "Something")).ids)
    }

    @Test
    fun missingChannelsAndTheirSuggestions() = runTest {
        val a = source(0)
        xmltv(a, "ok.uk", "Fine"); xmltv(a, "dead.uk", "Ended")
        val now = 1_000_000_000L
        db.programmeDao().insertAll(listOf(org.imdtv.iptvtv.data.db.ProgrammeEntity(sourceId = a, epgChannelKey = "$a|ok.uk", start = now - 10, stop = now + 1000, title = "t", desc = null, episodeNum = null, icon = null)))
        channel("1", "Fine", tvgId = "ok.uk"); channel("2", "Ended", tvgId = "dead.uk"); channel("3", "Discovery Sciense"); channel("4", "#### UK ####")
        val gone = channel("5", "Removed")
        db.epgDao().upsertLinks(listOf(EpgLinkEntity.noGuide(gone)))
        val m = EpgMatcher(db, now = { now })
        m.rematch(p)
        assertEquals(listOf("Ended", "Discovery Sciense"), m.missing(p).map { it.name })
        val w = m.wanted(p)(listOf("ok.uk" to "Fine", "ds.uk" to "Discovery Science Channel", "rai1.it" to "Rai 1"))
        assertEquals(setOf("ok.uk"), w.ids); assertEquals(setOf("ds.uk"), w.near)
        assertEquals(listOf("ok.uk", "dead.uk").toSet(), m.guideEntries(p).map { it.xmltvId }.toSet())
    }

    /** 1.3 dropped the titles of channels the match linked but the import's name filter missed (22 Dec: 118 of 150+). */
    @Test
    fun importKeepsWhatShownChannelsAreLinkedTo() = runTest {
        val own = source(0)
        val shown = channel("1", "Mystery Channel")
        val hidden = channel("2", "Other Thing")
        db.channelDao().upsert(listOf(db.channelDao().byProvider(p).single { it.id == hidden }.copy(hidden = true)))
        db.epgDao().upsertLinks(listOf(EpgLinkEntity(shown, own, "x.uk", manual = false), EpgLinkEntity(hidden, own, "y.uk", manual = false)))
        val keep = EpgMatcher(db).wanted(p)(listOf("x.uk" to "Totally Different", "y.uk" to "Also Different"))
        assertEquals(setOf("x.uk"), keep.ids) // the shown channel's link; not the hidden one's
    }
}
