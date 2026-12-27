// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * TV 1.5.0: [onWake] when the app comes back to the front with Home on it (standby, the screensaver, another app); Back
 * from one of Nixie's own pages is no wake. [onLeft] when Home gives way, to a page or the background.
 */
@Composable
fun NixieHomeWake(onWake: () -> Unit, onLeft: () -> Unit) {
    val app = LocalActivity.current as? LifecycleOwner
    val home = LocalLifecycleOwner.current
    val wake by rememberUpdatedState(onWake)
    val left by rememberUpdatedState(onLeft)
    DisposableEffect(app, home) {
        // An observer hears the events up to now again: only a start after a stop is a wake.
        var stopped = false
        val ofApp = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                stopped = true
            } else if (event == Lifecycle.Event.ON_START && stopped) {
                stopped = false
                wake()
            }
        }
        val ofHome = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) left() }
        app?.lifecycle?.addObserver(ofApp)
        home.lifecycle.addObserver(ofHome)
        onDispose {
            app?.lifecycle?.removeObserver(ofApp)
            home.lifecycle.removeObserver(ofHome)
        }
    }
}

/** TV 1.5.0: the rows past Up next start at their first card once For you was ranked again ([times] so far). */
@Composable
fun NixieRankedAgain(times: Int, rows: NixieRowsView) {
    var seen by remember { mutableIntStateOf(times) }
    LaunchedEffect(times) {
        if (times == seen) return@LaunchedEffect
        seen = times
        rows.rowsToStart()
    }
}
