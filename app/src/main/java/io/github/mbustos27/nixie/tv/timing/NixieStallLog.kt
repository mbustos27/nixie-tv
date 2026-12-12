// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.timing

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import io.github.glacier_jellyfin.androidtv.core.log.Log

/**
 * TV 1.4 (speed): the frames one screen drew while it was shown. [summary] is the line logged when the screen is
 * left: how many frames, how many took over 33, 50 and 200 ms, and the worst. Counts and ms only.
 */
class FrameTally {
    var frames = 0
        private set
    var over33 = 0
        private set
    var over50 = 0
        private set
    var over200 = 0
        private set
    var worstMs = 0L
        private set

    /** The slow frames ([SLOW_LINE_MS] or more) that got no line of their own ([NixieStallLog.LINES_PER_SCREEN]). */
    var unlogged = 0
        private set

    /** A frame that took [ms] was drawn. */
    fun add(ms: Long) {
        frames++
        if (ms > OVER_33) over33++
        if (ms > OVER_50) over50++
        if (ms > OVER_200) over200++
        if (ms > worstMs) worstMs = ms
    }

    /** A slow frame was counted but not logged on its own line. */
    fun skipped() {
        unlogged++
    }

    /** The log's line for [screen], shown for [shownMs]; null when it drew no frame. */
    fun summary(screen: String, shownMs: Long): String? {
        if (frames == 0) return null
        val skipped = if (unlogged > 0) ", $unlogged slow frames not listed" else ""
        return "Frames on $screen: $frames in ${shownMs / MS_PER_S} s, $over33 over $OVER_33 ms, $over50 over " +
            "$OVER_50 ms, $over200 over $OVER_200 ms, worst $worstMs ms$skipped"
    }

    companion object {
        const val OVER_33 = 33L
        const val OVER_50 = 50L
        const val OVER_200 = 200L
        private const val MS_PER_S = 1_000L
    }
}

/**
 * TV 1.4 (speed): the stall log, in every build at Info (the file log the user can send). A frame of [SLOW_LINE_MS]
 * or more gets a line with where its time went, and leaving a screen (another route, or the app going to the
 * background) logs that screen's [FrameTally]. The screen is named by its route's kind only ([screenName]), never by
 * a title, a name, an id or an address. Frames come from the window's FrameMetrics on a thread of their own, so the
 * main thread does no extra work, and nothing runs while nothing is drawn.
 */
object NixieStallLog {
    private const val TAG = "Frames"

    /** A frame this long or longer gets a line of its own. */
    const val SLOW_LINE_MS = 100L

    /** At most this many slow-frame lines for one showing of a screen; the rest are counted in its summary. */
    const val LINES_PER_SCREEN = 12

    private const val NS_PER_MS = 1_000_000L

    private val handler: Handler by lazy { Handler(HandlerThread("nixie-frames").apply { start() }.looper) }

    // The frame thread's own; only ever touched on [handler].
    private var screen = "Start"
    private var since = 0L
    private var tally = FrameTally()
    private var lines = 0
    private var shown = true

    /**
     * The screen [route] (a navigation route as `NavDestination.route` gives it) as the log names it: the route's
     * class without its package, arguments and "Route", e.g. `Library` for `...navigation.LibraryRoute/{kind}?...`.
     */
    fun screenName(route: String?): String {
        if (route.isNullOrBlank()) return "Unknown"
        val head = route.substringBefore('/').substringBefore('?').substringBefore('{')
        return head.substringAfterLast('.').removeSuffix("Route").ifBlank { "Unknown" }
    }

    /** The line for one slow frame: its length and where the time went, in ms. */
    fun slowLine(
        screen: String,
        totalMs: Long,
        parts: List<Pair<String, Long>>,
    ): String = "Slow frame on $screen: $totalMs ms (" +
        parts.joinToString { (name, ms) -> "$name $ms" } + ")"

    /** [route] is shown now: the screen before it is summed up. */
    fun screen(route: String?) {
        val name = screenName(route)
        handler.post {
            flush()
            screen = name
            shown = true
        }
    }

    /** The app went to the background: the screen's frames so far are summed up. */
    fun hidden() {
        handler.post {
            flush()
            shown = false
        }
    }

    /** The app came back: the same screen counts again from now. */
    fun visible() {
        handler.post {
            if (!shown) reset()
            shown = true
        }
    }

    private fun flush() {
        tally.summary(screen, SystemClock.uptimeMillis() - since)?.let { Log.i(TAG, it) }
        reset()
    }

    private fun reset() {
        tally = FrameTally()
        lines = 0
        since = SystemClock.uptimeMillis()
    }

    private fun frame(metrics: FrameMetrics) {
        val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION) / NS_PER_MS
        tally.add(total)
        if (total < SLOW_LINE_MS) return
        if (lines >= LINES_PER_SCREEN) {
            tally.skipped()
            return
        }
        lines++
        val first = metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L
        Log.i(TAG, slowLine(screen, total, parts(metrics)) + if (first) ", the window's first frame" else "")
    }

    private fun parts(metrics: FrameMetrics): List<Pair<String, Long>> {
        val ids = buildList {
            add("waiting" to FrameMetrics.UNKNOWN_DELAY_DURATION)
            add("input" to FrameMetrics.INPUT_HANDLING_DURATION)
            add("animation" to FrameMetrics.ANIMATION_DURATION)
            add("layout" to FrameMetrics.LAYOUT_MEASURE_DURATION)
            add("draw" to FrameMetrics.DRAW_DURATION)
            add("sync" to FrameMetrics.SYNC_DURATION)
            add("commands" to FrameMetrics.COMMAND_ISSUE_DURATION)
            add("swap" to FrameMetrics.SWAP_BUFFERS_DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add("gpu" to FrameMetrics.GPU_DURATION)
        }
        return ids.map { (name, id) -> name to metrics.getMetric(id) / NS_PER_MS }
    }

    /** Starts counting [window]'s frames; returns what [Window.removeOnFrameMetricsAvailableListener] takes. */
    internal fun watch(window: Window): Window.OnFrameMetricsAvailableListener {
        handler.post { reset() }
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ -> frame(metrics) }
        window.addOnFrameMetricsAvailableListener(listener, handler)
        return listener
    }
}

/** TV 1.4 (speed): the navigation host's hook: counts the window's frames per screen for [NixieStallLog]. */
@Composable
fun NixieStallWatch(navController: NavController) {
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, navController, lifecycle) {
        val window = view.context.activity()?.window
        val frames = window?.let(NixieStallLog::watch)
        val routes = NavController.OnDestinationChangedListener { _, destination, _ ->
            NixieStallLog.screen(destination.route)
        }
        val life = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> NixieStallLog.hidden()
                Lifecycle.Event.ON_START -> NixieStallLog.visible()
                else -> Unit
            }
        }
        navController.addOnDestinationChangedListener(routes)
        lifecycle.addObserver(life)
        onDispose {
            navController.removeOnDestinationChangedListener(routes)
            lifecycle.removeObserver(life)
            frames?.let { window.removeOnFrameMetricsAvailableListener(it) }
            NixieStallLog.hidden()
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
