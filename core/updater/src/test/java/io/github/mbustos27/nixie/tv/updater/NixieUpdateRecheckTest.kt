// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.updater

import io.github.glacier_jellyfin.androidtv.core.updater.AppVersion
import io.github.glacier_jellyfin.androidtv.core.updater.Release
import io.github.glacier_jellyfin.androidtv.core.updater.ReleaseAsset
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateCandidate
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateError
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateState
import io.github.mbustos27.nixie.tv.updater.NixieUpdateRecheck.GAP_MS
import io.github.mbustos27.nixie.tv.updater.NixieUpdateRecheck.RETRY_MS
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * tv103: the check again when Nixie comes to the front, after the process kept running past [GAP_MS] since the last
 * check that answered, or [RETRY_MS] since one that failed.
 */
class NixieUpdateRecheckTest {

    private val candidate = UpdateCandidate(
        AppVersion(1, 0, 1),
        Release("v1.0.1", isDraft = false, isPrerelease = false, assets = emptyList()),
        ReleaseAsset("Nixie-TV-1.0.1.apk", "https://example.invalid/a.apk", 1, "sha256:00"),
    )

    private fun due(
        state: UpdateState,
        answeredAt: Long? = 0,
        failedAt: Long? = null,
        now: Long = GAP_MS,
        started: Boolean = true,
        auto: Boolean = true,
    ) = NixieUpdateRecheck.due(started, auto, state, answeredAt, failedAt, now)

    @Test
    fun `a check that answered long ago checks again, a fresh one does not`() {
        assertTrue(due(UpdateState.Current(0), answeredAt = 0, now = GAP_MS))
        assertTrue(due(UpdateState.Current(0), answeredAt = 0, now = 3 * GAP_MS))
        assertFalse(due(UpdateState.Current(0), answeredAt = 0, now = GAP_MS - 1))
    }

    @Test
    fun `a failed check is tried again after a quarter of an hour, not before`() {
        // The check at start failed (no network yet after standby): nothing answered in this process.
        assertFalse(due(UpdateState.Unchecked, answeredAt = null, failedAt = 0, now = RETRY_MS - 1))
        assertTrue(due(UpdateState.Unchecked, answeredAt = null, failedAt = 0, now = RETRY_MS))
        assertTrue(due(UpdateState.Failed(UpdateError.Network, null), answeredAt = null, failedAt = 0, now = RETRY_MS))
        // A failure after an answer does not restart the 6 hours: only the retry wait applies on top of them.
        assertFalse(due(UpdateState.Current(0), answeredAt = 0, failedAt = GAP_MS - 1, now = GAP_MS))
        assertTrue(due(UpdateState.Current(0), answeredAt = 0, failedAt = GAP_MS - 1, now = GAP_MS - 1 + RETRY_MS))
    }

    @Test
    fun `a known update is looked at again, a newer one may have come`() {
        assertTrue(due(UpdateState.Available(candidate)))
    }

    @Test
    fun `no check yet in this process checks`() {
        assertTrue(due(UpdateState.Unchecked, answeredAt = null, failedAt = null, now = 0))
    }

    @Test
    fun `nothing under way or downloaded is dropped`() {
        assertFalse(due(UpdateState.Checking))
        assertFalse(due(UpdateState.Downloading(candidate, 10)))
        assertFalse(due(UpdateState.Ready(candidate)))
        assertFalse(due(UpdateState.Installing(candidate)))
        assertFalse(due(UpdateState.Failed(UpdateError.Install, candidate)))
    }

    @Test
    fun `off, or before the check at start, nothing is asked`() {
        assertFalse(due(UpdateState.Current(0), auto = false))
        assertFalse(due(UpdateState.Unchecked, answeredAt = null, started = false))
    }
}
