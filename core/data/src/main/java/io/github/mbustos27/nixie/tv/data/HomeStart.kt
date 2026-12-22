// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.Library
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.silo.SiloCard
import io.github.mbustos27.nixie.tv.silo.SiloRows
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jellyfin.sdk.model.api.BaseItemDto

/** Nixie (tv-home-start): the libraries as the top bar shows them; [liveTv] when the server offers Live TV to the profile. */
data class HomeViews(
    val libraries: List<Library>,
    val latestLibraries: List<Library> = emptyList(),
    val liveTv: Boolean = false,
)

/**
 * Nixie (tv-home-start, tv-home-two-rows): what Home is made of, each part asked for on its own ([HomeStart.rows]):
 * Continue watching and Up next, each a small page with only what Home shows of it and no total count, and, once they
 * are in, the libraries the top bar lists.
 */
interface HomeParts {
    /** The libraries, for the top bar's entries; no counts. */
    suspend fun views(): HomeViews

    /** The server's resume list, as it answered. */
    suspend fun resume(): List<BaseItemDto>

    /** The server's Next Up list, as it answered. */
    suspend fun nextUp(): List<BaseItemDto>

    /** Server items as Home's cards: titles above the profile's age limit left out or marked. */
    suspend fun items(dtos: List<BaseItemDto>): List<MediaItem>

    /**
     * TV 1.1 (B): the session is a Silo one, so Home's rows come from [nixieSiloRows]; false on Jellyfin, whose rows
     * are [resume] and [nextUp] (a plain flag, so a stand-in that answers defaults stays on the Jellyfin path).
     */
    val nixieOnSilo: Boolean get() = false

    /**
     * TV 1.1 (B): on a Silo session, Home's two rows from Silo's own API (SiloRowTitles: one read of the Continue
     * watching section); null otherwise. Asked only when [nixieOnSilo].
     */
    fun nixieSiloRows(): RowTitles<SiloCard>? = null

    /**
     * TV 1.2 (rows): on a Silo session, the watchlist row and the seasonal rows open on [now]'s date (SiloRows); null
     * otherwise (Jellyfin's Home has neither). Asked once both rows are in.
     */
    suspend fun nixieExtras(now: LocalDateTime): NixieExtrasAnswer? = null

    /**
     * TV 1.5 (For you): on a Silo session, Silo's taste rows; null otherwise, or when they couldn't be read. An answer
     * of their own: Silo may take long to make them, and nothing on Home waits for it.
     */
    suspend fun nixieForYou(now: LocalDateTime): List<NixieForYouRow>? = null
}

/**
 * TV 1.1 (B): Home's two rows of one server's titles: Jellyfin's BaseItemDto ([HomeParts.resume], [HomeParts.nextUp]),
 * Silo's cards (SiloRowTitles). [facts] is what [ContinueWatchingRules] reads of a title.
 */
interface RowTitles<T> {
    /** The titles under way, as the server ordered them. */
    suspend fun resume(): List<T>

    /** The next episodes, as the server ordered them. */
    suspend fun nextUp(): List<T>

    /** Titles as Home's cards: titles above the profile's age limit left out or marked. */
    suspend fun items(titles: List<T>): List<MediaItem>

    fun facts(title: T): RowFacts

    /** TV 1.2 (F5): whether the server holds more of Continue watching and of Up next than was read (See all). */
    suspend fun nixieMore(): Pair<Boolean, Boolean> = false to false

    /** TV 1.2.1: the server lists its next episodes in Continue watching (Silo's "combined" Next Up mode). */
    suspend fun nixieNextInContinue(): Boolean = false
}

/** TV 1.1 (B): a Jellyfin server's rows, as [HomeParts] answers them (unchanged since 1.0). */
private class JellyfinRows(private val parts: HomeParts) : RowTitles<BaseItemDto> {
    override suspend fun resume() = parts.resume()

    override suspend fun nextUp() = parts.nextUp()

    override suspend fun items(titles: List<BaseItemDto>) = parts.items(titles)

    override fun facts(title: BaseItemDto) = title.rowFacts()
}

/** Home as its parts answer ([HomeStart.rows]). */
data class HomeProgress(
    val content: HomeContent,
    /** Home may draw now ([HomeStart.drawable]); once true it stays true. */
    val drawable: Boolean,
    /** Both rows answered or failed; the top bar's libraries may still come. */
    val settled: Boolean,
    /** Both rows failed: the server could not be asked. */
    val failed: Boolean,
    /** Continue watching answered (or failed). */
    val continueWatchingIn: Boolean,
    /** Up next answered (or failed). */
    val upNextIn: Boolean,
    /**
     * TV 1.2 (B8): Continue watching's own answer is in [content] (not one carried over from before this load, which a
     * failed or slower request leaves): what was hidden or removed is checked against when it was asked.
     */
    val continueWatchingAnswered: Boolean = false,
    /** TV 1.2 (B8): Up next's own answer is in [content]; see [continueWatchingAnswered]. */
    val upNextAnswered: Boolean = false,
    /** TV 1.5 (For you): all but the For you rows answered or failed, so the page can be saved without waiting for them. */
    val nixieRestIn: Boolean = false,
)

/**
 * Nixie (tv-home-start, tv-home-two-rows): Home is two rows, Continue watching and then Up next (the owner, 2026-11-22),
 * and asks the server for those two only; the libraries the top bar lists come after them. Home draws as soon as
 * Continue watching is in, Up next fills in on its own as it answers, and one slow or failed row never holds the other
 * (desktop Nixie's Home; DESIGN-RULES 1). Before stream H, Home waited for every row, the libraries' counts and the
 * hero, one after the other: about a minute on a big server; before this stream it still asked for six more rows, a
 * count per library and the hero's titles.
 */
object HomeStart {
    /** How long Home waits for Continue watching, the top row, before it draws with what is in. */
    const val FIRST_ROW_GRACE_MS = 1_000L

    /**
     * Home draws once Continue watching answered and a row has titles (the focus lands where it belongs, at the
     * top); after [FIRST_ROW_GRACE_MS] once a row has titles or Continue watching answered, even empty; and once both
     * rows answered, if only to say they are empty.
     */
    fun drawable(
        continueWatchingIn: Boolean,
        anyRow: Boolean,
        graceOver: Boolean,
        settled: Boolean,
    ): Boolean = settled || (anyRow && (continueWatchingIn || graceOver)) || (continueWatchingIn && graceOver)

    /**
     * Home's two rows from [parts], each as it answers, over [previous] (what Home shows already, or what was saved on
     * the device): a row keeps what [previous] had until its own answer comes, and keeps it if its request fails. The
     * top bar's libraries (and, TV 1.2, a Silo profile's watchlist and seasonal rows) are asked last, once both rows
     * are in, unless [topBar] is off (the top bar's Home back to a Home that has them: tv-home-two-rows). [timing] hears when each part landed, in ms since the start, for the
     * detailed log.
     *
     * TV 1.2 (queue 3, the owner's box: the cold start's first frames skipped 30): a Silo session's rows are read,
     * decoded and made into cards in [siloWork], off the main thread; the collector (Home's view model) still gets each
     * [HomeProgress] where it collects. Jellyfin's rows run where they are collected, as before.
     */
    fun rows(
        parts: HomeParts,
        previous: HomeContent?,
        settings: NixieHomeSettings,
        now: LocalDateTime,
        timing: (part: String, ms: Long, ok: Boolean) -> Unit = { _, _, _ -> },
        clock: () -> Long = System::currentTimeMillis,
        topBar: Boolean = true,
        siloWork: CoroutineContext = Dispatchers.Default,
    ): Flow<HomeProgress> {
        val load = channelFlow {
            // TV 1.1 (B): a Silo session's rows are Silo's cards, through the same rules
            val silo = if (parts.nixieOnSilo) parts.nixieSiloRows() else null
            val loading = if (silo != null) {
                Loading(this, parts, silo, Board(previous), settings, now, timing, clock)
            } else {
                Loading(this, parts, JellyfinRows(parts), Board(previous), settings, now, timing, clock)
            }
            val grace = launch { loading.graceAfter(FIRST_ROW_GRACE_MS) }
            loading.start()
            loading.settled.await()
            grace.cancel()
            // TV 1.2 (rows): a Silo profile's watchlist and seasonal rows, beside the top bar's libraries; not when only
            // the two rows are asked again (the top bar's Home: "nothing else", HomeViewModel.nixieBackHere)
            val extras = silo != null && topBar
            if (extras) launch { loading.forYou() } // TV 1.5: on their own
            coroutineScope {
                if (extras) launch { loading.extras() }
                if (topBar) loading.topBar()
            }
            if (extras) loading.restIn()
        }
        return if (parts.nixieOnSilo) load.flowOn(siloWork) else load
    }

    /** One load of Home's rows into [board], sent to [out] as each part lands; the rows' titles are [titles]'. */
    private class Loading<T>(
        private val out: ProducerScope<HomeProgress>,
        private val parts: HomeParts,
        private val titles: RowTitles<T>,
        private val board: Board,
        private val settings: NixieHomeSettings,
        private val now: LocalDateTime,
        private val timing: (part: String, ms: Long, ok: Boolean) -> Unit,
        private val clock: () -> Long,
    ) {
        private val started = clock()
        private val lock = Mutex()

        // Continue watching and Up next.
        private val outstanding = AtomicInteger(ROWS)
        private val resumeAnswer = CompletableDeferred<List<T>?>()
        val settled = CompletableDeferred<Unit>()

        suspend fun graceAfter(ms: Long) {
            delay(ms)
            lock.withLock {
                if (!board.settled) {
                    board.graceOver = true
                    out.send(board.progress())
                }
            }
        }

        fun start() {
            out.launch {
                part("continue watching", {
                    val raw = titles.resume()
                    resumeAnswer.complete(raw)
                    titles.items(rows(raw, emptyList()).continueWatching) to titles.nixieMore().first
                }, always = { continueWatchingIn = true }) { (items, more) ->
                    // TV 1.2 (F5): See all when the server holds more
                    content = content.copy(continueWatching = items).nixieMore(NixieRowIds.CONTINUE, more)
                    continueWatchingAnswered = true // TV 1.2 (B8)
                }
                resumeAnswer.complete(null)
            }
            out.launch {
                part("up next", {
                    val next = titles.nextUp()
                    val resume = resumeAnswer.await().orEmpty()
                    val items = titles.items(rows(resume, next).upNext)
                    Triple(items, titles.nixieMore().second, titles.nixieNextInContinue())
                }, always = { upNextIn = true }) { (items, more, inContinue) ->
                    content = content.copy(upNext = items).nixieMore(NixieRowIds.UP_NEXT, more)
                        .let { it.copy(nixieExtras = it.nixieExtras.copy(nextInContinue = inContinue)) }
                    upNextAnswered = true // TV 1.2 (B8)
                }
            }
        }

        /**
         * TV 1.2 (rows): the watchlist and seasonal rows, once both rows are in; a part that fails keeps what Home
         * showed of it. Not one of the two rows: Home is settled without it (DESIGN-RULES 1).
         */
        suspend fun extras() {
            val answer = runSuspendCatching { parts.nixieExtras(now) }
            timing("watchlist and seasonal rows", clock() - started, answer.isSuccess)
            answer.exceptionOrNull()?.let { Log.w(TAG, "The watchlist and seasonal rows failed (${SiloRows.why(it)})") }
            land(answer.getOrNull() ?: return)
        }

        /** TV 1.5 (For you): Silo's taste rows, whenever they come; a failed read keeps what Home showed. */
        suspend fun forYou() {
            val answer = runSuspendCatching { parts.nixieForYou(now) }
            timing("For you rows", clock() - started, answer.getOrNull() != null)
            answer.exceptionOrNull()?.let { Log.w(TAG, "Home's For you rows failed (${SiloRows.why(it)})") }
            land(NixieExtrasAnswer(null, null, answer.getOrNull() ?: return))
        }

        private suspend fun land(answer: NixieExtrasAnswer) = lock.withLock {
            board.content = board.content.withExtras(answer)
            out.send(board.progress())
        }

        /** TV 1.5 (For you): everything but the For you rows is in. */
        suspend fun restIn() = lock.withLock {
            board.restIn = true
            out.send(board.progress())
        }

        private fun rows(resume: List<T>, nextUp: List<T>) =
            ContinueWatchingRules.rowsOf(resume, nextUp, settings, now, titles::facts)

        /** Last, once both rows are in: the libraries the top bar lists (one request, no counts). */
        suspend fun topBar() {
            val views = runSuspendCatching { parts.views() }
            timing("top bar's libraries", clock() - started, views.isSuccess)
            views.exceptionOrNull()?.let { Log.w(TAG, "Home's top bar libraries failed", it) }
            val known = views.getOrNull() ?: return
            lock.withLock {
                board.content = board.content.copy(libraries = known.libraries)
                out.send(board.progress())
            }
        }

        private suspend fun <T> part(
            name: String,
            ask: suspend () -> T,
            always: Board.() -> Unit = {},
            land: Board.(T) -> Unit,
        ): T? {
            val result = runSuspendCatching { ask() }
            timing(name, clock() - started, result.isSuccess)
            result.exceptionOrNull()?.let { Log.w(TAG, "Home's $name failed", it) }
            lock.withLock {
                result.onSuccess {
                    board.successes++
                    board.land(it)
                }
                board.always()
                if (outstanding.decrementAndGet() == 0) board.settled = true
                out.send(board.progress())
                if (board.settled) settled.complete(Unit)
            }
            return result.getOrNull()
        }
    }

    /** Home's rows: Continue watching and Up next. */
    private const val ROWS = 2
    private const val TAG = "Home"

    /** What Home has so far, under the rows' lock. */
    private class Board(previous: HomeContent?) {
        // Home shows its two rows only: whatever else a page saved before this stream had is left behind.
        var content = HomeContent(
            libraries = previous?.libraries.orEmpty(),
            continueWatching = previous?.continueWatching.orEmpty(),
            upNext = previous?.upNext.orEmpty(),
            latest = emptyList(),
            // TV 1.2 (rows): the watchlist and seasonal rows stay until their own answer
            nixieExtras = previous?.nixieExtras ?: NixieHomeExtras(),
        )
        var successes = 0
        var continueWatchingIn = false
        var upNextIn = false
        var continueWatchingAnswered = false // TV 1.2 (B8)
        var upNextAnswered = false
        var graceOver = false
        var settled = false
        var restIn = false // TV 1.5 (For you)
        private var drawn = false

        private fun anyRow() = content.continueWatching.isNotEmpty() || content.upNext.isNotEmpty()

        fun progress(): HomeProgress {
            drawn = drawn || HomeStart.drawable(continueWatchingIn, anyRow(), graceOver, settled)
            return HomeProgress(
                content = content,
                drawable = drawn,
                settled = settled,
                failed = settled && successes == 0,
                continueWatchingIn = continueWatchingIn,
                upNextIn = upNextIn,
                continueWatchingAnswered = continueWatchingAnswered,
                upNextAnswered = upNextAnswered,
                nixieRestIn = restIn,
            )
        }
    }
}
