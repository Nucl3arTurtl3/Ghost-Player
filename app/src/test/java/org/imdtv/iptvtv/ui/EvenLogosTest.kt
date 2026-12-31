package org.imdtv.iptvtv.ui

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class EvenLogosTest {
    private val space = Size(200f, 100f)
    private fun area(w: Float, h: Float) = EvenLogos.computeScaleFactor(Size(w, h), space).let { w * it.scaleX * h * it.scaleY }

    // #207: a square and a 2:1 logo cover the same area; a very wide one still fits the width.
    @Test fun sameAreaWhateverTheShape() {
        assertEquals(area(50f, 50f), area(400f, 200f), 1f)
        assertEquals(200f, 800f * EvenLogos.computeScaleFactor(Size(800f, 100f), space).scaleX, .01f)
    }

    // Beta, 28 Dec: a catch-up clock takes some of the row's width; the logo stays the size of its neighbours.
    @Test fun theRowsWidthDoesNotChangeTheSize() {
        fun scale(w: Float) = EvenLogos.computeScaleFactor(Size(150f, 100f), Size(w, 27f)).scaleX
        assertEquals(scale(117f), scale(100f), 1e-6f)
    }

    @Test fun aSeeThroughBorderIsNotPartOfTheLogo() {
        val clear = 0; val faint = 0x10FFFFFF; val ink = 0xFFFFFFFF.toInt()
        val px = intArrayOf(clear, clear, clear, clear,  clear, ink, ink, faint,  clear, clear, clear, clear)
        org.junit.Assert.assertArrayEquals(intArrayOf(1, 1, 3, 2), visibleBounds(px, 4))
        org.junit.Assert.assertNull(visibleBounds(IntArray(8), 4))
    }
}
