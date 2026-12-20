// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrubPromptLiftTest {
    private val screen = 1920f // the app lays out in 1080p dp

    @Test fun knobAtTheEnd_previewReachesTheCornerPrompt() {
        assertEquals(screen - 80f, ScrubPromptLift.previewRightDp(1f, screen), 0.01f)
        assertTrue(ScrubPromptLift.covers(1f, screen, promptWidthDp = 400f))
    }

    @Test fun notMeasuredYet_neverCovers() {
        assertFalse(ScrubPromptLift.covers(1f, 0f, 400f))
        assertFalse(ScrubPromptLift.covers(1f, screen, 0f))
    }

    @Test fun knobAtTheStart_previewStaysLeftOfTheCornerPrompt() {
        assertFalse(ScrubPromptLift.covers(0f, screen, promptWidthDp = 400f))
        assertFalse(ScrubPromptLift.covers(0.3f, screen, promptWidthDp = 400f))
    }

    @Test fun theLiftFollowsTheKnob() {
        val fractions = (0..100).map { it / 100f }
        val covered = fractions.map { ScrubPromptLift.covers(it, screen, 400f) }
        assertEquals(covered.sorted(), covered) // false...false, true...true: no gap
        assertTrue(covered.last() && !covered.first())
    }

    @Test fun bottom_isAboveThePreviewOnlyWhileItCovers() {
        assertEquals(ScrubPromptLift.ABOVE_PREVIEW_BOTTOM_DP, ScrubPromptLift.bottomDp(true, true), 0f)
        assertEquals(ScrubPromptLift.OSD_BOTTOM_DP, ScrubPromptLift.bottomDp(true, false), 0f)
        assertEquals(ScrubPromptLift.BARE_BOTTOM_DP, ScrubPromptLift.bottomDp(false, true), 0f)
    }
}
