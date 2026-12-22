// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.UUID

/*
 * Nixie: the focus on Home's own rows. A card is drawn by a lazy row, so its node may come a few frames
 * after the screen or the state that asks for it; these keep asking until it is there.
 */

/** Asks [requester] for the focus now and on each of the next [frames] frames, until a node takes it. */
suspend fun requestFocusWhenReady(requester: () -> FocusRequester?, frames: Int = FOCUS_FRAMES): Boolean {
    repeat(frames) { frame ->
        if (frame > 0) withFrameNanos { }
        val target = requester() ?: return@repeat
        if (runCatching { target.requestFocus() }.getOrDefault(false)) return true
    }
    return false
}

/**
 * TV 1.2 (B8): the card with focus key [key] and id [id], to take the focus once its row draws it as its hide's Undo card
 * ([undoCard]) or as itself again.
 */
data class NixieSwapFocus(
    val key: String,
    val id: UUID,
    val undoCard: Boolean,
)

/**
 * TV 1.2 (B8): asks [requester] for the focus once [ready] (the card is to be drawn as wanted), then again on each of the
 * next [HOLD_FRAMES] frames. A card swapped in its place is a new node: the focus goes with the old one, and the rows'
 * restorer, finding the node it kept gone, hands it to another card, where OK would play another title (Up next's hide,
 * the emulator's Silo pass, 2026-12-08). TV 1.5.1: Remove's Undo too, which asked until one ask was taken: an ask that
 * came before the swap was taken by the Undo card itself, and the card that came back never had the focus (the gate:
 * the next card had it, the row scrolled along to it and the title was off the screen).
 */
suspend fun requestFocusHeld(
    requester: () -> FocusRequester?,
    ready: () -> Boolean,
    frames: Int = FOCUS_FRAMES,
) {
    var asked = 0
    repeat(frames) {
        withFrameNanos { }
        if (!ready()) return@repeat
        requester()?.let { runCatching { it.requestFocus() } }
        if (++asked > HOLD_FRAMES) return
    }
}

/**
 * The screen's returns to the front (ON_RESUME) after the first, and the element it was left from. Back from a
 * page opened a moment ago finds Home still composed, its focus gone with that page (or moved by it), and no
 * new composition to give it back.
 */
class NixieReturns {
    var count by mutableIntStateOf(0)
        internal set

    /** The focus key when the screen left the front, kept from what happens while it is away. */
    var leftFrom: String? = null
        internal set
}

@Composable
fun rememberReturns(lastFocus: () -> String?): NixieReturns {
    val owner = LocalLifecycleOwner.current
    val returns = remember { NixieReturns() }
    DisposableEffect(owner) {
        // A lifecycle already resumed replays ON_RESUME to a new observer: that one is no return.
        var skip = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> returns.leftFrom = lastFocus()
                Lifecycle.Event.ON_RESUME -> if (skip) skip = false else returns.count++
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return returns
}

private const val FOCUS_FRAMES = 30

/** How many frames after its first ask [requestFocusHeld] keeps the focus on the card. */
private const val HOLD_FRAMES = 3
