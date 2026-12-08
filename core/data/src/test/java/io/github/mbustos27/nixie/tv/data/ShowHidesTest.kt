// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.2 (B8): Hide show from Continue watching and Up next, with an Undo (desktop 1.12's B8 and its lessons): every
 * card of the show leaves both rows at once, the card whose menu hid it stands as its Undo card, Undo puts every card
 * back where it was and sends the DELETE once the hide's answer is in, a failed hide puts back its own cards only, and
 * an Undo is the profile's own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShowHidesTest {

    private class FakeServer : HideServer {
        val calls = mutableListOf<String>()
        var hideAnswer: HideFailure? = null
        var showAnswer: HideFailure? = null

        /** A slow server: while set, each request waits for it before it is answered (with the answer set when asked). */
        var slow: CompletableDeferred<Unit>? = null

        /** Thrown by the next hide instead of an answer (a fault that is no answer of Silo's). */
        var hideThrows: Exception? = null

        override suspend fun hide(card: MediaItem, row: HideRow): HideFailure? {
            calls += "PUT ${row.silo} ${card.title}"
            val answer = hideAnswer
            slow?.await()
            hideThrows?.let { throw it }
            return answer
        }

        override suspend fun show(card: MediaItem, row: HideRow): HideFailure? {
            calls += "DELETE ${row.silo} ${card.title}"
            val answer = showAnswer
            slow?.await()
            return answer
        }
    }

    private fun card(
        title: String,
        show: Long?,
        kind: ItemKind = ItemKind.Episode,
    ) = MediaItem(
        id = UUID.nameUUIDFromBytes(title.toByteArray()),
        kind = kind,
        title = title,
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = null,
        parentTitle = show?.let { "Show $it" },
        seriesId = show?.let { UUID(9, it) },
        seasonNumber = 1,
        episodeNumber = 1,
        progress = 0.5f,
        remainingMinutes = 40,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )

    // Continue watching: a film, Wire 1x2, Severance 1x4; Up next: Wire 1x3, Dark 1x1
    private val film = card("film", null, ItemKind.Movie)
    private val wire2 = card("wire 1x2", 1)
    private val severance4 = card("severance 1x4", 2)
    private val wire3 = card("wire 1x3", 1)
    private val dark1 = card("dark 1x1", 3)
    private val continueWatching = listOf(film, wire2, severance4)
    private val upNext = listOf(wire3, dark1)
    private val wire = UUID(9, 1)
    private val severance = UUID(9, 2)
    private var profile: String? = "s1/anna"

    /** What the home screen's rows were told came back (ShowHides' onBack). */
    private val back = mutableListOf<List<UUID>>()

    private fun TestScope.setup(screen: CoroutineScope = backgroundScope): Pair<FakeServer, ShowHides> {
        val server = FakeServer()
        return server to ShowHides(screen, server, { profile }, calls = backgroundScope, onBack = { back += it })
    }

    private fun ShowHides.rows(asked: Long) =
        visible(HideRow.ContinueWatching, continueWatching, asked) to visible(HideRow.UpNext, upNext, asked)

    private fun TestScope.notices(hides: ShowHides): MutableList<HideNotice> {
        val list = mutableListOf<HideNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { hides.notices.collect { list += it } }
        return list
    }

    @Test
    fun `a hide takes every card of the show out of both rows at once, its own card standing as the Undo card`() =
        runTest {
            val (server, hides) = setup()
            val said = notices(hides)
            val asked = hides.stamp()
            hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
            // At once, before Silo answers: the Wire's Up next card is gone, its Continue watching card is the Undo card.
            assertEquals(listOf(film, wire2, severance4) to listOf(dark1), hides.rows(asked))
            assertEquals(setOf(wire2.id), hides.undoCards())
            assertEquals(listOf<HideNotice>(HideNotice.Hidden("Show 1")), said)
            runCurrent()
            assertEquals(listOf("PUT continue_watching wire 1x2"), server.calls)
            // An answer asked after Silo took it lacks the show: the Undo card still stands in its place.
            assertEquals(
                listOf(film, wire2, severance4) to listOf(dark1),
                hides.visible(HideRow.ContinueWatching, listOf(film, severance4), hides.stamp()) to
                    hides.visible(HideRow.UpNext, listOf(dark1), hides.stamp()),
            )
        }

    @Test
    fun `after its Undo's time the show stays out of answers asked before Silo took it, later ones are Silo's word`() =
        runTest {
            val (_, hides) = setup()
            val before = hides.stamp()
            hides.hide(wire3, HideRow.UpNext, continueWatching, upNext)
            runCurrent()
            advanceTimeBy(ShowHides.UNDO_MS + 1)
            assertTrue(hides.pending.value.isEmpty())
            assertEquals(listOf(film, severance4) to listOf(dark1), hides.rows(before))
            // Played again since, say: Silo lists it again, and that answer stands.
            assertEquals(listOf(wire3, dark1), hides.visible(HideRow.UpNext, listOf(wire3, dark1), hides.stamp()))
        }

    @Test
    fun `Undo puts every card back where it was at once, then sends the same card's DELETE`() = runTest {
        val (server, hides) = setup()
        hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
        runCurrent()
        val askedWhileHidden = hides.stamp()
        val undone = mutableListOf<UUID>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { hides.undone.collect { undone += it } }
        hides.undo(wire)
        assertTrue(hides.undoCards().isEmpty())
        // The answer asked while hidden lacks the show: its cards are put back in their places.
        assertEquals(
            listOf(film, wire2, severance4) to listOf(wire3, dark1),
            hides.visible(HideRow.ContinueWatching, listOf(film, severance4), askedWhileHidden) to
                hides.visible(HideRow.UpNext, listOf(dark1), askedWhileHidden),
        )
        runCurrent()
        assertEquals(listOf("PUT continue_watching wire 1x2", "DELETE continue_watching wire 1x2"), server.calls)
        assertEquals(listOf(wire), undone)
        assertEquals("the home screen's rows follow", listOf(listOf(wire2.id, wire3.id)), back)
        // Answers asked after Silo took the Undo are Silo's own.
        assertEquals(listOf(film, wire2, severance4) to listOf(wire3, dark1), hides.rows(hides.stamp()))
    }

    @Test
    fun `an Undo before Silo answered the hide waits for it, and one of a hide Silo never took sends nothing`() =
        runTest {
            val (server, hides) = setup()
            val slow = CompletableDeferred<Unit>()
            server.slow = slow
            hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
            runCurrent()
            hides.undo(wire)
            runCurrent()
            assertEquals(
                "the DELETE waits for the PUT's answer",
                listOf("PUT continue_watching wire 1x2"),
                server.calls,
            )
            server.slow = null
            slow.complete(Unit)
            runCurrent()
            assertEquals(listOf("PUT continue_watching wire 1x2", "DELETE continue_watching wire 1x2"), server.calls)

            // Silo refuses the next hide, which is undone before the refusal comes: no DELETE, no word of the refusal.
            val said = notices(hides)
            val slow2 = CompletableDeferred<Unit>()
            server.slow = slow2
            server.hideAnswer = HideFailure.Refused
            hides.hide(severance4, HideRow.ContinueWatching, continueWatching, upNext)
            runCurrent()
            hides.undo(severance)
            slow2.complete(Unit)
            runCurrent()
            assertEquals("PUT continue_watching severance 1x4", server.calls.last())
            assertEquals(listOf<HideNotice>(HideNotice.Hidden("Show 2")), said)
            assertEquals(listOf(film, wire2, severance4) to listOf(wire3, dark1), hides.rows(hides.stamp()))
        }

    @Test
    fun `a hide Silo refuses puts back its own cards and says why, and another hide's Undo stays`() = runTest {
        val (server, hides) = setup()
        val said = notices(hides)
        val returned = mutableListOf<Pair<HideRow, UUID>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { hides.returned.collect { returned += it } }
        // Hide the Wire (Silo slow, then refusing), then Severance (taken).
        val slow = CompletableDeferred<Unit>()
        server.slow = slow
        server.hideAnswer = HideFailure.Busy
        hides.hide(wire3, HideRow.UpNext, continueWatching, upNext)
        runCurrent()
        server.slow = null
        server.hideAnswer = null
        hides.hide(severance4, HideRow.ContinueWatching, continueWatching, upNext)
        runCurrent()
        slow.complete(Unit) // the Wire's refusal comes after Severance was hidden
        runCurrent()

        assertEquals(setOf(severance4.id), hides.undoCards())
        assertEquals(
            listOf(
                HideNotice.Hidden("Show 1"),
                HideNotice.Hidden("Show 2"),
                HideNotice.NotHidden("Show 1", HideFailure.Busy),
            ),
            said,
        )
        assertEquals("the card back in its place, by its row", listOf(HideRow.UpNext to wire3.id), returned)
        // The Wire's cards are back; Severance's Undo card stands.
        assertEquals(listOf(film, wire2, severance4) to listOf(wire3, dark1), hides.rows(hides.stamp()))
        hides.undo(severance)
        runCurrent()
        assertEquals("Severance's Undo still works", "DELETE continue_watching severance 1x4", server.calls.last())
    }

    @Test
    fun `an Undo Silo refuses takes the cards out again and says the show stays hidden`() = runTest {
        val (server, hides) = setup()
        val said = notices(hides)
        val asked = hides.stamp()
        server.showAnswer = HideFailure.Unreachable
        hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
        runCurrent()
        hides.undo(wire)
        runCurrent()
        assertEquals(HideNotice.NotShownAgain("Show 1", HideFailure.Unreachable), said.last())
        assertEquals(listOf(film, severance4) to listOf(dark1), hides.rows(asked))
    }

    @Test
    fun `an Undo after a profile switch sends nothing and puts nothing back`() = runTest {
        val (server, hides) = setup()
        val asked = hides.stamp()
        hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
        runCurrent()
        profile = "s1/ben"
        hides.undo(wire)
        runCurrent()
        assertEquals(listOf("PUT continue_watching wire 1x2"), server.calls)
        assertEquals(listOf(film, severance4) to listOf(dark1), hides.rows(asked))
    }

    @Test
    fun `hidden again while its Undo is on its way, the new PUT goes after the DELETE and keeps one card`() = runTest {
        val (server, hides) = setup()
        hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
        runCurrent()
        val slow = CompletableDeferred<Unit>()
        server.slow = slow
        hides.undo(wire)
        runCurrent()
        hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
        runCurrent()
        assertEquals(
            listOf("PUT continue_watching wire 1x2", "DELETE continue_watching wire 1x2"),
            server.calls,
        )
        server.slow = null
        slow.complete(Unit)
        runCurrent()
        assertEquals("PUT continue_watching wire 1x2", server.calls.last())
        assertEquals(setOf(wire2.id), hides.undoCards())
        // Once in the row (as its Undo card), never twice: the row's keys must stay unique.
        assertEquals(listOf(film, wire2, severance4) to listOf(dark1), hides.rows(0))
        assertEquals(
            listOf(film, wire2, severance4),
            hides.visible(HideRow.ContinueWatching, listOf(film, severance4), hides.stamp()),
        )
    }

    @Test
    fun `the requests outlive the screen - an Undo shown working is sent once Home is gone, and the rows follow`() =
        runTest {
            val screen = CoroutineScope(backgroundScope.coroutineContext + Job())
            val (server, hides) = setup(screen)
            val slow = CompletableDeferred<Unit>()
            server.slow = slow
            hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
            runCurrent()
            hides.undo(wire)
            runCurrent()
            screen.cancel() // a profile switch or Quit clears Home's view model
            server.slow = null
            slow.complete(Unit)
            runCurrent()
            assertEquals(listOf("PUT continue_watching wire 1x2", "DELETE continue_watching wire 1x2"), server.calls)
            assertEquals("the home screen's rows get the show back", listOf(listOf(wire2.id, wire3.id)), back)

            // A hide Silo doesn't take, its screen gone meanwhile: the home screen's rows get the show back too.
            val screen2 = CoroutineScope(backgroundScope.coroutineContext + Job())
            val (server2, hides2) = setup(screen2)
            val slow2 = CompletableDeferred<Unit>()
            server2.slow = slow2
            server2.hideAnswer = HideFailure.Refused
            hides2.hide(severance4, HideRow.ContinueWatching, continueWatching, upNext)
            runCurrent()
            screen2.cancel()
            slow2.complete(Unit)
            runCurrent()
            assertEquals(listOf(severance4.id), back.last())
        }

    @Test
    fun `a hide that fails before reaching Silo says nothing was sent, not that Silo didn't answer`() = runTest {
        val (server, hides) = setup()
        val said = notices(hides)
        server.hideThrows = IllegalStateException("no id for the title")
        hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
        runCurrent()
        assertEquals(HideNotice.NotHidden("Show 1", HideFailure.NotSent), said.last())
        assertEquals(continueWatching to upNext, hides.rows(hides.stamp()))
    }

    @Test
    fun `a saved page keeps no card of a show hidden now, whose Undo card stands for it on screen`() = runTest {
        val (_, hides) = setup()
        val asked = hides.stamp() // the rows asked before the hide: Silo's answer still lists the Wire
        hides.hide(wire3, HideRow.UpNext, continueWatching, upNext)
        runCurrent()
        assertEquals(listOf(film, severance4), hides.saved(HideRow.ContinueWatching, continueWatching, asked))
        assertEquals(listOf(dark1), hides.saved(HideRow.UpNext, upNext, asked))
        // On screen its Undo card stands.
        assertEquals(listOf(wire3, dark1), hides.visible(HideRow.UpNext, upNext, asked))
        // Undone: the next page saved has it again.
        hides.undo(wire)
        runCurrent()
        assertEquals(upNext, hides.saved(HideRow.UpNext, upNext, hides.stamp()))
    }

    @Test
    fun `a card with no show, or nobody signed in, hides nothing`() = runTest {
        val (server, hides) = setup()
        hides.hide(film, HideRow.ContinueWatching, continueWatching, upNext)
        profile = null
        hides.hide(wire2, HideRow.ContinueWatching, continueWatching, upNext)
        runCurrent()
        assertEquals(emptyList<String>(), server.calls)
        assertTrue(hides.undoCards().isEmpty())
        assertEquals(continueWatching to upNext, hides.rows(hides.stamp()))
    }
}
