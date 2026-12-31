package org.imdtv.iptvtv.data.saved

import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.imdtv.iptvtv.data.backup.DriveException
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.settings.DriveSave
import org.imdtv.iptvtv.data.settings.WhenOld
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class TidyTest {
    private val day = 86_400_000L
    private var now = 100 * day
    private var s = AppSettings()
    private val rows = LinkedHashMap<String, Saved>()
    private val files = HashSet<String>()
    private val did = ArrayList<String>()
    private var signed = true; private var strong = true; private var watching = false; private var plays: String? = null
    private var fails: Exception? = null
    private var slow = 0L
    private var gone: String? = null
    private fun add(key: String, days: Int) { val f = "/$key.ts"; rows[key] = Saved(key, key, f, 100, now - days * day); files += f }

    private val work = object : TidyWork {
        override suspend fun list() = rows.values.sortedBy { it.at }
        override suspend fun toDrive(s: Saved, session: String?, keep: (String?) -> Unit, progress: (Int) -> Unit): String { did += "up ${s.key}"; fails?.let { throw it }; return "gdrive://${s.key}/9/n".also { files += it } }
        override suspend fun shrink(s: Saved, progress: (Int) -> Unit): String { did += "small ${s.key}"; delay(slow); fails?.let { throw it }; if (gone == s.key) rows.remove(s.key)
            return (if (s.inDrive) "gdrive://${s.key}small/5/n" else "/${s.key}.mp4").also { files += it } }
        override suspend fun moved(s: Saved, to: String): Boolean { val r = rows[s.key]?.takeIf { it.location == s.location } ?: return false; rows[s.key] = r.copy(location = to); return true }
        override suspend fun removeFile(location: String) { files -= location }
        override suspend fun delete(s: Saved) { did += "gone ${s.key}"; rows -= s.key; files -= s.location }
        override val canShrink get() = strong
        override val signedIn get() = signed
        override fun busy() = watching
        override fun playing() = plays
    }
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("tidy-test", Context.MODE_PRIVATE)
    private fun tidy() = Tidy(work, prefs, { s }, { now }, pollMs = 5)
    private fun run(t: Tidy = tidy()) = runBlocking { did.clear(); t.run() }

    @Test fun nothingHappensUntilChosen() { add("r1", 90); add("d1", 90); assertFalse(run()); assertEquals(emptyList<String>(), did); assertEquals(setOf("/r1.ts", "/d1.ts"), files) }

    @Test fun driveTakesWhatWasChosenAndTheOldFileGoesAfter() {
        add("r1", 1); add("d1", 0); s = s.copy(driveSave = DriveSave.RECORDINGS)
        assertFalse(run()); assertEquals(listOf("up r1"), did); assertEquals(setOf("gdrive://r1/9/n", "/d1.ts"), files)
        s = s.copy(driveSave = DriveSave.ALL); run(); assertEquals(listOf("up d1"), did); assertFalse("/d1.ts" in files)
        run(); assertEquals(emptyList<String>(), did)
    }

    @Test fun aFullDriveKeepsTheFilesHereAndSaysSo() {
        add("r1", 2); add("r2", 1); s = s.copy(driveSave = DriveSave.ALL); fails = DriveException(403, "The user's Drive storage quota has been exceeded.")
        val t = tidy(); assertTrue(run(t)); assertEquals(Tidy.Trouble.DRIVE_FULL, t.trouble.value); assertEquals(listOf("up r1"), did); assertEquals(setOf("/r1.ts", "/r2.ts"), files)
        fails = IOException("away"); assertTrue(run(t)); assertEquals(setOf("/r1.ts", "/r2.ts"), files)
        fails = null; assertFalse(run(t)); assertEquals(null, t.trouble.value); assertEquals(setOf("gdrive://r1/9/n", "gdrive://r2/9/n"), files)
    }

    @Test fun signedOutNothingIsLost() { add("r1", 2); s = s.copy(driveSave = DriveSave.ALL); signed = false; run(); assertEquals(setOf("/r1.ts"), files) }

    @Test fun aMonthOldIsMadeSmallerOnceAndThenGoesToDrive() {
        add("r1", 31); add("d1", 29); s = s.copy(whenOld = WhenOld.SHRINK, driveSave = DriveSave.RECORDINGS)
        run(); assertEquals(listOf("small r1", "up r1", ), did); assertEquals(setOf("gdrive://r1/9/n", "/d1.ts"), files)
        run(); assertEquals("small once only, in Google Drive too", emptyList<String>(), did)
        now += 3 * day; run(); assertEquals(listOf("small d1"), did); assertEquals(setOf("gdrive://r1/9/n", "/d1.mp4"), files)
    }

    @Test fun oneInDriveIsMadeSmallerThere() { add("r1", 1); s = s.copy(driveSave = DriveSave.ALL, whenOld = WhenOld.SHRINK); run(); now += 31 * day; run(); assertEquals(listOf("small r1"), did); assertEquals(setOf("gdrive://r1small/5/n"), files); run(); assertEquals(emptyList<String>(), did) }

    @Test fun whatCantBeMadeSmallerStaysAndIsNotTriedAgain() { add("r1", 40); s = s.copy(whenOld = WhenOld.SHRINK); fails = CantShrink("x"); assertFalse(run()); assertEquals(setOf("/r1.ts"), files); fails = null; run(); assertEquals(emptyList<String>(), did) }
    @Test fun aBrokenReadIsTriedAgain() { add("r1", 40); s = s.copy(whenOld = WhenOld.SHRINK); fails = IllegalStateException("codec"); assertTrue(run()); assertEquals(setOf("/r1.ts"), files); fails = null; assertFalse(run()); assertEquals(setOf("/r1.mp4"), files) }

    @Test fun watchingComesFirst() {
        add("r1", 40); s = s.copy(whenOld = WhenOld.SHRINK); watching = true; assertTrue(run()); assertEquals(emptyList<String>(), did)
        watching = false; slow = 5_000
        val from = System.nanoTime(); runBlocking { launch { delay(50); watching = true }; assertTrue(tidy().run()) }
        assertTrue("it stops at once", System.nanoTime() - from < 3_000_000_000); assertEquals(setOf("/r1.ts"), files)
        watching = false; slow = 0; assertFalse(run()); assertEquals(setOf("/r1.mp4"), files)
    }

    @Test fun deletedMeanwhileTheNewFileGoesToo() { add("r1", 40); s = s.copy(whenOld = WhenOld.SHRINK); gone = "r1"; run(); files -= "/r1.ts"; assertEquals(emptySet<String>(), files) }

    @Test fun deletingWaitsADayAndLeavesWhatIsKeptOrPlaying() {
        add("r1", 40); add("r2", 40); add("d1", 40); add("r3", 5); s = s.copy(whenOld = WhenOld.DELETE); val t = tidy(); t.chosen(); t.keep("r2", true); plays = "/d1.ts"
        assertTrue(run(t)); assertEquals(emptyList<String>(), did)
        now += day; assertTrue(run(t)); assertEquals(listOf("gone r1"), did)
        plays = null; assertFalse(run(tidy())); assertEquals(listOf("gone d1"), did); assertEquals(setOf("/r2.ts", "/r3.ts"), files)
        t.keep("r2", false); run(t); assertEquals(setOf("/r3.ts"), files)
    }

    @Test fun onlyAWholeAndSmallerFileTakesThePlace() {
        assertTrue(Shrinker.sound(1000, 500, 3_600_000, 3_590_000)); assertFalse("cut short", Shrinker.sound(1000, 400, 3_600_000, 3_000_000))
        assertFalse("not smaller", Shrinker.sound(1000, 950, 3_600_000, 3_600_000)); assertFalse(Shrinker.sound(1000, 0, 3_600_000, 3_600_000))
    }
}
