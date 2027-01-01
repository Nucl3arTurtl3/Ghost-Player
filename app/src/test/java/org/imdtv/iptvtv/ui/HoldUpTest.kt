package org.imdtv.iptvtv.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HoldUpTest {
    private val h = HoldUp()
    private var went = 0
    private var can = true
    private fun down(at: Long, n: Int, code: Int = KeyEvent.KEYCODE_DPAD_UP) = h.key(KeyEvent(0, at, KeyEvent.ACTION_DOWN, code, n)) { if (can) went++; can }
    private fun up() = h.key(KeyEvent(0, 2_000, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP, 0)) { true }

    @Test fun aShortPressIsLeftAlone() { assertFalse(down(0, 0)); assertFalse(down(500, 1)); assertFalse(up()); assertEquals(0, went) }
    @Test fun heldItGoesOnceAndTheRestOfThePressDoesNothing() {
        assertFalse(down(0, 0)); assertTrue(down(820, 6)); assertTrue(down(870, 7)); assertTrue(down(1_500, 20)); assertTrue(up()); assertEquals(1, went)
        assertFalse(down(0, 0)); assertFalse(up())
    }
    @Test fun whereThereIsNoMenuHoldingGoesOnScrolling() { can = false; down(0, 0); assertFalse(down(900, 8)); assertFalse(up()) }
    @Test fun otherKeysAreNotTouched() { assertFalse(down(900, 8, KeyEvent.KEYCODE_DPAD_DOWN)) }
}
