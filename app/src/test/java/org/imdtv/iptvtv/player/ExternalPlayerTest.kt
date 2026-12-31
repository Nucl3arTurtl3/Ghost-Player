package org.imdtv.iptvtv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExternalPlayerTest {
    @Test fun aShareOpensInAnotherAppWithItsNameEncoded() { // #292
        assertTrue(canOpenExternally("smb://nas/Media/a.mkv"))
        assertEquals("smb://nas/Media/Film%20%231%2050%25.mkv", externalLink("smb://nas/Media/Film #1 50%.mkv"))
        assertEquals("http://h/a%20b.mp4?t=1", externalLink("http://h/a%20b.mp4?t=1"))
        assertFalse(canOpenExternally("stremio:play/1"))
    }
}
