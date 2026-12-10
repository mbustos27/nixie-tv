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
import java.util.UUID

/**
 * TV 1.1.1 (the owner, 2026-12-06: "skip intro button needs an x to get rid of it"): the Skip pill the viewer closed,
 * with its X or Back over it, stays closed for the rest of its segment, and nothing is skipped.
 *
 * TV 1.2 (desktop 1.12.3's rule, MpvControlsViewModel's hidden skips): kept by title, kind and start, so a seek back
 * into the same segment keeps it closed, while the next segment (the credits, another intro) shows its own pill.
 * Another title forgets them all ([clear]): back on this one later, its pills show again.
 */
class SkipClosed {
    private val closed = HashSet<Triple<UUID, SegmentKind, Long>>()

    fun close(title: UUID, segment: MediaSegment) {
        closed += key(title, segment)
    }

    /** Each tick, with the title and the segment playing now (or none): true while it is a closed one. */
    fun hides(title: UUID, segment: MediaSegment?): Boolean = segment != null && key(title, segment) in closed

    /** Another title plays: what the viewer closed was the last one's. */
    fun clear() = closed.clear()

    // By kind and start: a lookup that refines the segment's end or source keeps it closed.
    private fun key(title: UUID, segment: MediaSegment) = Triple(title, segment.kind, segment.startMs)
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
