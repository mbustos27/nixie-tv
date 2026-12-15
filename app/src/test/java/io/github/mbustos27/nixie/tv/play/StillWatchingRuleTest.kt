// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StillWatchingRuleTest {

    private val hour = 3_600_000L

    private fun played(vararg byItself: Boolean): StillWatchingRule = StillWatchingRule().also { rule ->
        byItself.forEach { rule.episodeStarted(it, now = 0) }
    }

    @Test
    fun `asks at the end of the third episode in a row`() {
        val rule = StillWatchingRule()
        rule.episodeStarted(byItself = false, now = 0)
        rule.episodeStarted(byItself = true, now = 1_000)
        assertFalse(rule.due(enabled = true, isEpisode = true, now = 2_000))
        rule.episodeStarted(byItself = true, now = 2_000)
        assertEquals(3, rule.episodes)
        assertTrue(rule.due(enabled = true, isEpisode = true, now = 3_000))
    }

    @Test
    fun `asks after two and a half hours without a press`() {
        val rule = played(false)
        assertFalse(rule.due(true, true, now = 2 * hour + 29 * 60_000))
        assertTrue(rule.due(true, true, now = 2 * hour + 30 * 60_000))
    }

    @Test
    fun `a press resets the count and the quiet time`() {
        val rule = played(false, true, true)
        rule.input(now = 2 * hour)
        assertEquals(1, rule.episodes)
        assertFalse(rule.due(true, true, now = 2 * hour + 1))
        assertFalse(rule.due(true, true, now = 4 * hour))
        assertTrue(rule.due(true, true, now = 4 * hour + 30 * 60_000))
    }

    @Test
    fun `an episode the viewer picked starts the count again`() {
        val rule = played(false, true, true)
        rule.episodeStarted(byItself = false, now = 10)
        assertEquals(1, rule.episodes)
    }

    @Test
    fun `never for a film, with the switch off, or before anything played`() {
        assertFalse(StillWatchingRule().due(true, true, now = 100 * hour))
        val rule = played(false, true, true)
        assertFalse(rule.due(enabled = false, isEpisode = true, now = 0))
        assertFalse(rule.due(enabled = true, isEpisode = false, now = 0))
        rule.reset()
        assertFalse(rule.due(true, true, now = 100 * hour))
    }

    @Test
    fun `continue starts the count again with the episode that plays next`() {
        val rule = played(false, true, true)
        rule.continued(now = 5)
        assertFalse(rule.due(true, true, now = 6))
        rule.episodeStarted(byItself = true, now = 6)
        assertEquals(1, rule.episodes)
        assertFalse(rule.due(true, true, now = 7))
    }
}
