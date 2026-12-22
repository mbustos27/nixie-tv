// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EarlyEndTest {

    private val episode = 42 * 60_000L

    @Test
    fun `a stream that stops in the middle is opened again`() {
        assertTrue(EarlyEnd.shouldReopen(positionMs = 20 * 60_000L, runtimeMs = episode, reopens = 0))
        assertTrue(EarlyEnd.shouldReopen(positionMs = 20 * 60_000L, runtimeMs = episode, reopens = 2))
    }

    @Test
    fun `three tries and it counts as an ending`() {
        assertFalse(EarlyEnd.shouldReopen(positionMs = 20 * 60_000L, runtimeMs = episode, reopens = 3))
    }

    @Test
    fun `an ending near the runtime is a real ending`() {
        assertFalse(EarlyEnd.shouldReopen(episode - 30_000, episode, reopens = 0))
        assertFalse(EarlyEnd.shouldReopen(episode, episode, reopens = 0))
    }

    @Test
    fun `without a runtime nothing is reopened`() {
        assertFalse(EarlyEnd.shouldReopen(1_000, null, reopens = 0))
        assertFalse(EarlyEnd.shouldReopen(1_000, 0, reopens = 0))
    }
}
