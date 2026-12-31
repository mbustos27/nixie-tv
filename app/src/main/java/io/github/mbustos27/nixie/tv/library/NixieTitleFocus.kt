// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * TV 1.5.5: a library's titles and the focus, for a list that changes under it. An A–Z jump leaves the focus on the rail,
 * but its page may take a while, and a person may be among the titles when it lands: the focused card went with the old
 * list, and nothing on the page had the focus, or the top bar did. A title's focus that goes to nothing else on the page
 * is put back too.
 */
@Stable
class NixieTitleFocus {
    private var index: Int? = null

    // the last title's place, once the focus is not on it, and whether the title went
    private var away: Int? = null
    private var gone = false

    /** Where the focused title was in the list it went with; null when none did. */
    internal var lost: Int? by mutableStateOf(null)
        private set

    /** The focus is on a title, or was until it went with its list. */
    val wanted: Boolean get() = index != null || lost != null

    /** The title at [index] of the list has the focus. */
    fun on(index: Int) {
        this.index = index
        gone = false
        lost = null
    }

    /** The focus is not on a title now: moved away, or [gone] with the title. */
    fun left(gone: Boolean) {
        val at = index ?: return
        away = at
        this.gone = gone
        if (gone) lost = at
        index = null
    }

    /** The page has the focus, or ([has] false) nothing on it does: on the way to something else too, for a moment. */
    fun page(has: Boolean) {
        when {
            !has -> lost = index ?: away
            !gone -> lost = null
        }
    }

    /** Something else took it, or it was put back. */
    fun settled() {
        index = null
        gone = false
        away = null
        lost = null
    }
}

/**
 * A focused title that went with its list, or lost the focus to nothing: [focusAt] puts the focus where it was in the
 * list, unless something else does ([taken]: a jump, on its letter; a menu that opened), or the page is on its way out:
 * it is still there while the next page fades in, and that page has the focus.
 */
@Composable
fun NixieLostTitle(
    focus: NixieTitleFocus,
    taken: () -> Boolean,
    focusAt: suspend (Int) -> Unit,
) {
    val lost = focus.lost
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lost) {
        if (lost == null) return@LaunchedEffect
        repeat(JUMP_FRAMES) { withFrameNanos { } } // a jump says where it lands just after its titles are there
        if (taken() || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        focusAt(lost)
        focus.settled()
    }
}

/** Runs [scroll]; a key pressed meanwhile may scroll the list itself, which ends this one and not what comes after it. */
suspend fun nixieScroll(scroll: suspend () -> Unit) {
    try {
        scroll()
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
    }
}

private const val JUMP_FRAMES = 3
