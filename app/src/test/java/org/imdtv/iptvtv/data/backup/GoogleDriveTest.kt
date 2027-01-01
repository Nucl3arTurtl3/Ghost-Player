package org.imdtv.iptvtv.data.backup

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

/** A made-up Google: one folder of files, and a sign-in that takes two tries. */
@RunWith(RobolectricTestRunner::class)
class GoogleDriveTest {
    private val server = MockWebServer()
    private val asked = ArrayList<Pair<String, String>>()
    private val files = LinkedHashMap<String, String>() // name → text; the id is "id-" + its place
    private var folders = 0
    private val signIn = ArrayDeque<MockResponse>()
    private var good = "a1" // the access token Drive takes
    private var renewal = body("""{"access_token":"a2","expires_in":3600}""")
    private var now = 1_000_000L
    private val day = LocalDate.of(2026, 12, 27)

    private fun body(s: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(s)
    private fun signedIn(scope: String = "https://www.googleapis.com/auth/drive.file") = body("""{"access_token":"a1","refresh_token":"r1","expires_in":3600,"scope":"$scope"}""")

    @Before fun serve() {
        signIn += listOf(body("""{"error":"authorization_pending"}""", 428), body("""{"error":"slow_down"}""", 403), signedIn())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!; val sent = request.body.readUtf8()
                synchronized(asked) { asked += url.encodedPath to sent }
                if (url.encodedPath == "/device/code") return body("""{"device_code":"d","user_code":"ABC-DEF","verification_url":"https://www.google.com/device","expires_in":1800,"interval":5}""")
                if (url.encodedPath == "/token") return if ("refresh_token=" in sent) renewal else signIn.removeFirst()
                if (url.encodedPath == "/revoke") return body("")
                if (request.getHeader("Authorization") != "Bearer $good") return body("""{"error":{"code":401,"message":"Invalid Credentials"}}""", 401)
                val q = url.queryParameter("q").orEmpty()
                return when {
                    url.encodedPath == "/drive/v3/about" -> body("""{"user":{"emailAddress":"sam@example.com"}}""")
                    request.method == "PATCH" -> { files[files.keys.elementAt(url.pathSegments.last().removePrefix("id-").toInt())] = sent; body("{}") }
                    request.method == "DELETE" -> { files.remove(files.keys.elementAt(url.pathSegments.last().removePrefix("id-").toInt())); body("", 204) }
                    url.encodedPath.startsWith("/upload/") -> { files[Regex("(iptv-backup|imd-sync)[^\"]*").find(sent)!!.value] = sent.substringAfterLast("\r\n\r\n").substringBefore("\r\n--"); body("{}") }
                    url.queryParameter("alt") == "media" -> files.values.elementAtOrNull(url.pathSegments.last().removePrefix("id-").toInt())?.let { body(it) } ?: body("""{"error":{"message":"File not found"}}""", 404)
                    request.method == "POST" -> { folders++; body("""{"id":"folder"}""") }
                    q.startsWith("name = ") -> body(if (folders == 0) """{"files":[]}""" else """{"files":[{"id":"folder","name":"Ghost Cable TV Backups"}]}""")
                    else -> body(files.keys.mapIndexed { i, n -> """{"id":"id-$i","name":"$n","size":"12","modifiedTime":"2026-12-27T10:00:00.000Z"}""" }.reversed().joinToString(",", """{"files":[""", "]}"))
                }
            }
        }
    }
    @After fun stop() = server.shutdown()

    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("drive", 0)
    private fun drive(): GoogleDrive { prefs.edit().putString("client", "id").putString("client_secret", "secret").commit(); return bare() }
    private fun bare() = GoogleDrive(OkHttpClient(), prefs, server.url("/"), server.url("/"), now = { now }, pause = { })

    @Test fun aSyncFileIsMadeReplacedAndRemoved() = runTest {
        val d = drive(); d.connect { }
        d.writeSync("imd-sync-1-master", "one", null)
        val f = d.syncFiles().single()
        assertEquals("imd-sync-1-master", f.name); assertEquals("one", d.readSync(f.id))
        d.writeSync(f.name, "two", f.id)
        assertEquals("two", d.readSync(d.syncFiles().single().id))
        d.deleteSync(f.id); assertEquals(0, d.syncFiles().size)
    }

    @Test fun signsInByCodeAndStaysSignedIn() = runTest {
        val d = drive()
        assertNull(d.account.value)
        var code = ""
        assertTrue(d.connect { code = it.code })
        assertEquals("ABC-DEF", code)
        assertEquals("sam@example.com", d.account.value)
        good = "a2" // a restart: the hour's token is gone, so it's asked for again
        assertEquals("sam@example.com", drive().account.value)
        assertEquals(0, drive().list().size)
    }

    @Test fun aRefusedCodeOrAnUntickedAccessIsNoSignIn() = runTest {
        signIn.clear(); signIn += body("""{"error":"access_denied"}""", 403)
        assertFalse(drive().connect { })
        signIn += signedIn("openid")
        assertFalse(drive().connect { })
        assertNull(drive().account.value)
    }

    @Test fun savesListsAndReadsBack() = runTest {
        val d = drive().also { it.connect { } }
        assertEquals("iptv-backup-2026-12-27.json", d.save("""{"a":"é"}""", day))
        assertEquals("iptv-backup-2026-12-27 (1).json", d.save("""{"b":2}""", day))
        assertEquals("one folder for both", 1, folders)
        val all = d.list()
        assertEquals(listOf("iptv-backup-2026-12-27 (1).json", "iptv-backup-2026-12-27.json"), all.map { it.name })
        assertEquals("gdrive", all[1].uri.scheme)
        assertEquals("""{"a":"é"}""", d.read(all[1].uri))
    }

    @Test fun aTokenThatRanOutIsRenewed() = runTest {
        val d = drive().also { it.connect { } }
        now += 3_600_000; good = "a2"
        d.list()
        good = "a3"; renewal = body("""{"access_token":"a3","expires_in":3600}""") // refused early
        d.list()
        assertEquals(2, asked.count { it.first == "/token" && "refresh_token=r1" in it.second })
    }

    @Test fun anEndedSignInSaysSo() = runTest {
        val d = drive().also { it.connect { } }
        now += 3_600_000; renewal = body("""{"error":"invalid_grant"}""", 400)
        try { d.save("{}", day); fail() } catch (e: BackupException) { assertEquals(org.imdtv.iptvtv.R.string.drive_expired, e.resId) }
        assertNull(d.account.value)
    }

    @Test fun aServerErrorKeepsTheSignIn() = runTest {
        val d = drive().also { it.connect { } }
        now += 3_600_000; renewal = body("", 503)
        try { d.list(); fail() } catch (e: DriveException) { assertEquals(503, e.code) }
        assertEquals("sam@example.com", d.account.value)
    }

    @Test fun theUsersOwnGoogleClientIsAskedForOnceAndCanBeForgotten() = runTest {
        prefs.edit().clear().commit()
        val d = bare()
        assertFalse(d.ready.value)
        d.client(" id ", "secret\n"); assertTrue(d.ready.value)
        d.connect { }
        assertTrue(asked.first { it.first == "/token" }.second.contains("client_id=id&client_secret=secret"))
        assertTrue(bare().ready.value)
        d.client("id", "secret"); assertEquals("sam@example.com", d.account.value) // the same one: still signed in
        d.client("other", "secret"); assertNull(d.account.value) // another: its sign-in isn't this one's
        d.client("", ""); assertFalse(d.ready.value); assertTrue(prefs.all.isEmpty())
    }

    @Test fun whatGoogleSaysIsWrongIsToldApart() {
        assertTrue(DriveException(401, "invalid_client").badClient)
        assertTrue(DriveException(403, "Google Drive API has not been used in project 1 before or it is disabled.").apiOff)
        assertFalse(DriveException(403, "The user's Drive storage quota has been exceeded.").apiOff)
    }

    @Test fun disconnectingSignsOutHereAndAtGoogle() = runTest {
        val d = drive().also { it.connect { } }
        d.disconnect()
        assertNull(d.account.value)
        assertEquals(setOf("client", "client_secret"), prefs.all.keys) // signing in again doesn't ask for them
        assertEquals("token=r1", asked.last { it.first == "/revoke" }.second)
    }
}
