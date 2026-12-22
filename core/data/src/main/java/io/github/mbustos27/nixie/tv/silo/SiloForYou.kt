// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.NixieForYouRow
import java.util.UUID
import kotlinx.serialization.Serializable

/** TV 1.5 (For you): one of Silo's taste rows (`type` cluster; a row with no type is taken as one) and its cards. */
@Serializable
data class SiloTasteRow(
    val type: String? = null,
    val key: String? = null,
    val title: String? = null,
    val items: List<SiloCard> = emptyList(),
)

/** TV 1.5 (For you): Silo's `GET /api/v2/recommendations/for-you/rows` (a RecommendationRowCollection). */
@Serializable
data class SiloTasteRows(val items: List<SiloTasteRow> = emptyList())

/**
 * TV 1.5 (For you, slice 1): Home's "For you" rows on a Silo profile, as desktop 1.10 reads them: one request, Silo's own
 * taste clusters, each a row with the words Silo gives it as its why. Nothing is ranked on the TV: Silo's order stands,
 * and a title the profile marked Not interested is left out by Silo itself. The rows come after Home's first screen has
 * drawn, never between a key press and its answer.
 */
object SiloForYou {
    private const val TAG = "SiloForYou"

    /** The cards a row asks Silo for: past what Home shows, so Home knows whether the row holds more (See all). */
    const val CARDS_MOST = 24

    /** The cards See all asks Silo for (the contract's most). */
    const val SEE_ALL_CARDS = 50

    /** Rows Home shows at most. */
    const val ROWS_MOST = 3

    /** A row with fewer titles than this isn't shown. */
    const val FEWEST = 3

    private const val NOT_FOUND = 404
    private const val FORBIDDEN = 403

    /**
     * Home's For you rows for the profile, each failing on its own (null: Home keeps what it showed). Empty for a Silo
     * that has none, or a profile that may not use them.
     */
    suspend fun rows(silo: SiloSession, screen: suspend (List<MediaItem>) -> List<MediaItem>): List<NixieForYouRow>? {
        val doc = read(silo, CARDS_MOST) ?: return emptyList()
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        return rowsOf(doc) { cards -> screen(cards.map(mapper::item)) }.also {
            Log.i(TAG, "For you rows: ${it.size} (${it.joinToString { row -> row.items.size.toString() }})")
        }
    }

    /**
     * See all of a For you row: the titles of Silo's row that Home showed as [label] ([key] tells two rows of the same
     * name apart), past Home's; none when Silo has no such row now.
     */
    suspend fun all(
        silo: SiloSession,
        key: String,
        label: String,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<MediaItem> {
        val named = clusters(read(silo, SEE_ALL_CARDS) ?: return emptyList()).filter { it.second.label() == label }
        val row = (named.firstOrNull { it.first == key } ?: named.firstOrNull())?.second ?: return emptyList()
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        return screen(row.shown().map(mapper::item)).distinctBy { it.id }
    }

    // Silo's rows with up to [cards] cards each; null for a Silo that has none, or a profile that may not use them
    private suspend fun read(silo: SiloSession, cards: Int): SiloTasteRows? = try {
        silo.get("/api/v2/recommendations/for-you/rows?limit=$cards&${SiloHome.PICTURES}")
            .siloAs(SiloTasteRows.serializer())
    } catch (e: SiloError) {
        if (e.status == NOT_FOUND || e.status == FORBIDDEN) null else throw e
    }

    // the taste clusters in Silo's order, each with its key (its place when Silo gives none)
    private fun clusters(doc: SiloTasteRows): List<Pair<String, SiloTasteRow>> =
        doc.items.withIndex().filter { (_, row) -> row.type == null || row.type == "cluster" }
            .map { (at, row) -> (row.key ?: (at + 1).toString()) to row }

    private fun SiloTasteRow.label() = title?.trim().orEmpty()

    private fun SiloTasteRow.shown() = items.filter { SiloMapper.kindOf(it.type) in SHOWN }

    /**
     * The rows of [doc]: the taste clusters in Silo's order, each with its cards that TV shows (each title once across
     * the rows, so a second row never repeats the first), at least [FEWEST] titles, the first [ROWS_MOST] rows. A row
     * shows [SiloRows.ROW_MOST] cards as Home's other rows do; one with more says so (See all).
     */
    internal suspend fun rowsOf(
        doc: SiloTasteRows,
        toItems: suspend (List<SiloCard>) -> List<MediaItem>,
    ): List<NixieForYouRow> {
        val seen = HashSet<UUID>()
        val rows = mutableListOf<NixieForYouRow>()
        for ((key, row) in clusters(doc).filter { it.second.label().isNotEmpty() }) {
            if (rows.size >= ROWS_MOST) break
            // only a title a row really shows is taken from the rows after it
            val items = toItems(row.shown()).distinctBy { it.id }.filter { it.id !in seen }
            if (items.size >= FEWEST) {
                val shown = items.take(SiloRows.ROW_MOST)
                shown.forEach { seen += it.id }
                rows += NixieForYouRow(key, row.label(), shown, more = items.size > shown.size)
            }
        }
        return rows
    }

    private val SHOWN = setOf(ItemKind.Movie, ItemKind.Series)
}
