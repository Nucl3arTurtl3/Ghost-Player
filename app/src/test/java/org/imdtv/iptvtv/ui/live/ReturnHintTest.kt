package org.imdtv.iptvtv.ui.live

import org.imdtv.iptvtv.data.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class ReturnHintTest {
    @Test fun followsTheBackSettings() {
        assertEquals(ReturnHint.HOLD_BACK, returnHint(AppSettings()))
        assertEquals(ReturnHint.BACK, returnHint(AppSettings(backToFullScreen = true)))
        assertEquals(ReturnHint.BACK, returnHint(AppSettings(backToFullScreen = true, holdBackOther = false)))
        assertEquals(ReturnHint.OK, returnHint(AppSettings(holdBackOther = false)))
    }

    @Test fun theHighlightedRowStaysAboveTheSmallPlayer() {
        assertEquals(1, rowsAbove(areaPx = 394, rowPx = 72, gapPx = 8, coveredPx = 0)) // no small player: every other theme
        assertEquals(0, rowsAbove(394, 72, 8, 304)) // Large header, 5 rows
        assertEquals(1, rowsAbove(544, 72, 8, 304)) // Small header
    }
}
