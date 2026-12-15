// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

/** What Back does in the player when a prompt is on screen (desktop's Esc or B over the countdown). */
enum class BackOverPrompt { HideSkip, StopCountdown, Leave }

/**
 * Back over the Skip pill hides it; over a running next-episode countdown it stops the countdown and stays
 * (like "Watch credits"); otherwise it leaves. A card without a countdown has nothing to stop, so Back leaves.
 */
fun backOverPrompt(skipShowing: Boolean, countdownRunning: Boolean): BackOverPrompt = when {
    skipShowing -> BackOverPrompt.HideSkip
    countdownRunning -> BackOverPrompt.StopCountdown
    else -> BackOverPrompt.Leave
}
