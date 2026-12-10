// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.settings

import android.app.Application
import android.content.res.Configuration
import io.github.glacier_jellyfin.androidtv.R
import io.github.mbustos27.nixie.tv.silo.SiloWords
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `the Home entry's line names Home's rows, no spotlight Nixie's Home does not have`() {
        // The review (1.1.1): "Spotlight and your rows" was left on the Home entry of the top bar's settings.
        for (locale in LOCALES) {
            val line = text(locale, R.string.settings_nav_home_sub)
            assertFalse("$locale: $line", SPOTLIGHT.containsMatchIn(line))
            assertTrue("$locale: $line", line.contains(text(locale, R.string.home_continue_watching)))
        }
    }

    @Test
    fun `no Settings line a Silo profile sees names Jellyfin`() {
        val silo = listOf(
            SiloWords.serverKind(onSilo = true),
            SiloWords.removeSub(onSilo = true),
            SiloWords.aboutSub(onSilo = true),
            SiloWords.removeBody(onSilo = true, hasCopy = false),
            SiloWords.removeBody(onSilo = true, hasCopy = true),
        ) + REWRITTEN + R.string.settings_nav_home_sub
        for (locale in LOCALES) {
            for (id in silo) {
                // Glacier's address in About's credit (github.com/Glacier-Jellyfin/...) is the GPL credit, not a name.
                val line = text(locale, id).replace(LINK, "")
                assertFalse("$locale: $line", line.contains("Jellyfin", ignoreCase = true))
            }
        }
        // The check sees the word where it is: a Jellyfin profile's line still names its server.
        assertTrue(text(Locale.ENGLISH, SiloWords.removeSub(onSilo = false)).contains("Jellyfin"))
    }

    private companion object {
        /** "Spotlight" (en, de) and "Destacados" (es), Glacier's words for the spotlight. */
        val SPOTLIGHT = Regex("spotlight|destacad", RegexOption.IGNORE_CASE)

        /** A web address, as About's credit to Glacier writes it. */
        val LINK = Regex("""github\.com/\S+""")

        val LOCALES = listOf(Locale.ENGLISH, Locale.GERMAN, Locale("es"))
        val REWRITTEN = listOf(
            R.string.settings_sub_lang_sub,
            R.string.settings_start_user_sub,
        )

        // The old lines were fragments of under 50 characters.
        const val MIN_LINE = 50
    }
}
