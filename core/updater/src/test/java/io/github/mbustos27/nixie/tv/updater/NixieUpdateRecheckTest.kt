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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** tv103: the check again when Nixie comes to the front, after the process kept running past [GAP_MS]. */
class NixieUpdateRecheckTest {

    private val candidate = UpdateCandidate(
        AppVersion(1, 0, 1),
        Release("v1.0.1", isDraft = false, isPrerelease = false, assets = emptyList()),
        ReleaseAsset("Nixie-TV-1.0.1.apk", "https://example.invalid/a.apk", 1, "sha256:00"),
    )

    private fun due(
        state: UpdateState,
        lastAt: Long? = 0,
        now: Long = GAP_MS,
        started: Boolean = true,
        auto: Boolean = true,
    ) = NixieUpdateRecheck.due(started, auto, state, lastAt, now)

    @Test
    fun `a check that is old checks again, a fresh one does not`() {
        assertTrue(due(UpdateState.Current(0), lastAt = 0, now = GAP_MS))
        assertTrue(due(UpdateState.Current(0), lastAt = 0, now = 3 * GAP_MS))
        assertFalse(due(UpdateState.Current(0), lastAt = 0, now = GAP_MS - 1))
    }

    @Test
    fun `a known update is looked at again, a newer one may have come`() {
        assertTrue(due(UpdateState.Available(candidate)))
    }

    @Test
    fun `a failed check at start, or none yet, checks again`() {
        assertTrue(due(UpdateState.Failed(UpdateError.Network, null)))
        assertTrue(due(UpdateState.Unchecked, lastAt = null, now = 0))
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
        assertFalse(due(UpdateState.Unchecked, lastAt = null, started = false))
    }
}
