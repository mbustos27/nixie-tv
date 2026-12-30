// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.player.DisplayModeSpec
import io.github.glacier_jellyfin.androidtv.player.pickDisplayMode
import io.github.glacier_jellyfin.androidtv.player.refreshText
import java.lang.ref.WeakReference

/**
 * TV 1.5.3 (the owner: "a black flash every time I leave a show"): Match frame rate's picture mode, kept past the
 * player. Glacier handed the mode back the moment the player left, so every exit was an HDMI mode change (a black
 * screen), and the next episode's start another one.
 *
 * - **Leaving the player** keeps the video's mode for [graceMs]. A video that starts within that time and fits the
 *   held mode changes nothing; one that needs another mode switches once, straight to it; one that fits the TV's own
 *   mode gives that back. With nothing in time, the TV's own mode comes back, once.
 * - **Inside the player** (the next episode) the mode stays while the next title's frame rate is not known yet.
 * - **The TV's own mode comes back at once** when the app leaves the screen or the TV goes to standby ([stopped]) and
 *   when the setting changes ([settingChanged]) or a player opens with it off. A player still showing when the app
 *   comes back asks for its mode again ([started]), after [backMs]: the launcher may have opened another title,
 *   whose player then asks for its own (TV 1.5.4: the old film's mode came first, one black screen more).
 * - **Another kind of playback** (Live TV, a trailer, music) gives the TV's own mode back as it starts ([giveBack]), not
 *   in the middle of it when the time runs out (TV 1.5.4).
 *
 * One log line per decision, with rates only. The price: for [graceMs] after a video, Nixie's own pages are drawn at
 * the video's rate (24 Hz after a film), so their motion is less smooth for that time.
 */
internal class DisplayModeHold(
    private val graceMs: Long = GRACE_MS,
    private val backMs: Long = BACK_MS,
    /** Runs the block after so many ms; the answer cancels it. */
    private val later: (Long, () -> Unit) -> () -> Unit,
    private val log: (String) -> Unit,
) {
    /** The TV's screen as the app's window sees it; [prefer] 0 hands the choice back to the system. */
    interface Screen {
        val mode: DisplayModeSpec
        val modes: List<DisplayModeSpec>
        fun prefer(id: Int)
    }

    private class Wanted(
        val owner: Any,
        val screen: Screen,
        val fps: Float?,
        val enabled: Boolean,
    )

    private var screen: Screen? = null

    /** The TV's own mode, from before the first switch; null while nothing is held. */
    private var own: DisplayModeSpec? = null
    private var held: DisplayModeSpec? = null
    private var cancel: (() -> Unit)? = null
    private var wanted: Wanted? = null
    private var away = false

    /** The app just came back: the player that showed gets its mode when this runs out ([started]). */
    private var back: (() -> Unit)? = null

    /**
     * The TV's own mode and the video's mode just given back for it: for [SETTLE_MS] after that, a screen that still
     * reports the video's mode is read as its own (the review, F2: the reading lags a mode change).
     */
    private var settling: Pair<DisplayModeSpec, DisplayModeSpec>? = null
    private var settled: (() -> Unit)? = null

    /**
     * The player [owner] shows a video of [fps] (null: not known yet) on [screen], with the setting [enabled] or not.
     * The owner is the player's screen: one opened over another is the one that counts from then on ([leave]).
     */
    fun show(
        owner: Any,
        screen: Screen,
        fps: Float?,
        enabled: Boolean,
    ) {
        // the same ask again (the player drawn again) decides nothing new
        val last = wanted
        val same = last != null && last.owner === owner && last.screen === screen && last.fps == fps &&
            last.enabled == enabled
        wanted = Wanted(owner, screen, fps, enabled)
        if (!same || cancel != null) apply(screen, fps, enabled)
    }

    private fun apply(
        screen: Screen,
        fps: Float?,
        enabled: Boolean,
    ) {
        stopClock()
        stopBack()
        if (away) return
        this.screen = screen
        val now = held
        when {
            !enabled -> restore("Match frame rate is off")

            // not known yet: what is held stays
            fps == null -> Unit

            else -> {
                val from = own ?: ownMode(screen)
                val target = pickDisplayMode(screen.modes, from, fps)
                when {
                    target == null -> restore("$fps fps fits it")

                    target.id == now?.id -> log(
                        "Kept ${refreshText(target.refreshRate)} for $fps fps: held since the last video",
                    )

                    else -> {
                        own = from
                        held = target
                        val size = "${target.width}x${target.height}"
                        val straight = now?.let { " (straight from ${refreshText(it.refreshRate)})" }.orEmpty()
                        log("Switching to $size ${refreshText(target.refreshRate)} for $fps fps$straight")
                        screen.prefer(target.id)
                    }
                }
            }
        }
    }

    // the TV's own mode: what it reports, unless that is still the video's mode it was just asked to leave
    private fun ownMode(screen: Screen): DisplayModeSpec {
        val read = screen.mode
        val last = settling ?: return read
        return if (read.id == last.second.id) last.first else read
    }

    /**
     * The player [owner] left the screen. Not the one showing (another player opened over it and plays, the review
     * F1): nothing is held on a clock under a video that plays.
     */
    fun leave(owner: Any) {
        if (wanted?.let { it.owner !== owner } == true) return
        wanted = null
        stopBack()
        val now = held ?: return
        if (away) return
        stopClock()
        val seconds = graceMs / MS
        log("Holding ${refreshText(now.refreshRate)} for $seconds s after the player closed")
        cancel = later(graceMs) {
            cancel = null
            restore("no video started within $seconds s")
        }
    }

    /** The app left the screen (another app, the launcher, standby). */
    fun stopped() {
        away = true
        stopBack()
        restore("the app left the screen")
    }

    /** The app is on the screen again: a player still showing after [backMs] gets its mode back. */
    fun started() {
        away = false
        if (wanted == null) return
        stopBack()
        back = later(backMs) {
            back = null
            wanted?.let { apply(it.screen, it.fps, it.enabled) }
        }
    }

    /** Something that asks for no mode of its own starts to play: a mode held for the next video goes back now. */
    fun giveBack() {
        wanted = null
        stopBack()
        restore("Live TV, a trailer or music starts")
    }

    /** Match frame rate was switched in Settings. */
    fun settingChanged() = restore("Match frame rate was changed")

    private fun stopBack() {
        back?.invoke()
        back = null
    }

    private fun stopClock() {
        cancel?.invoke()
        cancel = null
    }

    private fun restore(why: String) {
        stopClock()
        val mine = own
        if (held == null || mine == null) return
        settling = mine to checkNotNull(held)
        settled?.invoke()
        settled = later(SETTLE_MS) {
            settled = null
            settling = null
        }
        held = null
        own = null
        log("Restored ${refreshText(mine.refreshRate)}: $why")
        screen?.prefer(0)
    }

    companion object {
        /** How long the video's mode stays after the player closed: long enough to pick the next title. */
        const val GRACE_MS = 12_000L

        /** How long a player that shows again waits for its mode: a title the launcher asked for is open by then. */
        const val BACK_MS = 1_500L

        /** How long after a mode change the TV's report of its mode is not relied on. */
        const val SETTLE_MS = 5_000L
        private const val MS = 1_000L
    }
}

/** TV 1.5.3: the app's one [DisplayModeHold], on the activity's window (FrameRateMatch's and Settings' hooks). */
internal object NixieFrameRate {
    private const val TAG = "FrameRate"
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val hold = DisplayModeHold(
        later = { ms, run ->
            val task = Runnable(run)
            handler.postDelayed(task, ms)
            val cancel = { handler.removeCallbacks(task) }
            cancel
        },
        log = { Log.i(TAG, it) },
    )
    private var window: WindowScreen? = null

    private class WindowScreen(activity: Activity) : DisplayModeHold.Screen {
        val activity = WeakReference(activity)

        private fun Display.Mode.spec() = DisplayModeSpec(modeId, physicalWidth, physicalHeight, refreshRate)

        private val display get() = activity.get()?.let(ContextCompat::getDisplayOrDefault)

        override val mode: DisplayModeSpec get() = display?.mode?.spec() ?: DisplayModeSpec(0, 0, 0, 0f)
        override val modes: List<DisplayModeSpec> get() = display?.supportedModes?.map { it.spec() }.orEmpty()

        override fun prefer(id: Int) {
            val window = activity.get()?.window ?: return
            if (window.attributes.preferredDisplayModeId != id) {
                window.attributes = window.attributes.apply { preferredDisplayModeId = id }
            }
        }
    }

    private fun screenOf(activity: Activity): WindowScreen {
        window?.takeIf { it.activity.get() === activity }?.let { return it }
        (activity as? LifecycleOwner)?.lifecycle?.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) = hold.stopped()

                override fun onStart(owner: LifecycleOwner) = hold.started()
            },
        )
        return WindowScreen(activity).also { window = it }
    }

    /**
     * Glacier's MatchFrameRate, with the mode held past the player: asks the TV for a picture mode that suits [fps]
     * while this is shown. Always true: Glacier's own switch below it is not run.
     */
    @Composable
    fun matches(fps: Float?, enabled: Boolean): Boolean {
        val activity = LocalActivity.current ?: return true
        val owner = remember { Any() }
        SideEffect { hold.show(owner, screenOf(activity), fps, enabled) }
        DisposableEffect(activity) { onDispose { hold.leave(owner) } }
        return true
    }

    /** Live TV's and the trailer's screens: a mode held after a film goes back as they open ([DisplayModeHold.giveBack]). */
    @Composable
    fun GivesBack() = DisposableEffect(Unit) {
        giveBack()
        onDispose { }
    }

    /** Music starts to play; on the main thread, as its player. */
    fun giveBack() = hold.giveBack()

    /** Settings: Match frame rate was switched. */
    fun settingChanged() = hold.settingChanged()
}
