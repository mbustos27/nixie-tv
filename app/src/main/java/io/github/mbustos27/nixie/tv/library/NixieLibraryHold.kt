// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import io.github.glacier_jellyfin.androidtv.library.LibraryState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * TV 1.5.5: how long a list asks for no more titles by itself: above a jump's letter after they didn't load, and both
 * ways in a pause the server asked for. The page says why above ([LibraryState.nixieAbove]) for as long.
 */
class NixieLibraryHold(private val scope: CoroutineScope, private val state: MutableStateFlow<LibraryState>) {
    private var hold: Job? = null
    private var paused = false

    // what was asked for below in the server's pause
    private var below: (() -> Unit)? = null

    val held: Boolean get() = hold?.isActive == true

    /** Whether the server's pause holds the titles below too: [ask] once it is over. */
    fun pausedFor(ask: () -> Unit): Boolean {
        if (!held || !paused) return false
        below = ask
        return true
    }

    /** The list, or a jump's page, stopped with [error]: a pause of the server's holds the titles above too. */
    fun stopped(error: Throwable) {
        if (NixieLibraryPauses.pauseOf(error) != null) start(error)
    }

    /** No more titles are asked for by themselves after [error], for a moment or the server's pause. */
    fun start(error: Throwable) {
        hold?.cancel()
        paused = NixieLibraryPauses.pauseOf(error) != null
        hold = scope.launch {
            delay(NixieLibraryPauses.holdMs(error))
            val ask = below
            hold = null
            end()
            ask?.invoke()
        }
    }

    /** A list read anew, a jump, or Load the rest: the person asked, whatever the last answer was. */
    fun end() {
        hold?.cancel()
        hold = null
        below = null
        state.update { it.copy(nixieAbove = null) }
    }
}
