package org.imdtv.iptvtv.data.vpn

import android.content.Context
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.net.LenientTls
import org.imdtv.iptvtv.player.TunnelSources
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The real engine and a real WireGuard server (wireguard/testpeer), both built for this computer: needs Go, else those tests are skipped. */
@RunWith(RobolectricTestRunner::class)
class VpnsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val http = OkHttpClient.Builder().sslSocketFactory(LenientTls.socketFactory, LenientTls.trustManager).hostnameVerifier(LenientTls.hostnames)
        .retryOnConnectionFailure(true).build()
    private val direct = MockWebServer().apply { repeat(20) { enqueue(MockResponse().setBody("seen")) } }
    private val vpns by lazy { Vpns(context, http, engine, openVpn) }

    @After fun stop() { vpns.list.value.forEach { vpns.remove(it.id) }; direct.shutdown() }

    private fun OkHttpClient.get(url: String) = newCall(Request.Builder().url(url).build()).execute().use { it.body!!.string() }
    private fun why(work: () -> Unit) = assertThrows(VpnException::class.java) { work() }.resId
    private fun engines() = vpns.programs().filter { runCatching { it.exitValue() }.isFailure }

    @Test fun withoutItsFileNothingGoesOut() {
        val url = direct.url("/").toString()
        assertEquals("seen", vpns.client("").get(url))
        assertEquals(R.string.vpn_missing, why { vpns.client("0011223344556677").get(url) })
        assertEquals(R.string.vpn_missing, why { vpns.proxyUrl("0011223344556677") })
        val none = Vpns(context, http, File("/no/such/program"))
        assertEquals(R.string.vpn_not_here, why { none.client(none.add(SAMPLE).id).get(url) })
        assertEquals("a server name that isn't found", R.string.vpn_down, Vpns(context, http, File("/bin/true")) { throw java.net.UnknownHostException(it) }.let { v -> why { v.client(v.add(SAMPLE).id).get(url) } })
        assertEquals("a program that doesn't work", R.string.vpn_down, Vpns(context, http, File("/bin/true")) { InetAddress.getLoopbackAddress() }.let { v -> why { v.client(v.add(SAMPLE).id).get(url) } })
        assertEquals("only the one without a VPN", 1, direct.requestCount)
    }

    @Test fun namesAndFilesAreKept() {
        val v = vpns.add(SAMPLE, "Home.conf")
        assertEquals("Home", v.name)
        assertEquals(listOf(v.copy(name = "vpn.example.com")), vpns.add(SAMPLE).let { Vpns(context, http, engine).list.value })
        vpns.remove(v.id); assertTrue(vpns.list.value.isEmpty())
    }

    @Test fun aPlaylistGoesThroughTheTunnelAndNowhereElse() {
        val id = vpns.add(peerFile()).id
        val c = vpns.client(id)
        assertTrue(c.get("http://tv.wg.test/playlist.m3u").startsWith("#EXTM3U"))
        assertTrue(c.get("http://10.13.13.1/").contains("through the tunnel"))
        assertTrue("https, and a certificate of its own", c.get("https://tv.wg.test/").contains("through the tunnel"))
        assertTrue("sent on to another server", c.get("http://tv.wg.test/elsewhere").contains("through the tunnel"))
        assertThrows(IOException::class.java) { c.get(direct.url("/").toString()) }
        assertThrows(IOException::class.java) { c.get("http://unknown.example/") }
        assertEquals("the box's own network isn't the tunnel's", 0, direct.requestCount)
        assertEquals("connected, to a server that leads nowhere else", VpnCheck(null, null), runBlocking { vpns.check(id) })

        // libmpv's way: FFmpeg asks the proxy with the password in its address.
        val (user, port) = Regex("http://(.*)@127.0.0.1:(\\d+)").matchEntire(vpns.proxyUrl(id))!!.destructured
        val viaProxy = OkHttpClient.Builder().proxy(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", port.toInt()))).build()
        fun ask(auth: String) = viaProxy.newCall(Request.Builder().url("http://tv.wg.test/").header("Proxy-Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString(auth.toByteArray())).build()).execute().use { it.code }
        assertEquals(200, ask(user)); assertEquals("another app on the device", 407, ask("tv:guess"))

        // The program ends (Android may stop it): the next request starts it again.
        engines().single().apply { destroyForcibly(); waitFor() }
        assertTrue(c.get("http://tv.wg.test/playlist.m3u").startsWith("#EXTM3U"))
        assertEquals(1, engines().size)
        vpns.remove(id)
        assertEquals("taken away: nothing goes out, also not on a connection left over", R.string.vpn_missing, why { c.newBuilder().build().get("http://tv.wg.test/playlist.m3u") })
    }

    /** Its program takes a moment to end, a second here: a connection left open to it carried one more request. */
    @Test fun takenAwayItIsGoneAtOnce() {
        val file = peerFile() // and the engine is built
        val slow = File(context.cacheDir, "slow").apply { writeText("#!/bin/sh\n(cat; sleep 1) | '${engine.path}'\n"); setExecutable(true) }
        val v = Vpns(context, http, slow)
        val id = v.add(file).id; val c = v.client(id)
        assertTrue(c.get("http://tv.wg.test/playlist.m3u").startsWith("#EXTM3U"))
        v.remove(id)
        assertEquals(R.string.vpn_missing, why { c.get("http://tv.wg.test/playlist.m3u") })
    }

    @Test fun thePlayerReadsThroughItAndLetsGoAtOnce() {
        val id = vpns.add(peerFile()).id
        val sources = TunnelSources(vpns.client(id), mapOf("User-Agent" to "UA"), null)
        val film = sources.createDataSource()
        assertEquals(FILM.size.toLong(), film.open(DataSpec(android.net.Uri.parse("http://tv.wg.test/movie/test.ts"))))
        val got = java.io.ByteArrayOutputStream(); val b = ByteArray(9000)
        while (true) { val n = film.read(b, 0, b.size); if (n == C.RESULT_END_OF_INPUT) break; got.write(b, 0, n) }
        film.close(); assertArrayEquals(FILM, got.toByteArray())

        val part = sources.createDataSource()
        assertEquals(FILM.size - 100_000L, part.open(DataSpec(android.net.Uri.parse("http://tv.wg.test/movie/test.ts"), 100_000, C.LENGTH_UNSET.toLong())))
        part.read(b, 0, 1); assertEquals(FILM[100_000], b[0]); part.close()

        // A live channel left while the player waits for its next bytes.
        val live = sources.createDataSource()
        live.open(DataSpec(android.net.Uri.parse("http://tv.wg.test/live/test.ts")))
        val reader = Thread { runCatching { while (live.read(b, 0, b.size) >= 0) Unit } }.apply { start() }
        Thread.sleep(1500)
        val t = System.nanoTime(); live.close(); reader.join(3000)
        assertTrue("took ${(System.nanoTime() - t) / 1_000_000} ms", !reader.isAlive)
    }

    @Test fun aVpnThatStopsStopsThePlaylist() {
        val peer = peer()
        val id = vpns.add(peer.second).id
        val c = vpns.client(id).newBuilder().readTimeout(4, TimeUnit.SECONDS).build()
        val r = c.newCall(Request.Builder().url("http://tv.wg.test/live/test.ts").build()).execute()
        val s = r.body!!.byteStream(); assertTrue(s.read() >= 0)
        peer.first.destroyForcibly()
        assertThrows(IOException::class.java) { while (s.read(ByteArray(9000)) >= 0) Unit }
        r.close()
        val url = direct.url("/").toString()
        assertTrue(why { c.get("http://10.13.13.1/") } in setOf(R.string.vpn_down, R.string.vpn_no_host))
        assertThrows(IOException::class.java) { c.get(url) }
        assertEquals(0, direct.requestCount)
    }

    @Test fun aServerThatDoesntAnswerIsSaidSo() {
        val id = vpns.add(peerFile().replace(Regex("Endpoint = .*"), "Endpoint = 127.0.0.1:${freePort()}")).id
        assertEquals(R.string.vpn_down, why { runBlocking { vpns.check(id) } })
    }

    /** The client stands in for the real one here (that is tried in wireguard/ovpn_test.go): what it is told, and what its answers turn into. */
    @Test fun anOpenVpnFileIsHandedOverWithItsLogin() {
        assumeTrue("Go isn't installed", built)
        val told = File(context.cacheDir, "told"); val says = File(context.cacheDir, "says")
        val client = File(context.cacheDir, "client").apply { writeText("#!/bin/bash\nread a b c; head -c $((a+b+c)) > '${told.path}'; cat '${says.path}'; cat > /dev/null\n"); setExecutable(true) }
        val v = Vpns(context, http, engine, client) { InetAddress.getByAddress(byteArrayOf(10, 1, 2, 3)) }
        val url = direct.url("/").toString()
        val vpn = v.add(OpenVpnConfigTest.SAMPLE, "Holland.ovpn")
        assertEquals(Vpn(vpn.id, "Holland", "nl.example.com", openVpn = true, login = true), vpn)
        says.writeText("FAIL AUTH_FAILED\n")
        assertEquals(R.string.vpn_need_login, why { v.client(vpn.id).get(url) })
        assertEquals(false, v.login(vpn.id, user = "viewer")); assertEquals(true, v.login(vpn.id, pass = "s3cret ü"))
        assertEquals(R.string.vpn_bad_login, why { v.client(vpn.id).get(url) })
        assertTrue(told.readText(), told.readText().endsWith("viewers3cret ü")); assertTrue("remote 10.1.2.3 1194" in told.readText())
        says.writeText("FAIL CERT_VERIFY_FAIL\n"); v.login(vpn.id, user = "other")
        assertEquals(R.string.vpn_refused, why { v.client(vpn.id).get(url) })
        v.add(OpenVpnConfigTest.SAMPLE); assertEquals("the same file again keeps its login", "other", v.user(vpn.id))
        v.remove(vpn.id); assertEquals(0, direct.requestCount)
    }

    /** Everything as on a TV, with a real OpenVPN server: needs root, openvpn and GHOST_OVPN (openvpn/build.sh host). */
    @Test fun aPlaylistGoesThroughOpenVpn() {
        assumeTrue(built && openVpn.canExecute() && File("/usr/sbin/openvpn").canExecute() && System.getProperty("user.name") == "root")
        val own = File(dir, "peer-openvpn").apply { mkdirs() }
        fun sh(s: String) = ProcessBuilder("bash", "-ec", s).directory(own).redirectErrorStream(true).start().let { p -> val t = p.inputStream.bufferedReader().readText(); check(p.waitFor() == 0) { t }; t }
        sh("""openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -keyout ca.key -out ca.crt -subj /CN=ca -days 2
            openssl req -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -keyout s.key -out s.csr -subj /CN=server
            printf 'keyUsage=digitalSignature\nextendedKeyUsage=serverAuth\n' > ext; openssl x509 -req -in s.csr -CA ca.crt -CAkey ca.key -CAcreateserial -extfile ext -days 2 -out s.crt
            printf '#!/bin/sh\n[ "${'$'}(tail -1 "${'$'}1")" = "s3cret" ]\n' > ok.sh; chmod 755 ok.sh""")
        val port = freePort()
        peers += ProcessBuilder("openvpn", "--dev", "gapp0", "--dev-type", "tun", "--topology", "subnet", "--server", "10.98.1.0", "255.255.255.0", "--local", "127.0.0.1", "--port", "$port", "--dh", "none",
            "--ca", "ca.crt", "--cert", "s.crt", "--key", "s.key", "--verify-client-cert", "none", "--script-security", "2", "--auth-user-pass-verify", "./ok.sh", "via-file", "--tmp-dir", own.path, "--log", "log").directory(own).start()
        val log = File(own, "log"); val until = System.nanoTime() + 10_000_000_000
        while (!(log.exists() && "Initialization Sequence Completed" in log.readText())) { check(System.nanoTime() < until) { log.readText() }; Thread.sleep(50) }
        MockWebServer().use { inside ->
            inside.start(InetAddress.getByName("10.98.1.1"), 0); inside.enqueue(MockResponse().setBody("inside")); inside.enqueue(MockResponse().setBody("again"))
            val file = "client\ndev tun\nproto udp\nremote 127.0.0.1 $port\nremote-cert-tls server\nauth-user-pass\nup /etc/openvpn/update-resolv-conf\n<ca>\n${File(own, "ca.crt").readText()}</ca>\n"
            val id = vpns.add(file, "", "viewer", "s3cret").id
            val url = "http://10.98.1.1:${inside.port}/"
            assertEquals("inside", vpns.client(id).get(url)); assertEquals("from the tunnel's address", "again", vpns.client(id).get(url))
            assertEquals(VpnCheck(null, null), runBlocking { vpns.check(id) })
            vpns.login(id, pass = "wrong"); assertEquals(R.string.vpn_bad_login, why { vpns.client(id).get(url) })
        }
    }

    companion object {
        private val openVpn = File(System.getenv("GHOST_OVPN") ?: "/none")
        private val dir = File("build/vpn-test").absoluteFile
        private val engine = File(dir, "ghost_wg")
        private val peers = ArrayList<Process>()
        private val FILM = java.util.Random(7).let { r -> ByteArray(188 * 6000).also(r::nextBytes) }
        const val SAMPLE = "[Interface]\nPrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\nAddress = 10.0.0.2/32\n[Peer]\nPublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\nAllowedIPs = 0.0.0.0/0\nEndpoint = vpn.example.com:51820\n"
        private val built by lazy {
            dir.mkdirs(); File(dir, "test.ts").writeBytes(FILM)
            val p = runCatching { ProcessBuilder("go", "build", "-o", dir.path, ".", "./testpeer").directory(File("../wireguard")).redirectErrorStream(true).redirectOutput(File(dir, "build.log")).start() }.getOrNull()
            (p != null).also { if (it) { check(p!!.waitFor() == 0) { File(dir, "build.log").readText() }; File(dir, "wireguard").renameTo(engine) } }
        }
        private fun freePort() = DatagramSocket(0).use { it.localPort }

        /** A WireGuard server of its own and the file it hands out. */
        private fun peer(): Pair<Process, String> {
            assumeTrue("Go isn't installed", built)
            val port = freePort(); val own = File(dir, "peer-$port").apply { mkdirs() }
            File(dir, "test.ts").copyTo(File(own, "test.ts"), overwrite = true)
            val p = ProcessBuilder(File(dir, "testpeer").path, "-dir", own.path, "-listen", "$port", "-web", "0", "-seconds", "4").redirectErrorStream(true).start().also { peers += it }
            val out = p.inputStream.bufferedReader(); val said = StringBuilder()
            while (true) { val l = out.readLine() ?: error("the peer ended: $said"); said.appendLine(l); if ("test peer on UDP" in l) break }
            Thread { runCatching { out.forEachLine { } } }.apply { isDaemon = true; start() }
            return p to File(own, "client.conf").readText()
        }
        private val shared by lazy { peer().second }
        private fun peerFile() = shared

        @BeforeClass @JvmStatic fun build() { built }
        @AfterClass @JvmStatic fun end() { peers.forEach { it.destroyForcibly() }; dir.listFiles()?.filter { it.name.startsWith("peer-") }?.forEach { it.deleteRecursively() } }
    }
}
