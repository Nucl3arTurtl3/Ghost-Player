package org.imdtv.iptvtv.player

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class KeptPictureTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val copies = ArrayList<Bitmap>()
    private val waiting = ArrayList<(Boolean) -> Unit>()
    private var late = false
    private val kept = KeptPicture(Handler(Looper.getMainLooper())) { _, _, into, done -> copies += into; if (late) waiting += done else done(true) }.apply { on = true }
    private val surface = android.view.Surface(android.graphics.SurfaceTexture(0))
    private fun view(mode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT) = PlayerView(context).apply { resizeMode = mode; videoSurfaceView!!.layout(0, 0, 1920, 1080) }
    private val v = view()
    private fun shown(view: PlayerView = v): ImageView? = view.overlayFrameLayout!!.let { o -> (0 until o.childCount).map(o::getChildAt).filterIsInstance<ImageView>().firstOrNull() }
    private fun later(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun change(view: PlayerView = v) = kept.changing(view, surface)

    @Test fun staysUntilTheNextChannelsFirstPicture() {
        change(); assertNull("the first channel follows nothing", shown())
        kept.arrived(); later(500); change()
        assertNotNull(shown()); assertEquals(960 to 540, copies.single().let { it.width to it.height })
        later(2_000); assertNotNull(shown())
        kept.arrived(); later(KeptPicture.TAIL_MS + 10); assertNull(shown())
    }

    @Test fun aChannelThatNeverComesDoesntLookLikeItPlays() {
        kept.arrived(); change(); later(KeptPicture.KEEP_MS - 100); assertNotNull(shown()); later(200); assertNull(shown())
    }

    @Test fun zappingOnKeepsThePictureThereIs() {
        kept.arrived(); later(500); change(); val one = shown()
        later(4_000); change(); later(4_000)
        assertSame(one, shown()); assertEquals(1, copies.size)
        later(1_100); assertNull(shown())
    }

    @Test fun stoppingAnErrorOrSwitchingOffTakesItAway() {
        for (end in listOf(kept::stopped, kept::drop, { kept.on = false })) { kept.on = true; kept.arrived(); change(); assertNotNull(shown()); end(); assertNull(shown()) }
        kept.arrived(); change(); assertNull("switched off", shown())
        kept.on = true; kept.arrived(); kept.stopped(); change(); assertNull("nothing played just before", shown())
    }

    /** Shown only with the answer, it came a frame after the black. */
    @Test fun isThereBeforeTheAnswer() { late = true; kept.arrived(); change(); assertNotNull(shown()); waiting.single()(true); assertNotNull(shown()) }

    @Test fun aLateCopyIsNotShown() {
        late = true; kept.arrived(); change(); kept.stopped(); waiting.single()(true); assertNull(shown())
        kept.arrived(); change(); waiting.last()(false); assertNull("it couldn't be read", shown())
    }

    @Test fun goesAlongToFullScreenInTheSameShape() {
        val fill = view(AspectRatioFrameLayout.RESIZE_MODE_FILL)
        kept.arrived(); change(fill); assertEquals(ImageView.ScaleType.FIT_XY, shown(fill)!!.scaleType)
        val full = view(); kept.moved(full); assertNull(shown(fill)); assertNotNull(shown(full))
        assertTrue("under the controls", full.overlayFrameLayout!!.indexOfChild(shown(full) as View) == 0)
    }

    @Test fun aSurfaceThatWentAwayIsNoCrash() {
        val gone = KeptPicture(Handler(Looper.getMainLooper())) { _, _, _, _ -> throw IllegalArgumentException("gone") }.apply { on = true }
        gone.arrived(); gone.changing(v, surface); assertNull(shown())
        surface.release(); kept.arrived(); change(); assertTrue(copies.isEmpty())
    }
}
