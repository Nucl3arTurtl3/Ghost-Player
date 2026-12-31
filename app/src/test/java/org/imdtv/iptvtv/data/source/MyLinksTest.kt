package org.imdtv.iptvtv.data.source

import org.junit.Assert.*
import org.junit.Test

class MyLinksTest {
    private fun url(typed: String) = MyLinks.make(typed, "", "", "")?.url

    @Test fun whatCanBeOpened() {
        assertEquals("http://h/a.m3u8", url(" http://h/a.m3u8\n")); assertEquals("http://h.example/live/1.ts", url("h.example/live/1.ts")); assertEquals("rtsp://h:554/cam", url("rtsp://h:554/cam"))
        for (no in listOf("", "hello", "hello world", "http://", "http://a b/c", "javascript:alert(1)", "file:///data/x", "content://x/y", "http://h/a\nhttp://h/b")) assertNull(no, url(no))
    }

    @Test fun namedAfterItsAddressWithoutAName() {
        fun name(u: String, n: String = "") = MyLinks.make(u, n, "", "")!!.name
        assertEquals("My Cam", name("http://h/a", " My\nCam ")); assertEquals("Big Film", name("http://h/v/Big%20Film.mp4?x=1")); assertEquals("h.example", name("http://u:p@h.example/live/index.m3u8")); assertEquals("h.example", name("http://h.example/u/p/123.ts"))
    }

    @Test fun theirHeadersGoWithThem() {
        val l = MyLinks.make("http://h/a", "A", "VLC/3", "https://site/")!!
        assertEquals("http://h/a" to mapOf("User-Agent" to "VLC/3", "Referer" to "https://site/"), splitStreamHeaders(l.url))
        assertEquals("a link pasted with its own keeps them", mapOf("User-Agent" to "Own", "Referer" to "r"), splitStreamHeaders(MyLinks.make("http://h/a|User-Agent=Own", "A", "VLC/3", "r")!!.url).second)
    }

    @Test fun savedAndReadBack() {
        val a = MyLink("A, with a comma", "http://h/a|User-Agent=x"); val b = MyLink("B", "http://h/b.mp4")
        val back = MyLinks.read(MyLinks.write(listOf(a, b), "Mine; \"all\"")); assertEquals(listOf(a, b), back)
        assertEquals(listOf(MyLink("New", b.url), a), MyLinks.with(back, MyLink("New", b.url))); assertTrue(MyLinks.read("").isEmpty()); assertTrue(MyLinks.read(MyLinks.write(emptyList(), "x")).isEmpty())
    }

    @Test fun filmsStreamsAndWholePlaylists() {
        assertTrue(MyLinks.isVideo("http://h/a.mkv|Referer=x")); assertFalse(MyLinks.isVideo("http://h/a.m3u8")); assertFalse(MyLinks.isVideo("http://h/1"))
        assertTrue(MyLinks.isPlaylist("http://h/list.m3u?k=1")); assertTrue(MyLinks.isPlaylist("http://h/get.php?username=a&type=m3u_plus")); assertFalse(MyLinks.isPlaylist("http://h/a.m3u8?x=.m3u"))
    }
}
