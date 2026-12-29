// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.5.3 (the owner: the loading tube "goes 0 to 9 really quick in a loop"): the tube counts at a calm pace, and a
 * digit gives way to the next over the end of its time instead of snapping.
 */
class NixieSpinnerTest {
    @Test
    fun `a digit stays for at least half a second, and the loop is its ten digits`() {
        assertTrue("was 200 ms", NIXIE_SPINNER_DIGIT_MS >= 500)
        assertEquals(10 * NIXIE_SPINNER_DIGIT_MS, NIXIE_SPINNER_LOOP_MS)
        assertTrue(
            "the hand-over is the short end of a digit's time",
            NIXIE_SPINNER_FADE_MS * 3 <= NIXIE_SPINNER_DIGIT_MS,
        )
    }

    @Test
    fun `a digit shows alone for most of its time`() {
        assertEquals(NixieSpinnerFrame(0, 1, 0f), nixieSpinnerFrame(0f))
        val lastAlone = (NIXIE_SPINNER_DIGIT_MS - NIXIE_SPINNER_FADE_MS).toFloat()
        assertEquals(NixieSpinnerFrame(0, 1, 0f), nixieSpinnerFrame(lastAlone))
        assertEquals(NixieSpinnerFrame(3, 4, 0f), nixieSpinnerFrame(3f * NIXIE_SPINNER_DIGIT_MS + 10f))
    }

    @Test
    fun `over the end of its time it fades into the next, never a snap`() {
        val half = nixieSpinnerFrame(NIXIE_SPINNER_DIGIT_MS - NIXIE_SPINNER_FADE_MS / 2f)
        assertEquals(0, half.digit)
        assertEquals(1, half.next)
        assertEquals(0.5f, half.fade, 0.01f)
        val nearEnd = nixieSpinnerFrame(NIXIE_SPINNER_DIGIT_MS - 1f)
        assertTrue(nearEnd.fade > 0.98f)
        assertEquals(
            "the next digit then shows alone",
            NixieSpinnerFrame(1, 2, 0f),
            nixieSpinnerFrame(NIXIE_SPINNER_DIGIT_MS.toFloat()),
        )
    }

    @Test
    fun `nine hands over to zero, and the loop's end is its start`() {
        val last = nixieSpinnerFrame(NIXIE_SPINNER_LOOP_MS - 1f)
        assertEquals(9, last.digit)
        assertEquals(0, last.next)
        assertEquals(NixieSpinnerFrame(0, 1, 0f), nixieSpinnerFrame(NIXIE_SPINNER_LOOP_MS.toFloat()))
    }
}
