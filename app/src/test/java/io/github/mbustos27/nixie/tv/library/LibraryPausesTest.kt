// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.app.Application
import io.github.glacier_jellyfin.androidtv.library.LibraryViewModel
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException
import io.github.mbustos27.nixie.tv.library.NixieLibraryStop.Why
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.5.4 (parity with desktop 1.23.8 to 1.23.10): a library waits out the pause the server asks for and goes on, keeps
 * what is loaded when it stops, says why, and Load the rest goes on from there.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LibraryPausesTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val bed = LibraryPauseBed()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Longer than a page waits by itself (NixieLibraryPauses.WAIT_MOST_MS). */
    private val longPause = 200

    private fun pause(seconds: Int) = SiloError(SiloFailure.Busy, 429, retryAfterMs = seconds * 1_000L)

    private fun opened(): LibraryViewModel = bed.model(dispatcher).also {
        scheduler.runCurrent()
        bed.asked.clear()
    }

    @Test
    fun `a pause past the client's own ten seconds is waited out, then the same page asked once more`() {
        val model = opened()
        bed.failures += pause(45)
        model.loadMore()
        scheduler.runCurrent()
        assertNotNull("the page says that it waits", model.state.value.nixieWaitUntil)
        assertFalse(model.state.value.failed)
        scheduler.advanceTimeBy(44_900)
        assertEquals("not asked before the pause is over", listOf(70), bed.asked)
        scheduler.advanceTimeBy(1_000)
        scheduler.runCurrent()
        assertEquals(listOf(70, 70), bed.asked)
        assertEquals(140, model.state.value.items.size)
        assertNull(model.state.value.nixieWaitUntil)
        assertFalse(model.state.value.failed)
    }

    @Test
    fun `Jellyfin's Retry-After is waited out as well`() {
        val model = opened()
        bed.failures += ServerBusyException(503, 20)
        model.loadMore()
        scheduler.advanceTimeBy(21_000)
        assertEquals(140, model.state.value.items.size)
    }

    @Test
    fun `a longer pause stops the list with its time, and Load the rest goes on from what is loaded`() {
        val model = opened()
        bed.failures += pause(300)
        model.loadMore()
        scheduler.runCurrent()
        val stopped = model.state.value
        assertTrue(stopped.failed)
        assertEquals(70, stopped.items.size)
        assertEquals(Why.Paused, stopped.nixieStop?.why)
        assertNotNull(stopped.nixieStop?.until)

        // asked while 5 minutes are still to go: waited for, never sent early
        bed.failures += pause(290)
        model.retry()
        scheduler.runCurrent()
        assertEquals("what is loaded stays", 70, model.state.value.items.size)
        assertNotNull(model.state.value.nixieWaitUntil)
        scheduler.advanceTimeBy(289_000)
        assertEquals(listOf(70, 70), bed.asked)
        scheduler.advanceTimeBy(2_000)
        assertEquals("never from the top", listOf(70, 70, 70), bed.asked)
        assertEquals(140, model.state.value.items.size)
        assertNull(model.state.value.nixieStop)
    }

    @Test
    fun `a server that keeps asking for pauses is asked at most four times for a page`() {
        val model = opened()
        repeat(9) { bed.failures += pause(30) }
        model.loadMore()
        scheduler.advanceTimeBy(600_000)
        assertEquals(4, bed.asked.size)
        assertEquals(Why.Paused, model.state.value.nixieStop?.why)
        assertEquals(70, model.state.value.items.size)
    }

    @Test
    fun `a title watched while the list waits is read again once the waiting page is in`() {
        val model = opened()
        bed.failures += pause(60)
        model.loadMore()
        scheduler.runCurrent()
        bed.played.tryEmit(LibraryPauseBed.film(3).id)
        scheduler.runCurrent()
        assertEquals("nothing is asked during the pause", listOf(70), bed.asked)
        scheduler.advanceTimeBy(61_000)
        assertEquals("the page, then what is loaded again in place", listOf(70, 70, 0), bed.asked)
        assertEquals(140, model.state.value.items.size)
    }

    @Test
    fun `a new list ends the old one's wait`() {
        val model = opened()
        bed.failures += pause(60)
        model.loadMore()
        scheduler.runCurrent()
        model.toggleUnwatchedOnly()
        scheduler.runCurrent()
        assertNull(model.state.value.nixieWaitUntil)
        scheduler.advanceTimeBy(70_000)
        assertEquals("the old page is not asked again", listOf(70, 0), bed.asked)
    }

    @Test
    fun `with nothing loaded Try again starts at the top`() {
        bed.failures += IOException("away")
        val model = bed.model(dispatcher)
        scheduler.runCurrent()
        assertEquals(Why.Unreachable, model.state.value.nixieStop?.why)
        model.retry()
        scheduler.runCurrent()
        assertEquals(listOf(0, 0), bed.asked)
        assertEquals(70, model.state.value.items.size)
    }

    // TV 1.5.5 (finding E of 1.5.4): after a jump, the titles above it that didn't load.

    private fun jumped(): LibraryViewModel = opened().also { model ->
        model.jumpToLetter('F', 7)
        scheduler.runCurrent()
        assertTrue("the list starts further down: ${model.state.value.offset}", model.state.value.offset > 0)
        scheduler.advanceTimeBy(60_000)
    }

    @Test
    fun `titles above that didn't load are asked for again, and never stop the list below`() {
        val model = jumped()
        bed.asked.clear()
        val from = model.state.value.offset
        bed.failures += IOException("away")
        model.loadBefore(7)
        scheduler.runCurrent()
        val failed = model.state.value
        assertEquals(Why.Unreachable, failed.nixieAbove?.why)
        assertFalse("the list itself goes on", failed.failed)
        assertEquals(from, failed.offset)

        model.loadBefore(7)
        scheduler.runCurrent()
        assertEquals("not with every key", 1, bed.asked.size)

        scheduler.advanceTimeBy(3_100)
        model.loadBefore(7)
        scheduler.runCurrent()
        assertTrue("above: ${model.state.value.offset}", model.state.value.offset < from)
        assertNull(model.state.value.nixieAbove)
    }

    @Test
    fun `the notice above stays as long as nothing is asked there, though the list below goes on`() {
        val model = jumped()
        bed.failures += IOException("away")
        model.loadBefore(7)
        scheduler.runCurrent()
        val before = model.state.value.items.size
        model.loadMore()
        scheduler.runCurrent()
        assertTrue("the list below goes on", model.state.value.items.size > before)
        assertEquals("still said", Why.Unreachable, model.state.value.nixieAbove?.why)
        scheduler.advanceTimeBy(3_100)
        assertNull("and gone once it is asked again", model.state.value.nixieAbove)
    }

    @Test
    fun `a pause too long to wait out above holds the titles below too, which come once it is over`() {
        val model = jumped()
        val before = model.state.value.items.size
        bed.asked.clear()
        bed.failures += pause(longPause)
        model.loadBefore(7)
        scheduler.runCurrent()
        assertEquals(Why.Paused, model.state.value.nixieAbove?.why)
        model.loadMore()
        scheduler.advanceTimeBy(longPause * 1_000L - 1_000)
        assertEquals("nothing is asked in the pause", 1, bed.asked.size)
        scheduler.advanceTimeBy(5_000)
        assertEquals(2, bed.asked.size)
        assertTrue(model.state.value.items.size > before)
        assertNull(model.state.value.nixieAbove)
    }

    @Test
    fun `a pause too long to wait out below holds the titles above too`() {
        val model = jumped()
        val from = model.state.value.offset
        bed.asked.clear()
        bed.failures += pause(longPause)
        model.loadMore()
        scheduler.runCurrent()
        assertTrue(model.state.value.failed)
        model.loadBefore(7)
        scheduler.runCurrent()
        assertEquals("nothing is asked in the pause", 1, bed.asked.size)
        scheduler.advanceTimeBy(longPause * 1_000L + 5_000)
        model.loadBefore(7)
        scheduler.runCurrent()
        assertTrue(model.state.value.offset < from)
    }

    // TV 1.5.5 (parity with desktop 1.23.11)
    @Test
    fun `from the second pause in a row a page is asked half as large, and full again once one comes at once`() {
        val model = opened()
        repeat(2) { bed.failures += pause(30) }
        model.loadMore()
        scheduler.advanceTimeBy(62_000)
        assertEquals("the page's two halves", listOf(70, 70, 35, 35), bed.limits.takeLast(4))
        assertEquals(140, model.state.value.items.size)
        model.loadMore()
        scheduler.advanceTimeBy(1_000)
        assertEquals(70, bed.limits.last())
        assertEquals(210, model.state.value.items.size)
    }

    @Test
    fun `the reason is the server's`() {
        fun why(e: Throwable) = NixieLibraryPauses.whyOf(e)
        assertEquals(Why.Refused, why(SiloError(SiloFailure.Refused, 401)))
        assertEquals(Why.Refused, why(InvalidStatusException(403)))
        assertEquals(Why.Gone, why(SiloError(SiloFailure.Other, 404)))
        // TV 1.5.5: a proxy's web page says nothing about the list
        assertEquals(Why.Refused, why(SiloError(SiloFailure.Other, 404, webPage = true)))
        assertEquals(Why.Busy, why(InvalidStatusException(500)))
        assertEquals(Why.Busy, why(ServerBusyException(503, null)))
        assertEquals(Why.Unreachable, why(SiloError(SiloFailure.Unreachable)))
        assertEquals(Why.Outdated, why(SiloError(SiloFailure.UpgradeRequired, 426)))
        assertEquals(Why.Other, why(SiloError(SiloFailure.Malformed, 200)))
    }
}
