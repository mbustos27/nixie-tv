// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1 (F, found on the emulator against the QA Silo): "Who's watching" said "http://… · Jellyfin 0a631fb9 · Nixie …"
 * for a Silo server. Its line names Silo in every language; a Jellyfin server's is as it was. Settings' server kind and
 * "remove this profile" line too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SiloServerLineTest {
    private val silo =
        StoredServer("s", "Home Silo", "http://silo.invalid", "0a631fb9", 1, siloUrl = "http://silo.invalid")
    private val jellyfin = StoredServer("j", "Home", "http://jf.invalid", "12.4.0", 1)

    private fun line(server: StoredServer, language: String): String {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        return base.createConfigurationContext(config)
            .getString(SiloServerLine.of(server), server.address, server.version, "1.1.0")
    }

    @Test
    fun `a Silo server's line names Silo, never Jellyfin, and a Jellyfin server's is unchanged`() {
        for (language in listOf("en", "de", "es")) {
            val text = line(silo, language)
            assertEquals(language, "http://silo.invalid · Silo 0a631fb9 · Nixie 1.1.0", text)
            assertFalse(language, text.contains("Jellyfin"))
        }
        assertEquals("http://jf.invalid · Jellyfin 12.4.0 · Nixie 1.1.0", line(jellyfin, "en"))
    }

    @Test
    fun `Settings name Silo on a Silo profile, About never says Jellyfin, and Jellyfin keeps its words`() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        for (language in listOf("en", "de", "es")) {
            val config = Configuration(base.resources.configuration)
            config.setLocale(Locale.forLanguageTag(language))
            val context = base.createConfigurationContext(config)
            for (id in listOf(SiloWords.serverKind(true), SiloWords.removeSub(true))) {
                val text = context.getString(id)
                assertFalse("$language: $text", text.contains("Jellyfin"))
                assertTrue("$language: $text", text.contains("Silo"))
            }
            // About on a Silo profile: what Nixie is (a media server client) with no Jellyfin in Nixie's own words; the
            // Glacier credit keeps its upstream link whole (attribution, a GPL fork's source pointer)
            val about = context.getString(SiloWords.aboutSub(true))
            assertTrue("$language: $about", about.contains("Nixie for TV") && about.contains(GLACIER_LINK))
            assertFalse("$language: $about", about.replace(GLACIER_LINK, "").contains("Jellyfin"))
            assertTrue(context.getString(SiloWords.removeSub(false)).contains("Jellyfin"))
            assertTrue(context.getString(SiloWords.aboutSub(false)).contains("Jellyfin"))
        }
        assertEquals("Jellyfin", base.getString(SiloWords.serverKind(false)))
    }

    private companion object {
        /** Glacier's credit: its name and its upstream repository, kept whole on every profile. */
        const val GLACIER_LINK = "github.com/Glacier-Jellyfin/glacier-androidtv"
    }
}
