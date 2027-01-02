package org.imdtv.iptvtv.remote

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class RemoteServerTest {
    private val did = java.util.Collections.synchronizedList(ArrayList<String>())
    private val words = RemoteWords("Ghost \"TV\" <1>", "Back", "Menu", "Channel", "Volume", "Mute", "Type here", "Send", "Hold", "The TV isn't answering")
    private val server = RemoteServer(InetAddress.getLoopbackAddress(), "abcword", 0, RemoteKey.entries.toSet() - RemoteKey.FULL, words, object : Remoted {
        override fun press(k: RemoteKey): Boolean { did += k.name; return k != RemoteKey.MUTE }
        override fun type(text: String): Boolean { did += "type $text"; return true }
        override fun title() = "News at Ten"
    })
    private val http = OkHttpClient()
    private fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body!!.string() }
    private fun post(path: String, body: String) = http.newCall(Request.Builder().url(server.url + path).post(body.toRequestBody()).build()).execute().use { it.code to it.body!!.string() }
    @After fun close() = server.close()

    @Test fun thePageAndItsButtons() {
        val (code, page) = get(server.url); assertEquals(200, code)
        assertTrue("data-k=UP" in page); assertFalse("data-k=FULL" in page); assertTrue("Ghost &quot;TV&quot; &lt;1&gt;" in page); assertFalse("<1>" in page)
        assertEquals(200 to "News at Ten", post("/key", "UP")); assertEquals(409, post("/key", "MUTE").first); assertEquals(200, post("/type", "caf%C3%A9+x%0A").first)
        assertEquals(listOf("UP", "MUTE", "type café x"), did.toList())
        assertEquals(200 to "News at Ten", get(server.url + "/now"))
    }
    @Test fun nothingWithoutTheWord() {
        val root = server.url.substringBeforeLast('/')
        for (p in listOf("/", "/abcwor", "/abcword2", "/key", "/abcword/../now")) assertEquals(p, 404, get(root + p).first)
        assertEquals(400, post("/key", "FULL").first); assertEquals(400, post("/key", "POWER").first); assertTrue(did.isEmpty())
    }
}
