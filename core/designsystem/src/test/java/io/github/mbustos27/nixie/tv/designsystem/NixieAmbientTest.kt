// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

/** TV 1.4 (speed): without live glass the backdrops' slow zoom moves in small steps, not every frame. */
class NixieAmbientTest {

    @Test
    fun `only live glass moves every frame, the others step about 8 times a second`() {
        assertEquals(0L, VisualCapabilities(GlassTier.Live).ambientStepMs)
        assertEquals(125L, VisualCapabilities(GlassTier.Fake).ambientStepMs)
        assertEquals(125L, VisualCapabilities(GlassTier.Flat).ambientStepMs)
    }

    @Test
    fun `a step moves its share of the sweep and turns back at each end`() {
        val (half, forward) = NixieAmbient.step(0.5f, forward = true, stepMs = 2_200, sweepMs = 22_000)
        assertEquals(0.6f, half, 1e-5f)
        assertEquals(true, forward)

        assertEquals(1f to false, NixieAmbient.step(0.95f, forward = true, stepMs = 2_200, sweepMs = 22_000))
        assertEquals(0f to true, NixieAmbient.step(0.05f, forward = false, stepMs = 2_200, sweepMs = 22_000))
        val (back, stillBack) = NixieAmbient.step(0.5f, forward = false, stepMs = 2_200, sweepMs = 22_000)
        assertEquals(0.4f, back, 1e-5f)
        assertEquals(false, stillBack)
    }

    @Test
    fun `the 22-second zoom's step is under half a pixel at the edge of a 1920-wide picture`() {
        // KenBurns: the scale goes from 1.02 to 1.09 over the sweep; the edge moves 0.07 x 960 px in all.
        val move = NixieAmbient.step(0f, true, VisualCapabilities.AMBIENT_STEP_MS, 22_000).first
        assertEquals(true, move * 0.07f * 960f < 0.5f)
        assertEquals(0.5f, NixieAmbient.step(0.5f, true, 125, 0).first) // no sweep: no move
    }
}
