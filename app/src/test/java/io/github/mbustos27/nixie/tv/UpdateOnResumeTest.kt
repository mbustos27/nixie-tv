// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv

import android.app.Application
import io.github.glacier_jellyfin.androidtv.core.updater.AppVersion
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateManager
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateState
import io.github.glacier_jellyfin.androidtv.core.updater.UpdaterConfig
import io.github.mbustos27.nixie.tv.updater.NixieUpdateRecheck
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * tv103: why the owner's box never offered 1.0.1. The release's updater checked once per process, and a TV keeps the
 * process for days: reopening Nixie from the home screen only brought the same process to the front. Now coming to the
 * front checks again once the last check is [NixieUpdateRecheck.GAP_MS] old. Driven through the real UpdateManager
 * against a local copy of the release feed, which gains a release while the "process" runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpdateOnResumeTest {

    private lateinit var feed: File
    private var uptime = 1_000_000L

    @Before
    fun setUp() {
        feed = File.createTempFile("releases", ".json")
        feed.writeText(releases("1.0.0"))
    }

    @After
    fun tearDown() {
        feed.delete()
    }

    private fun updater(): UpdateManager = UpdateManager(
        RuntimeEnvironment.getApplication(),
        UpdaterConfig(versionName = "1.0.0", feedUrl = feed.toURI().toString(), autoCheckDefault = true),
    ).also { it.nixieClock = { uptime } }

    @Test
    fun `a release that comes out while the process lives is offered when Nixie comes back after the gap`() {
        val updater = updater()
        updater.start()
        settle(updater)
        assertTrue(updater.state.value is UpdateState.Current)

        // 1.0.1 is published; the TV keeps the same process, and Nixie is opened again an hour later.
        feed.writeText(releases("1.0.1", "1.0.0"))
        uptime += 60 * 60 * 1000L
        updater.onAppResumed()
        settle(updater)
        assertTrue("an hour later nothing is asked", updater.state.value is UpdateState.Current)
        assertNull(updater.prompt.value)

        // The next evening: the check is old, and coming back to Nixie asks again.
        uptime += NixieUpdateRecheck.GAP_MS
        updater.onAppResumed()
        settle(updater)
        val available = updater.state.value as? UpdateState.Available
        assertEquals(AppVersion(1, 0, 1), available?.candidate?.version)
        assertEquals("the home screen's dialog offers it", AppVersion(1, 0, 1), updater.prompt.value?.version)
    }

    @Test
    fun `a check that failed is tried again on coming back after a quarter of an hour, not six hours`() {
        // No network yet after standby: the check at start fails, quietly.
        feed.delete()
        val updater = updater()
        updater.start()
        settle(updater)
        assertEquals(UpdateState.Unchecked, updater.state.value)

        // The network is back and 1.0.1 is out. Five minutes later nothing is asked yet.
        feed.writeText(releases("1.0.1", "1.0.0"))
        uptime += 5 * 60 * 1000L
        updater.onAppResumed()
        settle(updater)
        assertEquals(UpdateState.Unchecked, updater.state.value)

        // A quarter of an hour after the failure, coming back asks again: a failed check started no 6-hour wait.
        uptime += NixieUpdateRecheck.RETRY_MS
        updater.onAppResumed()
        settle(updater)
        assertEquals(AppVersion(1, 0, 1), (updater.state.value as? UpdateState.Available)?.candidate?.version)
    }

    @Test
    fun `with the check at start turned off, coming back asks nothing`() {
        val updater = updater()
        updater.setAutoCheck(false)
        updater.start()
        feed.writeText(releases("1.0.1", "1.0.0"))
        uptime += 2 * NixieUpdateRecheck.GAP_MS
        updater.onAppResumed()
        settle(updater)
        assertEquals(UpdateState.Unchecked, updater.state.value)
    }

    /** Waits for a check under way (the updater's own background scope) to end. */
    private fun settle(updater: UpdateManager) {
        val until = System.currentTimeMillis() + 10_000
        while (updater.state.value == UpdateState.Checking && System.currentTimeMillis() < until) Thread.sleep(20)
    }

    /** The GitHub releases API's shape, newest first, each with Nixie's APK. */
    private fun releases(vararg versions: String): String = versions.joinToString(",", "[", "]") { version ->
        """
        {"tag_name": "v$version", "draft": false, "prerelease": false, "body": "Notes for $version",
         "published_at": "2026-11-28T22:31:37Z",
         "assets": [{"name": "Nixie-TV-$version.apk", "browser_download_url": "https://example.invalid/$version.apk",
                     "size": 1000, "digest": "sha256:00"}]}
        """.trimIndent()
    }
}
