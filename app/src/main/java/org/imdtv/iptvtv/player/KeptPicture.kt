package org.imdtv.iptvtv.player

import android.graphics.Bitmap
import android.os.Handler
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import android.widget.ImageView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * The last channel's picture, over the video until the next channel has one: changing channels went through black.
 * Only for a moment ([KEEP_MS]), or the old picture would pass for the new channel. Main thread only.
 */
@OptIn(UnstableApi::class)
internal class KeptPicture(
    private val handler: Handler,
    /** Copies what [SurfaceView] or its own [Surface] shows now into the bitmap, then says whether it could. */
    private val copy: (SurfaceView, Surface?, Bitmap, (Boolean) -> Unit) -> Unit = { view, own, into, done ->
        val got = PixelCopy.OnPixelCopyFinishedListener { done(it == PixelCopy.SUCCESS) }
        if (own != null) PixelCopy.request(own, into, got, handler) else PixelCopy.request(view, into, got, handler)
    },
) {
    /** Settings › Playback. */
    var on = false
        set(v) { field = v; if (!v) drop() }

    /** The channel playing has shown a picture. */
    private var seen = false
    private var still: Bitmap? = null
    private var scale = ImageView.ScaleType.FIT_CENTER
    private var image: ImageView? = null
    private var number = 0 // a copy that comes back late belongs to an earlier change
    private val end = Runnable { drop() }

    /** Another channel starts in [view]; [own]: the surface the picture is on when it isn't the view's. */
    fun changing(view: PlayerView?, own: Surface?) {
        val fresh = seen
        seen = false
        // Zapping on before the one in between showed anything: the picture there is stays.
        if (!fresh) { if (still != null) { handler.removeCallbacks(end); handler.postDelayed(end, KEEP_MS) }; return }
        drop()
        val from = view?.videoSurfaceView as? SurfaceView ?: return
        if (!on || from.width <= 0 || from.height <= 0 || (own ?: from.holder.surface)?.isValid != true) return
        val width = minOf(WIDTH, from.width)
        val into = Bitmap.createBitmap(width, (width.toLong() * from.height / from.width).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        scale = when (view.resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> ImageView.ScaleType.FIT_XY
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> ImageView.ScaleType.CENTER_CROP
            else -> ImageView.ScaleType.FIT_CENTER
        }
        val mine = number
        handler.postDelayed(end, KEEP_MS)
        // An IllegalArgumentException: the surface went away in between.
        try {
            copy(from, own, into) { ok ->
                if (mine != number) return@copy
                if (ok) image?.setImageBitmap(into) else { android.util.Log.i("IptvPlayer", "last picture can't be read"); drop() }
            }
        } catch (e: IllegalArgumentException) { return drop() }
        // At once: the picture is there by now (until Android 13), while the answer comes a frame later, after a black one.
        if (mine == number) { still = into; put(view) }
    }

    /** The picture goes along when the video moves to another view (guide to full screen). */
    fun moved(view: PlayerView) { if (still != null) put(view) }

    /** The new channel's first picture. A moment later: the view may still be taking its size, which clears it once more. */
    fun arrived() { seen = true; handler.removeCallbacks(end); if (number > 0) handler.postDelayed(end, TAIL_MS) }

    /** Nothing to wait for: stopped, an error to read, or a stream without a picture. */
    fun drop() {
        handler.removeCallbacks(end)
        number++
        still = null
        take()
    }
    /** Stopped: what plays next follows nothing. */
    fun stopped() { seen = false; drop() }

    private fun put(view: PlayerView) {
        take()
        val over = view.overlayFrameLayout ?: return
        image = ImageView(view.context).also { it.scaleType = scale; it.setBackgroundColor(android.graphics.Color.BLACK); it.setImageBitmap(still); over.addView(it, 0, android.widget.FrameLayout.LayoutParams(-1, -1)) }
    }
    private fun take() { image?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; image = null }

    companion object {
        const val KEEP_MS = 5_000L
        const val TAIL_MS = 120L
        /** Enough for a moment on a TV: 2 MB. */
        const val WIDTH = 960
    }
}
