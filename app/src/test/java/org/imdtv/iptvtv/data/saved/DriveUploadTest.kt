package org.imdtv.iptvtv.data.saved

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.imdtv.iptvtv.data.backup.DriveException
import org.imdtv.iptvtv.data.backup.GoogleDrive
import org.imdtv.iptvtv.data.security.Secrets
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import java.util.Random

/** A made-up Google that takes a file in pieces, and sends it back from any place. */
@RunWith(RobolectricTestRunner::class)
class DriveUploadTest {
    private val server = MockWebServer()
    private val video = ByteArray(9_500_000).also { Random(7).nextBytes(it) }
    private val got = okio.Buffer()
    private var starts = 0
    private var folder: String? = null
    private val ranges = ArrayList<String>()
    /** What goes wrong with a piece, once each: its number → how. */
    private val wrong = HashMap<Int, String>()
    private var pieces = 0
    private var tokens = 0
    private lateinit var drive: GoogleDrive

    private fun body(s: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(s)
    @Before fun serve() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!; val path = url.encodedPath
                if (path == "/token") { tokens++; return body("""{"access_token":"t$tokens","expires_in":3600}""") }
                if (path == "/session/1") return piece(request)
                if (request.getHeader("Authorization") != "Bearer t$tokens") return body("""{"error":{"message":"Invalid Credentials"}}""", 401)
                return when {
                    path == "/upload/drive/v3/files" -> { starts++; assertEquals("${video.size}", request.getHeader("X-Upload-Content-Length")); body("").setHeader("Location", server.url("/session/1").toString()) }
                    request.method == "POST" -> { folder = request.body.readUtf8(); body("""{"id":"dir"}""") }
                    url.queryParameter("alt") == "media" -> { val from = request.getHeader("Range")!!.removePrefix("bytes=").removeSuffix("-").toInt()
                        MockResponse().setResponseCode(if (from == 0) 200 else 206).setBody(okio.Buffer().write(video, from, video.size - from)) }
                    path == "/drive/v3/files/new" -> body("""{"size":"${got.size}"}""")
                    path == "/drive/v3/files/none" -> body("""{"error":{"message":"File not found"}}""", 404)
                    else -> body("""{"files":[]}""")
                }
            }
        }
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("drive-test", Context.MODE_PRIVATE)
        prefs.edit().putString("client", "id").putString("client_secret", "secret").putString("refresh", Secrets.encrypt("r1")).putString("user", "sam@example.com").commit()
        drive = GoogleDrive(OkHttpClient(), prefs, server.url("/"), server.url("/"), pause = {})
    }
    @After fun stop() = server.shutdown()

    private fun piece(r: RecordedRequest): MockResponse {
        val range = r.getHeader("Content-Range")!!; ranges += range
        val so = if (got.size == 0L) body("", 308) else body("", 308).setHeader("Range", "bytes=0-${got.size - 1}")
        if (range.startsWith("bytes */")) return if (got.size == video.size.toLong()) body("""{"id":"new"}""") else so
        val from = range.removePrefix("bytes ").substringBefore('-').toLong(); assertEquals("a piece in its place", got.size, from)
        when (wrong.remove(++pieces)) {
            "busy" -> return body("", 503)
            "half" -> { got.write(r.body, 1 shl 20); return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) } // took some, then the line dropped
            "lost" -> { got.write(r.body, r.body.size); return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) } // took it all, the answer never came
            "full" -> return body("""{"error":{"code":403,"message":"The user's Drive storage quota has been exceeded."}}""", 403)
            "gone" -> return body("", 410)
        }
        got.write(r.body, r.body.size)
        return if (got.size == video.size.toLong()) body("""{"id":"new"}""") else body("", 308).setHeader("Range", "bytes=0-${got.size - 1}")
    }

    private var session: String? = null
    private fun up() = runBlocking { val seen = ArrayList<Long>()
        drive.upload("Recordings", "One.ts", video.size.toLong(), session, { session = it }, { at, b -> val n = minOf(b.size, video.size - at.toInt()); System.arraycopy(video, at.toInt(), b, 0, n); n }) { seen += it }
            .also { assertEquals(seen.sorted(), seen) } }

    @Test fun aFileArrivesWholeWhateverHappensOnTheWay() {
        wrong += mapOf(1 to "busy", 2 to "half", 4 to "lost")
        assertEquals("new", up())
        assertArrayEquals(video, got.readByteArray()); assertEquals(1, starts); assertTrue("Recordings" in folder!!)
    }

    @Test fun theLastPiecesAnswerLostIsStillDone() { wrong[3] = "lost"; assertEquals("new", up()); assertArrayEquals(video, got.readByteArray()) }

    @Test fun afterARestartItGoesOnWhereItWas() {
        wrong[2] = "full"
        try { up(); fail() } catch (e: DriveException) { assertTrue(e.full) }
        assertEquals(4L shl 20, got.size); ranges.clear()
        assertEquals("new", up()); assertEquals("bytes */${video.size}", ranges.first()); assertEquals(1, starts); assertArrayEquals(video, got.readByteArray())
    }

    @Test fun aSessionThatRanOutStartsAgain() {
        wrong[2] = "gone"
        try { up(); fail() } catch (e: DriveException) { assertEquals(410, e.code) }
        assertNull(session); got.clear()
        assertEquals("new", up()); assertEquals(2, starts); assertArrayEquals(video, got.readByteArray())
    }

    @Test fun itPlaysFromAnyPlaceAndRenewsTheSignIn() {
        val at = Uri.parse(DriveFile("new", video.size.toLong(), "One & two/3.ts").toString()); val s = DriveDataSource(drive)
        assertEquals("One & two/3.ts", DriveFile.of("$at")!!.name)
        fun read(from: Long): ByteArray { assertEquals(video.size - from, s.open(DataSpec(at, from, C.LENGTH_UNSET.toLong()))); val out = okio.Buffer(); val b = ByteArray(65536)
            while (true) { val n = s.read(b, 0, b.size); if (n < 0) break; out.write(b, 0, n) }; s.close(); return out.readByteArray() }
        assertArrayEquals(video, read(0))
        tokens++ // the one it has is refused from now on
        assertArrayEquals(video.copyOfRange(9_000_000, video.size), read(9_000_000))
        assertEquals(0, read(video.size.toLong()).size)
        try { s.open(DataSpec(at, video.size + 1L, C.LENGTH_UNSET.toLong())); fail() } catch (_: IOException) {}
        runBlocking { assertNull(drive.sizeOf("none")) }
    }

    @Test fun onlyWholeLocationsAreDriveFiles() { assertNull(DriveFile.of("/data/One.ts")); assertNull(DriveFile.of("gdrive://x")); assertNull(DriveFile.of(null)) }
}
