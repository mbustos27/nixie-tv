// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoadRetryTest {

    @Test
    fun `a list that loads late still arrives`() = runTest {
        var calls = 0
        val answer = loadWithRetries(listOf(2_000L, 6_000L)) {
            if (++calls < 3) throw IOException("late") else "episodes"
        }
        assertEquals("episodes", answer)
        assertEquals(3, calls)
        assertEquals(8_000L, currentTime)
    }

    @Test
    fun `gives up after the last wait and says why`() = runTest {
        var calls = 0
        var failure: Exception? = null
        val answer = loadWithRetries<String>(listOf(1_000L), onFailure = { failure = it }) {
            calls++
            throw IOException("down")
        }
        assertNull(answer)
        assertEquals(2, calls)
        assertEquals("down", failure?.message)
    }
}
