package org.imdtv.iptvtv.data.vpn

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.imdtv.iptvtv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenVpnConfigTest {
    private fun why(text: String) = assertThrows(VpnException::class.java) { VpnFile.parse(text) }
    private fun told(text: String, find: (String) -> String = { "10.0.0.1" }) =
        (VpnFile.parse(text) as OpenVpnConfig).engineJson("u", "p", "/x", find).getValue("openvpn").jsonObject.getValue("profile").jsonPrimitive.content

    @Test fun theKindIsInTheFileNotInItsName() {
        assertTrue(VpnFile.parse(SAMPLE) is OpenVpnConfig); assertTrue(VpnFile.parse(VpnsTest.SAMPLE) is WireGuardConfig)
        assertEquals(R.string.vpn_bad_file, why("hello").resId); assertEquals(R.string.vpn_bad_file, why("").resId)
    }

    @Test fun onlyHowToConnectIsPassedOn() {
        val p = told(SAMPLE.replace("\n", "\r\n"))
        for (l in listOf("client", "dev tun", "remote 10.0.0.1 1194", "cipher AES-256-GCM", "verify-x509-name \"CN=nl server\" subject", "auth-user-pass", "<ca>\nCERT\n</ca>", "<tls-auth>\n# remark\nKEY\n</tls-auth>", "key-direction 1")) assertTrue("$l in\n$p", "\n$l\n" in "\n$p")
        for (l in listOf("up ", "down ", "script-security", "log", "user nobody", "ping-timer-rem", "register-dns", "setenv opt", "nl.example.com", "auth.txt", "route ")) assertFalse("$l in\n$p", "\n$l" in p)
        assertTrue("no certificate of its own: the login alone", "setenv CLIENT_CERT 0" in p)
    }

    @Test fun everyServerIsLookedUpAndOneIsEnough() {
        val f = SAMPLE.replace("remote nl.example.com 1194 ; Holland", "remote gone.example.com 1194 udp\nremote nl.example.com 443 tcp\n<connection>\nremote be.example.com 80 tcp\nup evil\n</connection>\n<connection>\nremote gone.example.com 80\n</connection>")
        val down = { h: String -> if ("gone" in h) throw VpnException("?", R.string.vpn_down) else if ("nl" in h) "10.0.0.2" else "2001:db8::1" }
        val p = told(f, down)
        assertEquals(listOf("remote 10.0.0.2 443 tcp", "remote 2001:db8::1 80 tcp"), p.lines().filter { it.startsWith("remote ") })
        assertEquals(1, Regex("<connection>").findAll(p).count()); assertFalse("evil" in p)
        assertEquals(R.string.vpn_down, assertThrows(VpnException::class.java) { told(SAMPLE) { throw VpnException("?", R.string.vpn_down) } }.resId)
    }

    @Test fun whatCantWorkSaysWhy() {
        fun with(line: String) = why("$SAMPLE\n$line")
        with("tls-crypt ta.key").let { assertEquals(R.string.vpn_ovpn_files, it.resId); assertEquals(listOf("ta.key"), it.args) }
        assertEquals(R.string.vpn_ovpn_files, why(SAMPLE.replace("<ca>\nCERT\n</ca>", "ca ca.crt")).resId)
        for (l in listOf("fragment 1300", "secret static.key", "socks-proxy 1.2.3.4", "scramble obfuscate x", "<connection>\nremote a 1\nfragment 1200\n</connection>")) assertEquals(l, R.string.vpn_ovpn_option, with(l).resId)
        assertEquals(listOf("dev tap"), why(SAMPLE.replace("dev tun", "dev tap0")).args)
        assertEquals(R.string.vpn_ovpn_locked, with("<cert>\nC\n</cert>\n<key>\n-----BEGIN ENCRYPTED PRIVATE KEY-----\n</key>").resId)
        for (f in listOf(SAMPLE.replace("remote nl.example.com 1194", ""), SAMPLE.replace("<ca>\nCERT\n</ca>", ""), SAMPLE + "\n<cert>\nC\n</cert>", "$SAMPLE\n<key>\nK", "remote")) assertEquals(f, R.string.vpn_bad_file, why(f).resId)
    }

    @Test fun aLoginInTheFileIsUsed() {
        val f = VpnFile.parse(SAMPLE.replace("auth-user-pass auth.txt", "<auth-user-pass>\nme\nmy word\n</auth-user-pass>")) as OpenVpnConfig
        assertEquals(listOf("me", "my word", true), listOf(f.user, f.pass, f.login))
        assertFalse(VpnFile.parse(SAMPLE.replace("auth-user-pass auth.txt", "")).login)
        assertEquals("the same on every device", VpnFile.parse(SAMPLE).id, VpnFile.parse(SAMPLE.replace("\n", "\r\n")).id)
    }

    companion object {
        const val SAMPLE = "# A provider's file\nclient\ndev tun\nproto udp\nremote nl.example.com 1194 ; Holland\nresolv-retry infinite\nnobind\nuser nobody\npersist-key\ncipher AES-256-GCM\n" +
            "verify-x509-name \"CN=nl server\" subject\nremote-cert-tls server\nauth-user-pass auth.txt\nscript-security 2\nup /etc/openvpn/update-resolv-conf\ndown /etc/openvpn/update-resolv-conf\n" +
            "ping-timer-rem\nregister-dns\nlog x.log\nsetenv opt block-outside-dns\nroute 10.0.0.0 255.0.0.0\nkey-direction 1\n<ca>\nCERT\n</ca>\n<tls-auth>\n# remark\nKEY\n</tls-auth>"
    }
}
