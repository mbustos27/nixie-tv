// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.NixieForYouAgain
import io.github.mbustos27.nixie.tv.data.NixieForYouRow
import io.github.mbustos27.nixie.tv.data.NixieRecency
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder

/** TV 1.5 (For you): one of Silo's taste rows (`type` cluster; a row with no type is taken as one) and its cards. */
@Serializable
data class SiloTasteRow(
    val type: String? = null,
    val key: String? = null,
    val title: String? = null,
    @Serializable(with = SiloReadableCards::class) val items: List<SiloCard> = emptyList(),
)

/** TV 1.5 (For you): Silo's `GET /api/v2/recommendations/for-you/rows` (a RecommendationRowCollection). */
@Serializable
data class SiloTasteRows(val items: List<SiloTasteRow> = emptyList())

/** A row's cards, less any that can't be read: one bad card never takes the rows with it. */
internal object SiloReadableCards : KSerializer<List<SiloCard>> {
    private val cards = ListSerializer(SiloCard.serializer())
    override val descriptor: SerialDescriptor = cards.descriptor

    override fun serialize(encoder: Encoder, value: List<SiloCard>) = cards.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<SiloCard> {
        val json = decoder as JsonDecoder
        return (json.decodeJsonElement() as? JsonArray).orEmpty().mapNotNull { card ->
            runCatching { json.json.decodeFromJsonElement(SiloCard.serializer(), card) }.getOrNull()
                ?.takeIf { it.contentId.isNotBlank() }
        }
    }
}

/**
 * TV 1.5 (For you): the For you rows a profile's session has shown, on Home and in See all. A row is ranked as it first
 * shows; read again (each time playback stops), the titles it had keep their places, so the card the user left from is
 * where it was. The next sign-in, profile switch or start of the app ranks anew, and (TV 1.5.1) a wake to Home once the
 * ranking is [OLD_MS] old ([SiloForYou.again]).
 */
internal class SiloForYouPlaces(private val clock: () -> Long = System::currentTimeMillis) {
    /** A shown row: [order], all of its titles as placed, and [home], the ones its row on Home showed. */
    data class Row(val order: List<UUID>, val home: Set<UUID> = emptySet())

    private val rows = LinkedHashMap<String, Row>()
    private var rankedAt = 0L

    /** TV 1.5.1: rows were ranked, [OLD_MS] ago or longer. */
    @Synchronized
    fun old(): Boolean = rows.isNotEmpty() && clock() - rankedAt >= OLD_MS

    /** The rows shown so far by id, the first shown first. */
    @Synchronized
    fun shown(): Map<String, Row> = LinkedHashMap(rows)

    /** Row [id] shows [order]; [home] is null when that was See all, which leaves Home's as they were. */
    @Synchronized
    fun keep(
        id: String,
        order: List<UUID>,
        home: Set<UUID>? = null,
    ) {
        if (rows.isEmpty()) rankedAt = clock()
        rows[id] = Row(order, home ?: rows[id]?.home.orEmpty())
    }

    internal companion object {
        /** A night's standby: Silo's rows and the titles' ages have moved on. */
        const val OLD_MS = 12 * 60 * 60 * 1000L
    }
}

/**
 * TV 1.5 (For you): Home's "For you" rows on a Silo profile, as desktop 1.10 reads them: one request, Silo's own taste
 * clusters, each a row with the words Silo gives it as its why. The titles are Silo's, their order Nixie's ([ranked]):
 * the ones not started first, the best rated first with newer ones a little higher, old ones never filling a row
 * ([NixieRecency], desktop's rules). Desktop also weighs each title by what the profile watched and names a row after
 * two played titles; both need its index of the whole library, which the TV doesn't read. A title played, or marked Not
 * interested, is left out. A row is ranked once a session ([SiloForYouPlaces]). The rows come after Home's first screen
 * has drawn, never between a key press and its answer.
 */
object SiloForYou {
    private const val TAG = "SiloForYou"

    /** The cards of a row asked for, as desktop asks (the contract's most): Home and See all rank the same titles. */
    const val CARDS_MOST = 50

    /** Rows Home shows at most. */
    const val ROWS_MOST = 3

    /** A row with fewer titles not started than this isn't shown (desktop's TasteClusterBuilder.Floor). */
    const val FEWEST = 8

    private const val NOT_FOUND = 404
    private const val FORBIDDEN = 403

    /**
     * Home's For you rows for the profile, on [today]. Empty for a Silo that has none, or a profile that may not use
     * them.
     */
    suspend fun rows(
        silo: SiloSession,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<NixieForYouRow> {
        val doc = read(silo) ?: return emptyList()
        val toItem = SiloMapper(silo.siloUrl, silo.ids)::item
        return rowsOf(doc, today, toItem, silo.forYouPlaces, screen).also {
            Log.i(TAG, "For you rows: ${it.size} (${it.joinToString { row -> row.items.size.toString() }})")
        }
    }

    /**
     * TV 1.5.1: Home's rows ranked anew, as a new session would; null when Silo has none now. The titles keep the places
     * they had until the caller shows these rows and says so ([NixieForYouAgain.shown]).
     */
    suspend fun again(
        silo: SiloSession,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): NixieForYouAgain? {
        val doc = read(silo) ?: return null
        val places = SiloForYouPlaces()
        val rows = rowsOf(doc, today, SiloMapper(silo.siloUrl, silo.ids)::item, places, screen)
        Log.i(TAG, "For you rows ranked again: ${rows.size}")
        return rows.takeIf { it.isNotEmpty() }?.let { NixieForYouAgain(it) { silo.forYouPlaces = places } }
    }

    /**
     * See all of a For you row: the titles of Silo's row that Home showed as [label] ([key] tells two rows of the same
     * name apart), past Home's and in the same order; none when Silo has no such row now.
     */
    suspend fun all(
        silo: SiloSession,
        key: String,
        label: String,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<MediaItem> {
        val doc = read(silo) ?: return emptyList()
        val named = clusters(doc).filter { it.row.label() == label }
        val found = named.firstOrNull { it.key == key } ?: named.firstOrNull() ?: return emptyList()
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        val before = silo.forYouPlaces.shown()[found.id]?.order
        val titles = placed(found.row.ranked(meansOf(doc), today).map { it to mapper.item(it) }, before)
            .map { it.second }.distinctBy { it.id }
        silo.forYouPlaces.keep(found.id, titles.map { it.id })
        return screen(titles).distinctBy { it.id }
    }

    // Silo's rows with up to [CARDS_MOST] cards each; null for a Silo that has none, or a profile that may not use them
    private suspend fun read(silo: SiloSession): SiloTasteRows? = try {
        silo.get("/api/v2/recommendations/for-you/rows?limit=$CARDS_MOST&${SiloHome.PICTURES}")
            .siloAs(SiloTasteRows.serializer())
    } catch (e: SiloError) {
        if (e.status == NOT_FOUND || e.status == FORBIDDEN) null else throw e
    }

    // a taste cluster: Silo's key for it (its place when Silo gives none) and its id here
    private class Cluster(
        val key: String,
        val id: String,
        val row: SiloTasteRow,
    )

    // the taste clusters in Silo's order
    private fun clusters(doc: SiloTasteRows): List<Cluster> {
        val found = doc.items.withIndex().filter { (_, row) -> row.type == null || row.type == "cluster" }
        return found.zip(NixieRowIds.forYou(found.map { it.value.label() })) { (at, row), id ->
            Cluster(row.key ?: (at + 1).toString(), id, row)
        }
    }

    private fun SiloTasteRow.label() = title?.trim().orEmpty().replace(BLANKS, " ")

    // ranked titles, less the ones a row showed [before], which come first and in the places they had
    private fun placed(ranked: List<Pair<SiloCard, MediaItem>>, before: List<UUID>?): List<Pair<SiloCard, MediaItem>> {
        val places = before?.withIndex()?.associate { it.value to it.index } ?: return ranked
        val (kept, new) = ranked.partition { it.second.id in places }
        return kept.sortedBy { places[it.second.id] } + new
    }

    // the films and shows of a row left to watch: none played, none the profile marked Not interested
    private fun SiloTasteRow.shown() = items.filter {
        SiloMapper.kindOf(it.type) in SHOWN && !SiloUserData.of(it).played && it.userState?.notInterested != true
    }

    private fun SiloCard.rating() = ratingTmdb?.takeIf { it > 0 }

    private fun SiloCard.released() = NixieRecency.releaseOf(releaseDate ?: firstAirDate, year)

    // the mean rating of the films and of the shows Silo sent, each title once: what a title's age weighs against
    private fun meansOf(doc: SiloTasteRows): Map<ItemKind, Double> =
        clusters(doc).flatMap { it.row.shown() }.distinctBy { it.contentId }.filter { it.rating() != null }
            .groupBy { SiloMapper.kindOf(it.type) }
            .mapValues { (_, cards) -> cards.mapNotNull { it.rating() }.average() }

    /**
     * A row's titles in Nixie's order, desktop's rules: the ones not started first, each part best first (TMDb's rating,
     * what it has above its kind's mean weighed by its age; none last), else Silo's order. Then the old ones past the
     * cap move later, but in a row that says it is of old titles.
     */
    private fun SiloTasteRow.ranked(means: Map<ItemKind, Double>, today: LocalDate): List<SiloCard> {
        val scored = shown().map { card ->
            card to card.rating()?.let {
                NixieRecency.ranking(it, means[SiloMapper.kindOf(card.type)] ?: it, card.released(), today)
            }
        }
        val best = scored.sortedWith(
            compareBy<Pair<SiloCard, Double?>> { SiloRows.stage(it.first) }
                .thenByDescending { it.second ?: Double.NEGATIVE_INFINITY },
        ).map { it.first }
        if (NixieRecency.isClassicsRow(label())) return best
        return NixieRecency.capOld(best) { NixieRecency.isOld(it.released(), today) }
    }

    /**
     * The rows of [doc] on [today]: the taste clusters in Silo's order, each with its titles in Nixie's ([ranked]; each
     * title once across the rows, so a second row never repeats the first), at least [FEWEST] of them not started, the
     * first [ROWS_MOST] rows. A row shows [SiloRows.ROW_MOST] cards as Home's other rows do; one with more says so (See
     * all). A row and its titles shown before ([places]) stay where they were, the row also with fewer titles left.
     */
    internal suspend fun rowsOf(
        doc: SiloTasteRows,
        today: LocalDate,
        toItem: (SiloCard) -> MediaItem,
        places: SiloForYouPlaces,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<NixieForYouRow> {
        val means = meansOf(doc)
        val before = places.shown().filterValues { it.home.isNotEmpty() }
        val order = before.keys.toList()
        val clusters = clusters(doc).filter { it.row.label().isNotEmpty() }
            .sortedBy { order.indexOf(it.id).takeIf { at -> at >= 0 } ?: order.size }
        // the row each title is in: only a title a row really shows is taken from the others
        val rowOf = HashMap<UUID, String>()
        clusters.forEach { c -> before[c.id]?.home?.forEach { rowOf[it] = c.id } }
        val rows = mutableListOf<NixieForYouRow>()
        for (c in clusters) {
            if (rows.size >= ROWS_MOST) break
            val cards = placed(c.row.ranked(means, today).map { it to toItem(it) }, places.shown()[c.id]?.order)
            val fresh = cards.filter { SiloRows.stage(it.first) == 0 }.mapTo(HashSet()) { it.second.id }
            val items = screen(cards.map { it.second }).distinctBy { it.id }.filter { (rowOf[it.id] ?: c.id) == c.id }
            val stays = c.id in before && items.isNotEmpty()
            if (stays || items.count { it.id in fresh } >= FEWEST) {
                val shown = items.take(SiloRows.ROW_MOST)
                shown.forEach { rowOf[it.id] = c.id }
                places.keep(c.id, cards.map { it.second.id }.distinct(), shown.mapTo(HashSet()) { it.id })
                rows += NixieForYouRow(c.key, c.row.label(), shown, more = items.size > shown.size)
            }
        }
        return rows
    }

    private val BLANKS = Regex("\\s+")
    private val SHOWN = setOf(ItemKind.Movie, ItemKind.Series)
}
