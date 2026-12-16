package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.NixieForYouRow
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

    /** The cards a row asks Silo for. */
    const val CARDS_MOST = 24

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
        val doc = try {
            silo.get("/api/v2/recommendations/for-you/rows?limit=$CARDS_MOST&${SiloHome.PICTURES}")
                .siloAs(SiloTasteRows.serializer())
        } catch (e: SiloError) {
            if (e.status == NOT_FOUND || e.status == FORBIDDEN) return emptyList()
            throw e
        }
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        return rowsOf(doc) { cards -> screen(cards.map(mapper::item)) }.also {
            Log.i(TAG, "For you rows: ${it.size} (${it.joinToString { row -> row.items.size.toString() }})")
        }
    }

    /**
     * The rows of [doc]: the taste clusters in Silo's order, each with its cards that TV shows (each title once across
     * the rows, so a second row never repeats the first), at least [FEWEST] titles, the first [ROWS_MOST] rows.
     */
    internal suspend fun rowsOf(
        doc: SiloTasteRows,
        toItems: suspend (List<SiloCard>) -> List<MediaItem>,
    ): List<NixieForYouRow> {
        val seen = HashSet<String>()
        val rows = mutableListOf<NixieForYouRow>()
        val clusters = doc.items.withIndex().filter { (_, row) -> row.type == null || row.type == "cluster" }
        for ((at, row) in clusters) {
            if (rows.size >= ROWS_MOST) break
            val fresh = row.items.filter { SiloMapper.kindOf(it.type) in SHOWN && seen.add(it.contentId) }
            val items = toItems(fresh)
            val label = row.title?.trim().orEmpty()
            if (items.size >= FEWEST && label.isNotEmpty()) {
                rows += NixieForYouRow(key = row.key ?: (at + 1).toString(), label = label, items = items)
            } else {
                // a row we leave out gives its titles back, so a later row may show them
                fresh.forEach { seen.remove(it.contentId) }
            }
        }
        return rows
    }

    private val SHOWN = setOf(ItemKind.Movie, ItemKind.Series)
}
