// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.trailer

import android.app.Application
import android.content.pm.PackageManager
import io.github.glacier_jellyfin.androidtv.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * tv103 review: Nixie's TMDB token goes into the release build only (app/build.gradle.kts). The unit tests run on the
 * debug build, which takes it only with -Pnixie.tmdbInDev=true, an opt-in for a build put on an emulator by hand and
 * never for the tests: so no test, and no check against a fake server's made-up TMDB ids, can reach TMDB with it, even
 * on a PC where NIXIE_TMDB_TOKEN is set.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TmdbTokenScopeTest {

    @Test
    fun `the tests' build carries no TMDB token, so its lookup is off`() {
        assertTrue("the JVM tests run on ${BuildConfig.BUILD_TYPE}, not debug", BuildConfig.DEBUG)
        assertEquals("", BuildConfig.NIXIE_TMDB_TOKEN)
        assertFalse(TmdbTrailerLookup(BuildConfig.NIXIE_TMDB_TOKEN).enabled)
    }

    @Test
    fun `the tests' manifest says the lookup is off`() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
        assertEquals("off", info.metaData?.getString(MARKER))
    }

    private companion object {
        /** What tools/release-check reads in a release ("on"). */
        const val MARKER = "io.github.mbustos27.nixie.tv.TMDB_TRAILERS"
    }
}
