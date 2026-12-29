package org.imdtv.iptvtv.player

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.DrmInitData
import androidx.media3.common.Format
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.drm.DrmSession
import androidx.media3.exoplayer.drm.DrmSessionEventListener
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.extractor.mp4.PsshAtomUtil
import org.imdtv.iptvtv.data.source.clearKeysJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ClearKeySessionsTest {
    @Test fun aManifestNamingOnlyWidevineIsAskedWithThePlaylistsKeyIds() {
        var asked: Format? = null
        val inner = object : DrmSessionManager {
            override fun setPlayer(looper: Looper, id: PlayerId) = Unit
            override fun acquireSession(e: DrmSessionEventListener.EventDispatcher?, f: Format): DrmSession? = null.also { asked = f }
            override fun getCryptoType(f: Format) = C.CRYPTO_TYPE_FRAMEWORK
        }
        val kid = "00112233-4455-6677-8899-aabbccddeeff"
        val m = ClearKeySessions(inner, clearKeysJson("${kid.replace("-", "")}:ffeeddccbbaa99887766554433221100"))
        m.acquireSession(null, Format.Builder().setDrmInitData(DrmInitData("cenc", DrmInitData.SchemeData(C.WIDEVINE_UUID, "video/mp4", byteArrayOf(1)))).build())
        val d = asked!!.drmInitData!!
        assertEquals("cenc", d.schemeType); assertEquals(1, d.schemeDataCount); assertEquals(C.CLEARKEY_UUID, d[0].uuid)
        assertEquals(listOf(kid), PsshAtomUtil.parsePsshAtom(d[0].data!!)!!.keyIds!!.map { it.toString() })
        m.acquireSession(null, Format.Builder().build()) // a clear track stays clear
        assertNull(asked!!.drmInitData)
    }

    @Test fun aManifestWithoutAKeyIdGetsThePlaylists() {
        val kid = "00112233-4455-6677-8899-aabbccddeeff"
        fun drm(protection: String) = ClearKeyManifest(clearKeysJson("${kid.replace("-", "")}:ffeeddccbbaa99887766554433221100")).parse(android.net.Uri.parse("http://h/a.mpd"),
            """<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" xmlns:cenc="urn:mpeg:cenc:2013" type="static" mediaPresentationDuration="PT60S"><Period id="0"><AdaptationSet contentType="video" mimeType="video/mp4">$protection
                <Representation id="1" bandwidth="1000" codecs="avc1.64001f"><BaseURL>v.mp4</BaseURL><SegmentBase indexRange="10-20"/></Representation></AdaptationSet></Period></MPD>""".byteInputStream())
            .getPeriod(0).adaptationSets[0].representations[0].format.drmInitData
        val d = drm("""<ContentProtection schemeIdUri="urn:mpeg:dash:mp4protection:2011" value="cenc"/>""")!!
        assertEquals("cenc", d.schemeType)
        assertEquals(listOf(kid), PsshAtomUtil.parsePsshAtom(d[0].data!!)!!.keyIds!!.map { it.toString() })
        val own = "11111111-2222-3333-4444-555555555555" // one it does name stays
        assertEquals(listOf(own), PsshAtomUtil.parsePsshAtom(drm("""<ContentProtection schemeIdUri="urn:mpeg:dash:mp4protection:2011" value="cenc" cenc:default_KID="$own"/>""")!![0].data!!)!!.keyIds!!.map { it.toString() })
        assertNull(drm("")) // a clear stream stays clear
    }

    @Test fun theLogNamesAStreamWithoutItsLogin() =
        assertEquals("clear", PlayerManager.tail("http://h/user/pass/clear?token=a/b|Cookie=c"))
}
