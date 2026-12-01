// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.updater

import io.github.glacier_jellyfin.androidtv.core.updater.UpdateState

/**
 * Nixie (tv103): the check for updates when Nixie comes back to the screen.
 *
 * Glacier's updater checks once per process ([io.github.glacier_jellyfin.androidtv.core.updater.UpdateManager.start]).
 * A TV keeps an app's process for days, frozen in the background (the owner's box: one process for 46 hours and
 * counting), and opening Nixie from the home screen only resumes it. So "a check at every start" was a check at every
 * process start: v1.0.1 was on GitHub for 21 hours and the box never asked. Now, each time Nixie comes to the front, it
 * checks again once the last check that answered is [GAP_MS] old, as the check at start would have; a check that
 * failed (no network yet after standby, say) is tried again on coming back after [RETRY_MS].
 */
object NixieUpdateRecheck {

    /** How old the last check that answered may be before Nixie coming to the front checks again. */
    const val GAP_MS = 6 * 60 * 60 * 1000L

    /** After a failed check, coming to the front tries again once this much has passed. */
    const val RETRY_MS = 15 * 60 * 1000L

    /**
     * Whether coming to the front checks again: after the check at start was made or skipped ([started]), with the
     * automatic check on, not in the middle of a download or an installation (nor with one downloaded or failed:
     * a check would drop it); [GAP_MS] after the last check that answered ([answeredAt], null for none in this
     * process), and [RETRY_MS] after the last one that failed ([failedAt]). Times are the device's uptime, so a clock
     * change never counts.
     */
    fun due(
        started: Boolean,
        autoCheck: Boolean,
        state: UpdateState,
        answeredAt: Long?,
        failedAt: Long?,
        now: Long,
    ): Boolean {
        if (!started || !autoCheck) return false
        val idle = when (state) {
            UpdateState.Unchecked, is UpdateState.Current, is UpdateState.Available -> true
            is UpdateState.Failed -> state.candidate == null
            UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Ready, is UpdateState.Installing -> false
        }
        val answeredLongAgo = answeredAt == null || now - answeredAt >= GAP_MS
        val failedLongAgo = failedAt == null || now - failedAt >= RETRY_MS
        return idle && answeredLongAgo && failedLongAgo
    }
}
