// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Application
import io.github.glacier_jellyfin.androidtv.R
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.4.2: an episode's place in its show is written one way. A walk on a TV found three: "S3 E4 · 5 min left" on a
 * Continue watching card, "S1 · E4 · title" on an Up next card and at the top of Home, "S3 E4" on the buttons and in
 * the card's menu. The form is the one the released app uses most (`nixie_episode_code`: "S3 E4", German "S3 F4",
 * Spanish "T3 E4"); every place asks [episodeCodeText] for it, and the lines that carry more words start with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EpisodeCodeFormTest {

    private fun inLanguage(language: String): android.content.res.Resources {
        RuntimeEnvironment.setQualifiers(language)
        return RuntimeEnvironment.getApplication().resources
    }

    @Test
    fun `the code is two letters and two numbers with one space, in every language`() {
        assertEquals("S3 E4", inLanguage("en").getString(R.string.nixie_episode_code, 3, 4))
        assertEquals("S3 F4", inLanguage("de").getString(R.string.nixie_episode_code, 3, 4))
        assertEquals("T3 E4", inLanguage("es").getString(R.string.nixie_episode_code, 3, 4))
    }

    @Test
    fun `every line that names an episode by season and number starts from the same code`() {
        for (language in LANGUAGES) {
            val resources = inLanguage(language)
            val code = resources.getString(R.string.nixie_episode_code, 3, 4)
            val lines = mapOf(
                "episode_minutes_left" to resources.getString(R.string.episode_minutes_left, 3, 4, 5),
                "nixie_next_episode_line" to resources.getString(R.string.nixie_next_episode_line, 3, 4),
                "hero_resume_episode" to resources.getString(R.string.hero_resume_episode, 3, 4),
                "nixie_episode_code_range" to resources.getString(R.string.nixie_episode_code_range, 3, 4, 5),
            )
            for ((name, line) in lines) {
                assertTrue("$language: $name reads '$line', which does not hold '$code'", code in line)
            }
        }
    }

    @Test
    fun `no screen writes the dotted form any more`() {
        // Glacier's own string "S%1$d · E%2$d" stays in its file (an upstream merge stays plain); nothing reads it.
        val sources = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java") }.first { it.isDirectory }
        val users = sources.walkTopDown().filter { it.extension == "kt" }
            .filter { "R.string.episode_short" in it.readText() }.map { it.name }.toList()
        assertEquals("these still write \"S1 · E4\"", emptyList<String>(), users)
    }

    private companion object {
        val LANGUAGES = listOf("en", "de", "es")
    }
}
