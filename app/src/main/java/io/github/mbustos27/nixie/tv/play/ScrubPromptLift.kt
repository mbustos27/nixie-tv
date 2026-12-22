// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

/**
 * Nixie (TV 1.4.1): the seek bar's frame preview follows the knob, and near a title's end it reaches the bottom right
 * corner, where the Skip button or "Up next" card sits above the OSD. While it would cover the prompt, the prompt
 * stands above the preview instead. Pure: dp in, dp out.
 */
object ScrubPromptLift {
    /** The preview's width (PlayerOsd's ScrubPreview, design 340 dp) and the OSD's side padding. */
    const val PREVIEW_WIDTH_DP = 340f
    const val SIDE_DP = 80f

    /**
     * The prompt's bottom edge above the screen's bottom: over the OSD, over the OSD with a preview (the frame's top, 532 dp
     * up with the OSD's 72 dp padding, its two rows and the 240 dp preview box, and a gap), over the bare picture.
     */
    const val OSD_BOTTOM_DP = 300f
    const val ABOVE_PREVIEW_BOTTOM_DP = 548f
    const val BARE_BOTTOM_DP = 96f

    /** Where the preview's right edge sits (from the screen's left), for a knob at [fraction] of the timeline. */
    fun previewRightDp(fraction: Float, screenWidthDp: Float): Float {
        val content = screenWidthDp - 2 * SIDE_DP
        val half = PREVIEW_WIDTH_DP / 2
        return SIDE_DP + (content * fraction.coerceIn(0f, 1f)).coerceIn(half, content - half) + half
    }

    /** True when the preview, at [fraction], reaches over a prompt [promptWidthDp] wide in the bottom right corner. */
    fun covers(
        fraction: Float,
        screenWidthDp: Float,
        promptWidthDp: Float,
    ): Boolean = screenWidthDp > 2 * SIDE_DP + PREVIEW_WIDTH_DP && promptWidthDp > 0f &&
        previewRightDp(fraction, screenWidthDp) > screenWidthDp - SIDE_DP - promptWidthDp

    /** The prompt's bottom edge, in dp above the screen's bottom. [previewCovers]: a frame preview is up and reaches it. */
    fun bottomDp(osdVisible: Boolean, previewCovers: Boolean): Float = when {
        !osdVisible -> BARE_BOTTOM_DP
        previewCovers -> ABOVE_PREVIEW_BOTTOM_DP
        else -> OSD_BOTTOM_DP
    }
}
