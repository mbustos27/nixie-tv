// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.glacier_jellyfin.androidtv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV 1.4 (grid): the card sheen is filled only as deep as it shows, so the cards look the same with less filled. */
class CardSheenTest {

    /** Where (x, y) of a [w] x [h] card is along the sheen's diagonal, from (w, 0) (0) to (0, h) (1). */
    private fun along(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
    ) = ((w - x) * w + y * h) / (w * w + h * h)

    private val clearFrom = 0.42f

    @Test
    fun `below the depth no point of the card is tinted, and just above it some are`() {
        for ((w, h) in listOf(216f to 324f, 240f to 360f, 160f to 160f, 300f to 450f)) {
            val depth = cardSheenDepth(w, h)
            assertTrue("$w x $h: inside the card", depth in 0f..h)
            // every pixel row from the depth down, at every x, is past the gradient's last stop
            var y = depth
            while (y <= h) {
                var x = 0f
                while (x <= w) {
                    assertTrue("$w x $h at ($x, $y)", along(x, y, w, h) >= clearFrom)
                    x += 1f
                }
                y += 1f
            }
            // two pixels above it, the top right corner is still tinted: the depth is not cut short of the sheen
            if (depth < h) assertTrue("$w x $h tinted above", along(w, depth - 2f, w, h) < clearFrom)
        }
    }

    @Test
    fun `a poster's sheen is about its top 61 percent, a wide card's the whole card`() {
        assertEquals(0.61f, cardSheenDepth(216f, 324f) / 324f, 0.01f)
        assertEquals("a 16:9 card is tinted to its foot", 180f, cardSheenDepth(320f, 180f), 0f)
        assertEquals("nothing to fill", 0f, cardSheenDepth(216f, 0f), 0f)
    }
}
