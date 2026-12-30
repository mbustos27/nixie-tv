// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRules
import io.github.mbustos27.nixie.tv.data.HideFailure
import io.github.mbustos27.nixie.tv.data.HideRow
import io.github.mbustos27.nixie.tv.data.HideServer
import io.github.mbustos27.nixie.tv.data.isGone
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * TV 1.2 (B8): Home's hides on Silo's own API, its home dismissals (desktop 1.12's `SiloClient.Home` DismissAsync and
 * UndismissAsync, rule for rule):
 * - **Hide:** `PUT home/dismissals/{surface}/{id}` with the card's content id. Continue watching's carries the card's
 *   `progress_updated_at` (as Home's read gave it, else now): the hide holds until a newer play. Up next's carries the
 *   show's `series_id`. An episode's hide drops its whole show from both rows until something of it is watched again,
 *   and Silo may send the drop to a connected watch service (dropped-show sync).
 * - **Undo:** `DELETE home/dismissals/{surface}/{id}` with the same card and surface; an episode's shows its show again.
 * Both may be repeated (repeating a hide refreshes it; a DELETE of nothing leaves it as is), so a short pause Silo asks
 * for is waited out. A card with no Silo id Nixie knows is never asked about. Nothing here logs a title or an id.
 * TV 1.2.1 (desktop 1.12.3): a next episode in Continue watching (Silo's combined row; no resume point) is hidden as Up
 * next's, as Silo's own page does.
 */
object SiloHides {
    private const val TAG = "SiloHides"

    /** The most cards' `progress_updated_at` kept (Home's two rows of a few profiles). */
    private const val ACTIVITY_KEPT = 500

    // per server, profile and card: its progress_updated_at as Home's rows read it
    private val activity = ConcurrentHashMap<String, String>()

    private fun key(silo: SiloSession, contentId: String) = "${silo.serverId}/${silo.userId}/$contentId"

    /** Home's rows were read: each card's `progress_updated_at`, for its hide. */
    internal fun note(silo: SiloSession, cards: List<SiloCard>) {
        if (activity.size + cards.size > ACTIVITY_KEPT) activity.clear()
        for (card in cards) {
            card.progressUpdatedAt?.takeIf { it.isNotBlank() }?.let { activity[key(silo, card.contentId)] = it }
        }
    }

    /** Tests: what was noted is forgotten. */
    internal fun forget() = activity.clear()

    /** The dismissal's path for [card]: its surface and its content id; null when Silo can't be asked about it. */
    private fun path(
        silo: SiloSession,
        card: MediaItem,
        row: HideRow,
    ): String? {
        if (card.kind != ItemKind.Episode) return null // the TV's Hide show is an episode's (desktop's rule)
        val content = SiloHome.contentId(silo, card.id) ?: return null
        return "/api/v2/home/dismissals/${surface(card, row).silo}/${segment(content)}"
    }

    /** TV 1.2.1: the surface a hide from [row] goes on: Up next's for a next episode, wherever it is shown. */
    private fun surface(card: MediaItem, row: HideRow): HideRow =
        if (row == HideRow.ContinueWatching && !ContinueWatchingRules.isUnderWay(card)) HideRow.UpNext else row

    /** Hides [card]'s show from both rows, asked of [row]. Throws [SiloError] when Silo doesn't take it. */
    suspend fun hide(
        silo: SiloSession,
        card: MediaItem,
        row: HideRow,
    ) {
        val path = path(silo, card, row) ?: throw notNamed()
        val body = body(silo, card, row) ?: throw notNamed()
        silo.send("PUT", path, body, waitBusy = true)
    }

    /**
     * The dismissal (`HomeDismissal`, no other members): Continue watching's card's own `progress_updated_at` (now when
     * it wasn't noted), Up next's `series_id`; null when Silo can't be asked about the card or its show.
     */
    private fun body(
        silo: SiloSession,
        card: MediaItem,
        row: HideRow,
    ): JsonObject? {
        val content = SiloHome.contentId(silo, card.id) ?: return null
        return when (surface(card, row)) {
            HideRow.ContinueWatching -> buildJsonObject {
                put("progress_updated_at", activity[key(silo, content)] ?: Instant.now().toString())
            }

            HideRow.UpNext -> {
                val series = card.seriesId?.let { silo.ids.toNative(it, SiloIdKind.Item) } ?: return null
                buildJsonObject { put("series_id", series) }
            }
        }
    }

    /** Shows [card]'s show again (the hide's Undo). Throws [SiloError] when Silo doesn't take it. */
    suspend fun show(
        silo: SiloSession,
        card: MediaItem,
        row: HideRow,
    ) {
        val path = path(silo, card, row) ?: throw notNamed()
        silo.send("DELETE", path, waitBusy = true)
    }

    /** A title Silo can't be asked about: nothing is sent. */
    private fun notNamed() = SiloError(SiloFailure.Other, 0, code = "not_named")

    /** Why Silo didn't take it, in Home's words' terms: one never sent is [HideFailure.NotSent]. */
    fun failureOf(e: Throwable): HideFailure = when {
        e !is SiloError -> HideFailure.NotSent
        e.code in NOT_SENT -> HideFailure.NotSent
        e.failure == SiloFailure.Busy -> HideFailure.Busy
        e.failure == SiloFailure.Unreachable -> HideFailure.Unreachable
        e.status >= SERVER_FAULT -> HideFailure.Problem
        isGone(e) -> HideFailure.Gone
        else -> HideFailure.Refused
    }

    private const val SERVER_FAULT = 500

    /**
     * Errors of a request never sent: a title Silo can't be asked about, the native session gone (SiloSessions), a
     * request that couldn't be made (SiloClient).
     */
    private val NOT_SENT = setOf("not_named", "no_session", "request_not_made")

    internal fun logFailure(what: String, e: Throwable) {
        val detail =
            (e as? SiloError)?.let { "${it.failure} ${it.status} ${it.code.orEmpty()}" } ?: e.javaClass.simpleName
        Log.w(TAG, "$what wasn't taken ($detail)")
    }
}

/**
 * TV 1.2 (B8): [HideServer] on the signed-in profile's Silo session ([silo]: none on Jellyfin, or once signed out:
 * nothing is sent, [HideFailure.NotSent]).
 */
class SiloHideServer(private val silo: () -> SiloSession?) : HideServer {
    override suspend fun hide(card: MediaItem, row: HideRow): HideFailure? =
        attempt("A hide") { SiloHides.hide(it, card, row) }

    override suspend fun show(card: MediaItem, row: HideRow): HideFailure? =
        attempt("A hide's Undo") { SiloHides.show(it, card, row) }

    private suspend fun attempt(what: String, block: suspend (SiloSession) -> Unit): HideFailure? {
        val session = silo() ?: return HideFailure.NotSent
        return try {
            block(session)
            null
        } catch (e: SiloError) {
            SiloHides.logFailure(what, e)
            SiloHides.failureOf(e)
        }
    }
}
