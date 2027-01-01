package org.imdtv.iptvtv.ui

import android.view.KeyEvent
import org.imdtv.iptvtv.data.settings.ThemeId

/** Themes whose menu isn't a bar at the top. */
internal val NO_TOP_MENU = setOf(ThemeId.XCUBE_180, ThemeId.GAMESTATION, ThemeId.CELESTIAL_RETRO, ThemeId.CELESTIAL_Q, ThemeId.TV_FRIEND)

/** Up held for [HOLD_MS] goes to the top menu, however far down the page is; what is still held of that press does nothing more. */
internal class HoldUp {
    private var went = false
    fun key(e: KeyEvent, toMenu: () -> Boolean): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_DPAD_UP) return false
        if (e.action == KeyEvent.ACTION_UP) return went.also { went = false }
        if (e.repeatCount == 0) went = false
        if (!went && e.repeatCount > 0 && e.eventTime - e.downTime >= HOLD_MS) went = toMenu()
        return went
    }
    companion object { const val HOLD_MS = 800L }
}
