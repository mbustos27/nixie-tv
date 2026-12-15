// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

/**
 * "Still watching?": how many episodes in a row, or how long without a press, before the player asks. Pure (no clock
 * of its own, no player, no settings), and the same semantics as desktop's `StillWatchingRule` (owner, 2026-12-15):
 * - ask after [Limits.episodes] (3) episodes in a row or [Limits.quietMs] (2.5 hours) without a press;
 * - an episode counts when it plays: the first one is 1, each one that starts by itself adds 1;
 * - any press resets it: the episode on the screen counts as 1 again and the quiet time starts over;
 * - it asks only at an episode's end, never for a film, never with the switch off.
 */
class StillWatchingRule(val limits: Limits = Limits()) {

    data class Limits(
        val episodes: Int = 3,
        val quietMs: Long = 9_000_000, // 2.5 hours
        val promptMs: Long = 30_000,
    )

    /** Episodes counted since the last press (the one on the screen included). */
    var episodes = 0
        private set

    private var quietSince: Long? = null

    /** An episode began; [byItself]: the player started it, false: the viewer chose it (or it is the first). */
    fun episodeStarted(byItself: Boolean, now: Long) {
        if (byItself && quietSince != null) {
            episodes++
            return
        }
        episodes = 1
        quietSince = now
    }

    /** Any press. */
    fun input(now: Long) {
        if (quietSince == null) return
        episodes = minOf(episodes, 1)
        quietSince = now
    }

    /** A film, or playback ending: nothing is counted any more. */
    fun reset() {
        episodes = 0
        quietSince = null
    }

    /** The viewer answered Continue: the count starts again with the episode that plays now. */
    fun continued(now: Long) {
        episodes = 0
        quietSince = now
    }

    /** Whether to ask at this episode's end. */
    fun due(
        enabled: Boolean,
        isEpisode: Boolean,
        now: Long,
    ): Boolean {
        val since = quietSince ?: return false
        return enabled && isEpisode && episodes > 0 && (episodes >= limits.episodes || now - since >= limits.quietMs)
    }
}
