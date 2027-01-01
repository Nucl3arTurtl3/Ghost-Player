package org.imdtv.iptvtv.data

import org.imdtv.iptvtv.data.update.isNewer
import org.imdtv.iptvtv.data.update.apkFor
import org.imdtv.iptvtv.data.update.isOurApk
import org.imdtv.iptvtv.data.update.mainNotes
import org.imdtv.iptvtv.data.update.plainNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun versions() {
        assertTrue(isNewer("v0.2.0", "0.1.0"))
        assertTrue(isNewer("v0.10.0", "0.9.5"))
        assertTrue(isNewer("1.1", "1.0.9"))
        assertFalse(isNewer("v0.1.0", "0.1.0"))
        assertFalse(isNewer("v0.1", "0.1.0"))
        assertFalse(isNewer("v0.0.9", "0.1.0"))
        assertFalse(isNewer("v0.2.0-beta", "0.2.0"))
        assertTrue(isNewer("v1.3.0", "1.3.0-beta1"))
        assertFalse(isNewer("v1.2.1", "1.3.0-beta1"))
        assertFalse(isNewer("v1.3.0-beta1", "1.3.0-beta1"))
    }

    @Test fun findsTheApkWithOrWithoutItsVersion() {
        listOf("ghost-cable-tv.apk", "ghost-cable-tv-1.0.2.apk", "ghost-cable-tv-v1.10.0.apk").forEach { assertTrue(it, isOurApk(it)) }
        listOf("imd-tv.apk", "ghost-cable-tv-source.zip", "ghost-cable-tv-1.0.2.apk.zip", "x-ghost-cable-tv.apk").forEach { assertFalse(it, isOurApk(it)) }
    }

    @Test fun notes() {
        assertEquals("What's new\nBulk hide channels\nSee the site", plainNotes("## What's new\n**Bulk hide** channels\nSee [the site](https://x)"))
    }

    @Test fun theMainPoints() {
        val md = "\n- **Time Zone:** pick a [place](https://x) for the clock. Only this app changes\n- **Labels:** each has its own: 4K or HD. More\nText\n- plain\n- **Long** " + "word ".repeat(60)
        val m = mainNotes(md)
        assertEquals(listOf("Time Zone", "Labels", "Long"), m.map { it.first })
        assertEquals("Pick a place for the clock", m[0].second); assertEquals("Each has its own: 4K or HD", m[1].second)
        assertTrue(m[2].second.length <= 121 && m[2].second.endsWith("word…"))
        assertEquals(emptyList<Any>(), mainNotes("What's new\n- small fixes"))
    }

    /** What people see first after this update: whole short sentences. */
    @Test fun thisVersionsNotesAreShortFirst() {
        val log = java.io.File("../CHANGELOG.md").readText().substringAfter("\n## ").substringAfter('\n').substringBefore("\n## ")
        val m = mainNotes(log)
        assertTrue(m.isNotEmpty()); assertEquals(emptyList<Any>(), m.take(5).filter { it.second.endsWith("…") || it.second.isEmpty() })
    }

    @Test fun fullNotesAreNotCut() {
        val long = (1..100).joinToString("\n") { "- change $it" }
        assertEquals(long, plainNotes(long, max = Int.MAX_VALUE))
        assertTrue(plainNotes(long).endsWith("…"))
    }

    @Test fun eachDeviceGetsItsOwnFile() {
        val all = listOf("ghost-cable-tv-1.40.0.apk", "ghost-cable-tv-arm32.apk", "ghost-cable-tv-arm64.apk", "ghost-cable-tv.apk")
        assertEquals("ghost-cable-tv-arm64.apk", apkFor(all, listOf("arm64-v8a", "armeabi-v7a", "armeabi")))
        assertEquals("a Fire TV Stick", "ghost-cable-tv-arm32.apk", apkFor(all, listOf("armeabi-v7a", "armeabi")))
        assertEquals("an emulator", "ghost-cable-tv-1.40.0.apk", apkFor(all, listOf("x86_64", "arm64-v8a")))
        assertEquals("a release without them", "ghost-cable-tv.apk", apkFor(listOf("ghost-cable-tv.apk"), listOf("arm64-v8a")))
        assertEquals(null, apkFor(listOf("notes.txt"), listOf("arm64-v8a")))
        // What the versions before 1.40.0 pick: never a file for one kind of processor.
        assertEquals(listOf("ghost-cable-tv-1.40.0.apk", "ghost-cable-tv.apk"), all.filter(::isOurApk))
    }
}
