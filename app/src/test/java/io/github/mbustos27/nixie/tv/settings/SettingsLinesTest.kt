// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.settings

import android.app.Application
import android.content.res.Configuration
import io.github.glacier_jellyfin.androidtv.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (QOL pass 2, row 14): the Settings rows whose line only hinted at the setting say what it changes and
 * where, as desktop's do, in every language the nixie flavor ships.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsLinesTest {

    private val app = RuntimeEnvironment.getApplication()

    private fun text(locale: Locale, id: Int): String =
        app.createConfigurationContext(Configuration().apply { setLocale(locale) }).resources.getString(id)

    @Test
    fun `the spotlight rows name the spotlight and where it is, in every language`() {
        for (locale in LOCALES) {
            for (id in listOf(R.string.settings_spot_count_sub, R.string.settings_spot_type_sub)) {
                val line = text(locale, id)
                val home = text(locale, R.string.nav_home)
                assertTrue("$locale: $line", line.contains(home, ignoreCase = true))
            }
            val spotlight = SPOTLIGHT.getValue(locale.language)
            assertTrue(text(locale, R.string.settings_spot_unwatched_sub).contains(spotlight, ignoreCase = true))
        }
    }

    @Test
    fun `the start profile row says what it is, not only where it applies`() {
        for (locale in LOCALES) {
            val line = text(locale, R.string.settings_start_user_sub)
            assertTrue("$locale: $line", line.contains("Nixie"))
        }
        assertEquals(
            "The profile that opens by itself when Nixie starts. Applies to this device, for every profile",
            text(Locale.ENGLISH, R.string.settings_start_user_sub),
        )
    }

    @Test
    fun `the subtitle language row says what is picked`() {
        assertEquals(
            "Subtitles in this language are picked automatically at start when the title has them",
            text(Locale.ENGLISH, R.string.settings_sub_lang_sub),
        )
        for (locale in LOCALES) {
            val line = text(locale, R.string.settings_sub_lang_sub)
            assertTrue("$locale: $line", line.length >= MIN_LINE)
        }
    }

    @Test
    fun `none of the rewritten lines is a fragment any more`() {
        for (locale in LOCALES) {
            for (id in REWRITTEN) {
                val line = text(locale, id)
                assertTrue("$locale: $line", line.length >= MIN_LINE)
            }
        }
    }

    private companion object {
        val LOCALES = listOf(Locale.ENGLISH, Locale.GERMAN, Locale("es"))
        val SPOTLIGHT = mapOf("en" to "spotlight", "de" to "Spotlight", "es" to "destacados")
        val REWRITTEN = listOf(
            R.string.settings_spot_count_sub,
            R.string.settings_spot_unwatched_sub,
            R.string.settings_spot_type_sub,
            R.string.settings_sub_lang_sub,
            R.string.settings_start_user_sub,
        )

        // The shortest of the old lines was 28 characters ("Hides titles already watched").
        const val MIN_LINE = 50
    }
}
