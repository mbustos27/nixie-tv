// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import org.junit.Assert.assertEquals
import org.junit.Test

class BackOverPromptTest {

    @Test
    fun `back over a running countdown stops it and stays`() {
        assertEquals(BackOverPrompt.StopCountdown, backOverPrompt(skipShowing = false, countdownRunning = true))
    }

    @Test
    fun `back over the skip pill hides it first`() {
        assertEquals(BackOverPrompt.HideSkip, backOverPrompt(skipShowing = true, countdownRunning = true))
        assertEquals(BackOverPrompt.HideSkip, backOverPrompt(skipShowing = true, countdownRunning = false))
    }

    @Test
    fun `back with nothing to stop leaves`() {
        assertEquals(BackOverPrompt.Leave, backOverPrompt(skipShowing = false, countdownRunning = false))
    }
}
