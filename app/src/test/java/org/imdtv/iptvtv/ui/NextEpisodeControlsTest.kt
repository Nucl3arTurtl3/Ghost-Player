package org.imdtv.iptvtv.ui

import android.app.Activity
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** The player's controls around the end of an episode: the next one starts without them, and Back always clears them. */
@RunWith(RobolectricTestRunner::class)
class NextEpisodeControlsTest {
    private class Fake : SimpleBasePlayer(Looper.getMainLooper()) {
        var item = 1; var at = Player.STATE_READY; var playing = true
        override fun getState(): State = State.Builder().setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(listOf(MediaItemData.Builder(item).setMediaItem(MediaItem.fromUri("http://h/$item")).setDurationUs(60_000_000).build()))
            .setPlaybackState(at).setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build()
        fun now(change: Fake.() -> Unit) { change(); invalidateState() }
        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = Futures.immediateVoidFuture()
        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = Futures.immediateVoidFuture()
        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> { playing = playWhenReady; return Futures.immediateVoidFuture() }
    }
    private val fake = Fake()
    private val view = Robolectric.buildActivity(Activity::class.java).setup().get().let { a -> VodPlayerView(a, { false }) { null }.also { a.setContentView(it); it.player = fake } }
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun shown() = view.findViewById<View>(androidx.media3.ui.R.id.exo_controller).visibility == View.VISIBLE
    private fun back() = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).map { view.dispatchKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_BACK)) }.any { it }

    private fun nextAfter(ms: Long) {
        view.hideController(); idle(8_000); assertFalse("hidden while it plays", shown())
        fake.now { at = Player.STATE_ENDED }; idle(ms)
        fake.now { item = 2; at = Player.STATE_BUFFERING }; idle(300); assertFalse("up as the next one loads, $ms ms after the end", shown())
        fake.now { at = Player.STATE_READY }; idle(300); assertFalse("up as the next one plays, $ms ms after the end", shown())
        idle(20_000); assertFalse("still up later, $ms ms after the end", shown())
    }
    @Test fun atOnce() = nextAfter(0)
    @Test fun aMomentLater() = nextAfter(100)
    @Test fun afterAFewFrames() = nextAfter(400)

    @Test fun pausedTheyStayAndBackClearsThem() {
        view.hideController(); idle(8_000)
        fake.now { playing = false }; idle(20_000); assertTrue("paused: they stay", shown())
        assertTrue(back()); idle(1_000); assertFalse("Back clears them", shown()); assertFalse("the next Back leaves the video", back())
    }
    @Test fun backClearsThemWhileTheyAreStillComingIn() {
        view.hideController(); idle(8_000); view.showController(); idle(60)
        assertTrue(back()); idle(1_000); assertFalse(shown())
    }
    @Test fun backClearsWhatIsLeftOfThem() { // the time bar alone, a moment longer than the buttons
        view.hideController(); idle(8_000); view.showController(); var t = 0
        while (view.isControllerFullyVisible.not() && t++ < 50) idle(50)
        t = 0; while (view.isControllerFullyVisible && t++ < 200) idle(50)
        if (shown()) { assertTrue(back()); idle(1_000); assertFalse(shown()) }
    }
    @Test fun nothingAfterItTheyComeUpToPlayItAgain() {
        view.hideController(); idle(8_000); fake.now { at = Player.STATE_ENDED }; idle(3_000); assertTrue(shown())
    }
}
