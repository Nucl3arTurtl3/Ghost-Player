package org.imdtv.iptvtv.data.vpn

import org.imdtv.iptvtv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WireGuardConfigTest {
    private val key = "A".repeat(43) + "="
    private val other = "B".repeat(42) + "A="
    private val file = "\uFEFF[Interface]\r\nPrivateKey = $key\r\nAddress = 10.2.0.2/32, fd00::2/128\r\nDNS = 10.2.0.1, home.lan\r\n\r\n[Peer]\r\n# DE#12\r\n" +
        "PublicKey = $other\r\nAllowedIPs = 0.0.0.0/0\r\nAllowedIPs = ::/0\r\nEndpoint = de.example.com:51820\r\n"

    @Test fun readsAFileAsProvidersGiveIt() {
        val c = WireGuardConfig.parse(file)
        assertEquals(key, c.privateKey); assertEquals("de.example.com", c.server)
        assertEquals(listOf("10.2.0.2/32", "fd00::2/128"), c.addresses)
        assertEquals("search domains aren't servers", listOf("10.2.0.1"), c.dns)
        assertEquals(listOf("0.0.0.0/0", "::/0"), c.peers.single().allowedIps)
        assertEquals("[2001:db8::1]:51820", Regex("\"endpoint\":\"(.*?)\"").find(c.engineJson { "2001:db8::1" }.toString())!!.groupValues[1])
    }

    @Test fun theSameKeysAreTheSameVpn() {
        val c = WireGuardConfig.parse(file)
        assertEquals(c.id, WireGuardConfig.parse(file.replace("\r", "").replace("DNS = 10.2.0.1", "DNS = 9.9.9.9")).id)
        assertNotEquals(c.id, WireGuardConfig.parse(file.replace(other, key)).id)
        assertEquals(16, c.id.length)
    }

    private fun refused(text: String) = assertThrows(VpnException::class.java) { WireGuardConfig.parse(text) }.resId

    @Test fun saysWhatIsWrong() {
        assertEquals(R.string.vpn_bad_file, refused(""))
        assertEquals(R.string.vpn_bad_file, refused("client\nremote vpn.example.com 1194")) // OpenVPN
        assertEquals(R.string.vpn_bad_file, refused(file.replace("Endpoint", "#")))
        assertEquals(R.string.vpn_bad_file, refused(file.replace(":51820", "")))
        assertEquals(R.string.vpn_bad_file, refused(file.replace("Address", "#")))
        assertEquals(R.string.vpn_bad_key, refused(file.replace(other, other.dropLast(3))))
        assertEquals(R.string.vpn_bad_amnezia, refused(file.replace("DNS", "Jc = 4\nDNS")))
    }
}
