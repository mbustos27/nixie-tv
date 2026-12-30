// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierShapes
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.library.LibraryState
import io.github.mbustos27.nixie.tv.data.isGone
import io.github.mbustos27.nixie.tv.jellyfin.NixieRetryAfter
import io.github.mbustos27.nixie.tv.play.NixieClock
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.exception.InvalidStatusException

/** Why a library's list stopped short. [until]: when the server's pause ends ([Why.Paused]), else null. */
data class NixieLibraryStop(val why: Why, val until: Long? = null) {
    enum class Why { Refused, Busy, Paused, Unreachable, Gone, Outdated, Other }
}

/**
 * TV 1.5.4 (parity with desktop 1.23.8 and 1.23.10): a page of a library that the server asks to wait for (a 429 or 503
 * with a `Retry-After`; Silo's client itself waits out up to 10 s) is waited for, as long as the server said, and then
 * asked again, so a big list goes on by itself. Never sooner than the server said; at most [WAIT_MOST_MS] a pause and
 * [PAUSES_MOST] pauses for one page, then the list stops with its reason ([stopFor]) and keeps what it has. A press of
 * Try again or Load the rest ([asked]) waits out what is left of a pause up to [ASKED_WAIT_MOST_MS].
 */
class NixieLibraryPauses(
    private val state: MutableStateFlow<LibraryState>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var asked = false

    // TV 1.5.5: the last page came smaller than asked, after pauses in a row: the next one starts that small
    private var least = false

    /** The person asked for the list again: the next page waits longer, once. */
    fun asked() {
        asked = true
    }

    /**
     * [read]'s page of [size] titles, the server's pauses waited out; throws what [read] threw once waiting is over.
     * TV 1.5.5 (parity with desktop 1.23.11): from the second pause in a row on the page is asked half as large, and so
     * are the next ones until one comes with no pause.
     */
    @Suppress("TooGenericExceptionCaught") // whatever failed is thrown on, unless it is a pause
    suspend fun <T> page(size: Int, read: suspend (Int) -> T): T {
        var most = if (asked) ASKED_WAIT_MOST_MS else WAIT_MOST_MS
        asked = false
        var pauses = 0
        while (true) {
            try {
                return read(if (least) size / 2 else size).also { if (pauses == 0) least = false }
            } catch (e: Exception) {
                val wait = pauseOf(e) ?: throw e
                if (++pauses > 1) least = true
                if (wait > most || pauses > PAUSES_MOST) throw e
                Log.i(TAG, "The server asked to wait ${wait / SECOND_MS} s for a page; waiting")
                waitOut(wait)
                most = WAIT_MOST_MS
            }
        }
    }

    // the page says how long while it waits; a newer list's own wait is left alone
    private suspend fun waitOut(ms: Long) {
        val until = now() + ms
        state.update { it.copy(nixieWaitUntil = until) }
        try {
            delay(ms + MARGIN_MS)
        } finally {
            state.update { if (it.nixieWaitUntil == until) it.copy(nixieWaitUntil = null) else it }
        }
    }

    private var after: Job? = null

    /**
     * While [load] waits out a pause: [again] once it is in, instead of not at all (a wait may take minutes); a load that
     * a newer list ended is not followed. False when it doesn't wait.
     */
    fun after(
        load: Job?,
        scope: CoroutineScope,
        again: () -> Unit,
    ): Boolean {
        if (load?.isActive != true || state.value.nixieWaitUntil == null) return false
        after?.cancel()
        after = scope.launch {
            load.join()
            if (!load.isCancelled) again()
        }
        return true
    }

    /** What the page says of a load that ended with [error]. */
    fun stopFor(error: Throwable): NixieLibraryStop = pauseOf(error)
        ?.let { NixieLibraryStop(NixieLibraryStop.Why.Paused, now() + it) }
        ?: NixieLibraryStop(whyOf(error))

    companion object {
        /** The longest pause waited out unasked (desktop's PauseMost). */
        const val WAIT_MOST_MS = 2 * 60_000L

        /** The longest one after a press of Try again or Load the rest (desktop's AskedPauseMost). */
        const val ASKED_WAIT_MOST_MS = 10 * 60_000L

        /** Pauses waited out for one page (desktop's PausesMost). */
        const val PAUSES_MOST = 3

        /** Past the server's own end of the pause, so the next request never comes early. */
        private const val MARGIN_MS = 250L
        private const val SECOND_MS = 1_000L
        private const val TAG = "Library"

        private const val UNAUTHORIZED = 401
        private const val FORBIDDEN = 403
        private const val NOT_FOUND = 404
        private const val GONE = 410
        private const val TOO_MANY_REQUESTS = 429
        private const val SERVER_ERROR = 500

        /** TV 1.5.5: how long no more titles are asked for by themselves after [error]. */
        fun holdMs(error: Throwable): Long = maxOf(pauseOf(error)?.plus(MARGIN_MS) ?: 0, HOLD_MS)

        private const val HOLD_MS = 3_000L

        /** How long the server asked to wait (ms); null when [error] is no pause, or it named no time. */
        fun pauseOf(error: Throwable): Long? = when (error) {
            is SiloError -> error.retryAfterMs?.takeIf { error.failure == SiloFailure.Busy }
            else -> NixieRetryAfter.of(error)?.seconds?.let { it * SECOND_MS }
        }?.takeIf { it > 0 }

        internal fun whyOf(error: Throwable): NixieLibraryStop.Why = when (error) {
            is SiloError -> when (error.failure) {
                SiloFailure.Unreachable -> NixieLibraryStop.Why.Unreachable
                SiloFailure.Busy -> NixieLibraryStop.Why.Busy
                SiloFailure.Refused -> NixieLibraryStop.Why.Refused
                SiloFailure.UpgradeRequired -> NixieLibraryStop.Why.Outdated
                else -> answered(error, error.status)
            }

            is InvalidStatusException -> answered(error, error.status)

            else -> when {
                NixieRetryAfter.of(error) != null -> NixieLibraryStop.Why.Busy
                error is IOException || error.cause is IOException -> NixieLibraryStop.Why.Unreachable
                else -> NixieLibraryStop.Why.Other
            }
        }

        // TV 1.5.5: a 404 or 410 that isn't the server's own (isGone) is a proxy's web page
        private fun answered(error: Throwable, status: Int) = when {
            isGone(error) -> NixieLibraryStop.Why.Gone
            status in REFUSALS -> NixieLibraryStop.Why.Refused
            status == TOO_MANY_REQUESTS || status >= SERVER_ERROR -> NixieLibraryStop.Why.Busy
            else -> NixieLibraryStop.Why.Other
        }

        private val REFUSALS = setOf(UNAUTHORIZED, FORBIDDEN, NOT_FOUND, GONE)
    }
}

/**
 * While a list with no titles yet waits out a pause, the page's tabs and filters take keys: the focus goes to the first of
 * [controls] that is there, unless the page has it already.
 */
@Composable
fun Modifier.nixieWaitFocus(state: LibraryState, vararg controls: FocusRequester): Modifier {
    var held by remember { mutableStateOf(false) }
    val waiting = state.items.isEmpty() && state.nixieWaitUntil != null
    LaunchedEffect(waiting) {
        if (!waiting) return@LaunchedEffect
        withFrameNanos { } // the loader, which held the focus, has let go of it
        if (!held) nixieFocusFirst(*controls)
    }
    return onFocusChanged { held = it.hasFocus }
}

/** What a list that waits until [until] says: a moment, or the time in the TV's 12- or 24-hour setting. */
@Composable
fun nixieWaitWords(until: Long): String {
    val now = remember(until) { System.currentTimeMillis() }
    if (until - now <= MOMENT_MS) return stringResource(R.string.nixie_library_wait_moment)
    val zone = ZoneId.systemDefault()
    // to the next whole minute: "until 4:36 PM" is never before the pause's end
    val at = Instant.ofEpochMilli(until + MOMENT_MS - 1).atZone(zone)
    val tomorrow = at.toLocalDate() != Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return stringResource(
        if (tomorrow) R.string.nixie_library_wait_tomorrow else R.string.nixie_library_wait_until,
        NixieClock.format().format(at),
    )
}

/** The error's words: what didn't load (the page, or with titles there its rest), then why, when it is known. */
@Composable
fun nixieStopWords(
    state: LibraryState,
    stopped: NixieLibraryStop? = state.nixieStop,
    what: String = stringResource(
        if (state.items.isEmpty()) R.string.library_error else R.string.nixie_library_rest,
    ),
): String {
    val stop = stopped ?: return what
    val why = when (stop.why) {
        NixieLibraryStop.Why.Refused -> stringResource(R.string.nixie_library_refused)
        NixieLibraryStop.Why.Busy -> stringResource(R.string.nixie_library_busy)
        NixieLibraryStop.Why.Paused -> nixieWaitWords(stop.until ?: 0)
        NixieLibraryStop.Why.Unreachable -> stringResource(R.string.nixie_library_unreachable)
        NixieLibraryStop.Why.Gone -> stringResource(R.string.nixie_library_gone)
        NixieLibraryStop.Why.Outdated -> stringResource(R.string.nixie_silo_update_signed_in)
        NixieLibraryStop.Why.Other -> return what
    }
    return "$what\n$why"
}

/**
 * With titles on screen, a line over the foot of the grid (never focusable): how long the list waits, or, while the
 * [grid]'s own error with its button is off the screen (a jump, or the titles above it), why it stopped.
 */
@Composable
fun NixieLibraryNotice(
    state: LibraryState,
    grid: LazyGridState,
    modifier: Modifier = Modifier,
) {
    if (state.items.isEmpty() || state.inFolders) return
    val errorShown by remember(grid) {
        derivedStateOf { grid.layoutInfo.visibleItemsInfo.any { it.key == NIXIE_LIBRARY_ERROR } }
    }
    val words = when {
        state.nixieWaitUntil != null -> nixieWaitWords(state.nixieWaitUntil)

        state.failed && !errorShown -> nixieStopWords(state)

        // TV 1.5.5
        state.nixieAbove != null ->
            nixieStopWords(state, state.nixieAbove, what = stringResource(R.string.nixie_library_above))

        else -> return
    }
    val shape = RoundedCornerShape(GlacierShapes.RadiusMd)
    Text(
        words,
        style = GlacierText.body(19),
        color = GlacierColors.Ice,
        // the toast's ground: it stands over posters
        modifier = modifier
            .background(GlacierColors.Deep, shape)
            .border(1.dp, GlacierColors.GlassBorder2, shape)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    )
}

/** The grid's key of its error (LibraryScreen). */
const val NIXIE_LIBRARY_ERROR = "error"

private const val MOMENT_MS = 60_000L
