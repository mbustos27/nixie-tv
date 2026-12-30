// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** TV 1.2 (B8): Home's two rows a show is hidden from, as Silo's home dismissals name them (`surface`). */
enum class HideRow(val silo: String) {
    ContinueWatching("continue_watching"),
    UpNext("next_up"),
}

/** TV 1.2 (B8): why a hide or its Undo wasn't taken, as Home's words say it. */
enum class HideFailure {
    /** Silo answered no (a 4xx). */
    Refused,

    /** Silo asked for a pause longer than Nixie waits. */
    Busy,

    /** No answer, or the connection broke. */
    Unreachable,

    /** Silo answered with a fault of its own (a 5xx). */
    Problem,

    /**
     * Nothing was sent: the title has no id Silo knows, nobody is signed in to Silo, or the request couldn't be made
     * (desktop's "not sent" words: never "Silo refused it" or "didn't answer" for what Silo never saw).
     */
    NotSent,

    /** TV 1.5.4: Silo no longer has the title (404 or 410): not a refusal. */
    Gone,
}

/**
 * TV 1.2 (B8): the server side of a hide; `SiloHideServer` (Silo's home dismissals) is the real one. Each answers null
 * when the server took it, else why not.
 */
interface HideServer {
    /** Hides [card]'s show from both rows, asked of [row] (the row the card is on). */
    suspend fun hide(card: MediaItem, row: HideRow): HideFailure?

    /** Shows it again: the hide's own `DELETE`. */
    suspend fun show(card: MediaItem, row: HideRow): HideFailure?
}

/** TV 1.2 (B8): what Home says about a hide (a toast). */
sealed interface HideNotice {
    /** The show's name, as the words say it. */
    val show: String

    /** Hidden: what it does, said again after the menu said it (desktop 1.12's Major: the effect in plain words). */
    data class Hidden(override val show: String) : HideNotice

    /** The server didn't take the hide: its cards are back. */
    data class NotHidden(override val show: String, val why: HideFailure) : HideNotice

    /** The server didn't take the Undo: the show stays hidden until it is watched again. */
    data class NotShownAgain(override val show: String, val why: HideFailure) : HideNotice
}

/**
 * TV 1.2 (B8): a show taken out of Home's rows that can still be put back: [card], whose menu hid it (its Undo card
 * stands at [place] in [row]), and every card of the show that left either row, each with its place then (ascending, so
 * putting them back in that order puts each where it was).
 */
data class PendingHide(
    val card: MediaItem,
    val row: HideRow,
    val series: UUID,
    val show: String,
    /** Who hid it: an Undo after a profile switch does nothing. */
    val profile: String,
    /** [card]'s place in [row] with the show's other cards gone. */
    val place: Int,
    val continueCards: List<IndexedValue<MediaItem>>,
    val upNextCards: List<IndexedValue<MediaItem>>,
) {
    fun cardsOf(row: HideRow): List<IndexedValue<MediaItem>> =
        if (row == HideRow.ContinueWatching) continueCards else upNextCards

    /** Every card of the show that left the rows. */
    val ids: List<UUID> get() = (continueCards + upNextCards).map { it.value.id }
}

/**
 * TV 1.2 (B8, desktop Nixie 1.12's "Hide show from Continue watching and Next up"): an episode's card on Continue
 * watching or Up next hides its whole show from both rows, on Silo (its home dismissal: until something of the show is
 * watched again, and a connected watch service may be told it was dropped). Every card of the show leaves both rows at
 * once; the card whose menu hid it shows an Undo card in its place for [UNDO_MS]. Undo puts every card back where it was
 * at once and sends the dismissal's `DELETE` (once the hide's own answer is in). Desktop 1.12's lessons, as the TV has
 * them:
 * - **A failed hide** puts its own cards back and says why; another hide's or a removal's Undo stays where it is (each
 *   has its own entry), and the card back in its place is named ([returned]) so the screen can give it the focus its
 *   Undo card had.
 * - **The focus after Undo** goes to the card that came back (the screen, by its key).
 * - **The remote's path:** the menu opens by holding OK or the menu key; the Undo card is where the focus lands.
 * - **The hide is the profile's own:** an Undo after a profile switch does nothing.
 * Requests of one show go one after the other: a hide again while its Undo is on its way waits for it.
 */
class ShowHides(
    private val scope: CoroutineScope,
    private val server: HideServer,
    /** The signed-in profile, see [PendingHide.profile]. */
    private val profile: () -> String?,
    private val undoMs: Long = UNDO_MS,
    /**
     * Where the requests run: a scope that outlives the screen's [scope] (a profile switch or Quit ends Home's), so an
     * Undo shown as done is sent, and a hide waiting on an earlier Undo too.
     */
    private val calls: CoroutineScope = scope,
    /**
     * Cards the server has in its rows again (an Undo it took, a hide it didn't): the home screen's rows follow, also
     * once the screen is gone. Called from [calls].
     */
    private val onBack: (List<UUID>) -> Unit = {},
) {
    private val _pending = MutableStateFlow<Map<UUID, PendingHide>>(emptyMap())

    /** The shows hidden that still have an Undo, by show. */
    val pending: StateFlow<Map<UUID, PendingHide>> = _pending.asStateFlow()

    private val _changes = MutableStateFlow(0)

    /** Counts every change to what [visible] makes of an answer: the rows are to be made again. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val _notices = MutableSharedFlow<HideNotice>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val notices: SharedFlow<HideNotice> = _notices.asSharedFlow()

    private val _returned = MutableSharedFlow<Pair<HideRow, UUID>>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /**
     * A card back in its place without its Undo (the server didn't take the hide), by its row: the screen gives it the
     * focus when its Undo card had it (desktop 1.12, m2).
     */
    val returned: SharedFlow<Pair<HideRow, UUID>> = _returned.asSharedFlow()

    private val _undone = MutableSharedFlow<UUID>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** An Undo the server took, by show: the rows are to be asked for again. */
    val undone: SharedFlow<UUID> = _undone.asSharedFlow()

    /** Each hide's trip to the server: null when taken, else why not. */
    private val trips = HashMap<UUID, Deferred<HideFailure?>>()
    private val timers = HashMap<UUID, Job>()

    /** Undos on their way to the server: a hide of the show again waits for its one. */
    private val undoing = HashMap<UUID, Job>()

    /** Shows the server took a hide of, with the [stamp] at which it took it. */
    private val done = HashMap<UUID, Long>()

    /** Shows an Undo puts back, with the [stamp] at which the server had them back (MAX_VALUE until then). */
    private val restoring = HashMap<UUID, Pair<PendingHide, Long>>()
    private var counter = 0L

    /** A mark to take before asking the server for the rows; see [visible]. */
    fun stamp(): Long = ++counter

    /** The cards that show an Undo card now (each hide's own card). */
    fun undoCards(): Set<UUID> = _pending.value.values.mapTo(HashSet()) { it.card.id }

    /**
     * [row]'s cards of an answer asked at [askedAt]: less every card of a show hidden now, or hidden after the answer
     * was asked (the server may not have had it yet); each hide's own card in its place (its Undo card), and the cards an
     * Undo put back after the answer was asked in theirs.
     */
    fun visible(
        row: HideRow,
        items: List<MediaItem>,
        askedAt: Long,
    ): List<MediaItem> {
        val pending = _pending.value
        if (pending.isEmpty() && done.isEmpty() && restoring.isEmpty()) return items
        val out = pending.keys + done.filterValues { it >= askedAt }.keys
        val own = pending.values.filter { it.row == row }
        val ownIds = own.mapTo(HashSet()) { it.card.id }
        val kept = items.filter { it.seriesId !in out || it.id in ownIds }
        val back = restoring.values.filter { (_, at) -> askedAt <= at }.flatMap { (hide, _) -> hide.cardsOf(row) }
        return kept.withPlaces(own.map { IndexedValue(it.place, it.card) } + back).distinctBy { it.id }
    }

    /**
     * [row]'s cards of an answer asked at [askedAt] as a page saved now keeps them: as [visible], less every card of a
     * show hidden now (Silo may already have it hidden, and a cold start would show the answer before Silo's next one).
     */
    fun saved(
        row: HideRow,
        items: List<MediaItem>,
        askedAt: Long,
    ): List<MediaItem> {
        val hidden = _pending.value.keys
        return visible(row, items, askedAt).filter { it.seriesId == null || it.seriesId !in hidden }
    }

    /**
     * Hides [card]'s show: every card of it leaves both rows ([continueWatching] and [upNext], as they show now), and the
     * server is asked of [row]. Nothing for a card with no show, with nobody signed in, or for a show hidden already.
     */
    fun hide(
        card: MediaItem,
        row: HideRow,
        continueWatching: List<MediaItem>,
        upNext: List<MediaItem>,
    ) {
        val who = profile() ?: return
        val series = card.seriesId ?: return
        if (series in _pending.value) return
        restoring.remove(series)
        val inRow = if (row == HideRow.ContinueWatching) continueWatching else upNext
        val place = inRow.filter { it.seriesId != series || it.id == card.id }.indexOfFirst { it.id == card.id }
        val hide = PendingHide(
            card = card,
            row = row,
            series = series,
            show = showName(card),
            profile = who,
            place = place.coerceAtLeast(0),
            continueCards = continueWatching.withIndex().filter { it.value.seriesId == series },
            upNextCards = upNext.withIndex().filter { it.value.seriesId == series },
        )
        setPending { it + (series to hide) }
        _notices.tryEmit(HideNotice.Hidden(hide.show))
        // Hidden again while the Undo of the last hide is on its way: this trip waits for it.
        val earlier = undoing[series]
        val trip = calls.async {
            earlier?.join()
            val failed = runSuspendCatching { server.hide(card, row) }.getOrElse { HideFailure.NotSent }
            // Not taken: the home screen's rows get the show back, the screen there or not.
            if (failed != null) onBack(hide.ids)
            failed
        }
        trips[series] = trip
        timers[series] = scope.launch {
            val failed = trip.await()
            if (failed != null) {
                // Not taken: its own cards come back, its own words; another hide's Undo stays (desktop 1.12, Minor 3).
                trips.remove(series)
                timers.remove(series)
                setPending { map -> if (map[series] === hide) map - series else map }
                _notices.tryEmit(HideNotice.NotHidden(hide.show, failed))
                _returned.tryEmit(hide.row to hide.card.id)
                return@launch
            }
            done[series] = ++counter
            _changes.update { it + 1 }
            delay(undoMs)
            timers.remove(series)
            trips.remove(series)
            setPending { map -> if (map[series] === hide) map - series else map }
        }
    }

    /** Puts [series] back, see the class. Nothing happens once its time is up. */
    fun undo(series: UUID) {
        val hide = _pending.value[series] ?: return
        timers.remove(series)?.cancel()
        val trip = trips.remove(series) ?: return
        restoring[series] = hide to Long.MAX_VALUE
        setPending { it - series }
        val job = calls.launch(start = CoroutineStart.LAZY) {
            // A hide still on its way to the server: Undo waits for it.
            val taken = trip.await() == null
            val mine = hide.profile == profile()
            val why = if (taken && mine) {
                runSuspendCatching { server.show(hide.card, hide.row) }.getOrElse { HideFailure.NotSent }
            } else {
                null
            }
            // Hidden again meanwhile: the new hide decides, nothing is put back in the rows.
            val again = series in _pending.value
            when {
                !taken -> {
                    restoring.remove(series) // never hidden on the server: its cards are in the answers still
                    if (!again) onBack(hide.ids)
                }

                !mine -> restoring.remove(series)

                // another profile's rows now: nothing of theirs is touched

                why != null -> {
                    restoring.remove(series) // still hidden on the server: its cards leave again
                    _notices.tryEmit(HideNotice.NotShownAgain(hide.show, why))
                }

                else -> {
                    done.remove(series)
                    if (again) restoring.remove(series) else restoring[series] = hide to ++counter
                    if (!again) onBack(hide.ids)
                    _undone.tryEmit(series)
                }
            }
            if (undoing[series] === coroutineContext[Job]) undoing.remove(series)
            _changes.update { it + 1 }
        }
        undoing[series] = job
        job.start()
    }

    private fun setPending(change: (Map<UUID, PendingHide>) -> Map<UUID, PendingHide>) {
        _pending.update(change)
        _changes.update { it + 1 }
    }

    companion object {
        /** How long the Undo card stays, as a removal's. */
        const val UNDO_MS = ContinueWatchingRemovals.UNDO_MS

        /** The show's name in the words: an episode's show, else the card's title. */
        fun showName(card: MediaItem): String = card.parentTitle?.trim()?.takeIf { it.isNotEmpty() } ?: card.title
    }
}

/** [this] with the [places] cards back at their places, those it lacks, in ascending order. */
internal fun List<MediaItem>.withPlaces(places: List<IndexedValue<MediaItem>>): List<MediaItem> {
    if (places.isEmpty()) return this
    val ids = mapTo(HashSet()) { it.id }
    val list = toMutableList()
    places.filter { it.value.id !in ids }.sortedBy { it.index }.forEach {
        list.add(it.index.coerceIn(0, list.size), it.value)
    }
    return list
}
