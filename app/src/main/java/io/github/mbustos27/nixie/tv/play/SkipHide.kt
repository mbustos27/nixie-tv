// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.playback.MediaSegment
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentKind
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.player.ControlButton

/**
 * TV 1.1.1 (the owner, 2026-12-06: "skip intro button needs an x to get rid of it"): the Skip pill the viewer closed,
 * with its X or Back over it, stays closed while its segment plays, and nothing is skipped. Leaving the segment
 * (it ends, a seek out of it, the next title) forgets it, so the pill comes back for the next intro.
 */
class SkipClosed {
    private var closed: Pair<SegmentKind, Long>? = null

    fun close(segment: MediaSegment) {
        closed = segment.kind to segment.startMs
    }

    /** Each tick, with the segment playing now (or none): true while it is the closed one. */
    fun hides(segment: MediaSegment?): Boolean {
        // By kind and start: a lookup that refines the segment's end or source keeps it closed.
        val key = segment?.let { it.kind to it.startMs }
        if (key != closed) closed = null
        return key != null && key == closed
    }
}

/** The Skip pill's X and the pill's focus: Right on the pill reaches the X, Left on the X comes back. */
@Stable
class SkipHideFocus {
    val hide = FocusRequester()
    var pillFocused by mutableStateOf(false)
    var hideFocused by mutableStateOf(false)

    /**
     * Left and Right between the pill and its X (the player's root scrubs with them otherwise); true when the focus
     * moved and the key is used.
     */
    fun move(key: Key, pill: FocusRequester): Boolean = when {
        key == Key.DirectionRight && pillFocused -> runCatching { hide.requestFocus() }.isSuccess
        key == Key.DirectionLeft && hideFocused -> runCatching { pill.requestFocus() }.isSuccess
        else -> false
    }
}

/** The test tag of the Skip pill's X. */
const val NIXIE_SKIP_HIDE_TAG = "nixie-skip-hide"

/** The Skip pill, given its focus watch in [pill]'s modifier, with its X on the right, in the player's round style. */
@Composable
fun NixieSkipRow(
    focus: SkipHideFocus,
    onHide: () -> Unit,
    pill: @Composable (Modifier) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SKIP_X_GAP.dp)) {
        pill(Modifier.onFocusChanged { focus.pillFocused = it.isFocused })
        ControlButton(
            GlacierIcons.Close,
            stringResource(R.string.nixie_skip_hide),
            onClick = onHide,
            modifier = Modifier
                .testTag(NIXIE_SKIP_HIDE_TAG)
                .focusRequester(focus.hide)
                .onFocusChanged { focus.hideFocused = it.isFocused },
        )
    }
}

private const val SKIP_X_GAP = 16
