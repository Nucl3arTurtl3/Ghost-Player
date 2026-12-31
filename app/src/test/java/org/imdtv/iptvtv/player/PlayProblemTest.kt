package org.imdtv.iptvtv.player

import android.content.Context
import androidx.media3.common.PlaybackException
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayProblemTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun refused(status: Int) = PlaybackException("x", RefusedException(status), PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)

    @Test fun eachErrorIsSaidInPlainWords() {
        val by = mapOf(458 to PlayProblem.TOO_MANY, 429 to PlayProblem.TOO_MANY, 401 to PlayProblem.REFUSED, 403 to PlayProblem.REFUSED, 400 to PlayProblem.REFUSED,
            404 to PlayProblem.GONE, 410 to PlayProblem.GONE, 500 to PlayProblem.SERVER, 503 to PlayProblem.SERVER, 509 to PlayProblem.TOO_MANY)
        by.forEach { (status, p) -> assertEquals("$status", p, playProblem(refused(status))) }
        assertEquals(PlayProblem.NO_ANSWER, playProblem(PlaybackException("x", java.net.UnknownHostException(), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)))
        assertEquals(PlayProblem.NO_VIDEO, playProblem(PlaybackException("x", NotTsException("nothing on", 200, "text/html", 10), PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)))
        assertEquals(PlayProblem.TOO_MANY, playProblem(PlaybackException("x", NotTsException("too many", 458, "text/html", 10), PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)))
        assertEquals(PlayProblem.FORMAT, playProblem(PlaybackException("x", null, PlaybackException.ERROR_CODE_DECODING_FAILED)))
        val shown = playTrouble(context, refused(403))
        assertEquals("The provider said no", shown.title); assertEquals("HTTP 403", shown.code); assertTrue(shown.body.isNotEmpty())
        // What was already said for the user stays as it is.
        assertEquals("The VPN is down", playTrouble(context, PlaybackException("x", StreamProblem("The VPN is down", null), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)).title)
        assertEquals(404, httpStatus(MpvPlayer.mpvError(listOf("http: HTTP error 404 Not Found"), false)))
        assertEquals(PlayProblem.SERVER, playProblem(MpvPlayer.mpvError(listOf("Server returned 5XX Server Error reply"), false)))
    }

    @Test fun onlyTwoBadStretchesInARowSayTheDeviceCantKeepUp() {
        val w = LoadWatch()
        assertFalse(w.update(0, 0, 0, 0))
        assertFalse(w.update(30, 95, 5_000, 5_000)); assertTrue(w.update(60, 190, 10_000, 10_000))
        w.reset()
        assertFalse(w.update(0, 0, 0, 0)); assertFalse(w.update(30, 95, 5_000, 5_000))
        assertFalse("a good stretch between", w.update(30, 220, 10_000, 10_000)); assertFalse(w.update(60, 315, 15_000, 15_000))
        w.reset()
        // The sound itself falls behind; at double speed twice as much is asked.
        assertFalse(w.update(0, 0, 0, 0)); assertFalse(w.update(0, 100, 3_000, 5_000)); assertTrue(w.update(0, 200, 6_000, 10_000))
        w.reset()
        assertFalse(w.update(0, 0, 0, 0)); assertFalse(w.update(0, 100, 5_000, 5_000, 2f)); assertTrue(w.update(0, 200, 10_000, 10_000, 2f))
        w.reset()
        // Moved to another place, or loaded anew: nothing to judge.
        assertFalse(w.update(0, 0, 0, 0)); assertFalse(w.update(30, 95, 5_000, 5_000)); assertFalse(w.update(60, 190, 600_000, 10_000)); assertFalse(w.update(0, 5, 0, 15_000))
    }

    @Test fun onlyLowerQualitiesAreOffered() {
        val item = org.imdtv.iptvtv.ui.vod.VodItem(1, org.imdtv.iptvtv.data.model.Kind.MOVIE, "1", "Dune", null, null, null, null, null, 1)
        val i = org.imdtv.iptvtv.ui.vod.VersionChoice("4K", item, "u4", ""); val l = listOf(i, i.copy(label = "4K · DE", url = "u4de"), i.copy(label = "1080p", url = "u1"), i.copy(label = "720p", url = "u7"))
        assertEquals(listOf("1080p", "720p"), org.imdtv.iptvtv.ui.vod.lowerChoices(l, "u4").map { it.label })
        assertEquals(emptyList<String>(), org.imdtv.iptvtv.ui.vod.lowerChoices(l, "u7").map { it.label })
        assertEquals(emptyList<String>(), org.imdtv.iptvtv.ui.vod.lowerChoices(l, "other").map { it.label })
    }
}
