// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.mergeResults
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.search.SearchAsks
import io.github.mbustos27.nixie.tv.silo.SiloDetails.CATALOG
import io.github.mbustos27.nixie.tv.silo.SiloDetails.query
import io.github.mbustos27.nixie.tv.silo.SiloDetails.segment
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import org.jellyfin.sdk.model.api.BaseItemKind

/**
 * TV 1.1 (C): search on Silo's own API, for NixieSearch (the search page) and SearchRepository.
 * - **Whether search is on:** `catalog/search/capabilities` (`state` available and `allowed`), read once a few minutes
 *   per profile. Switched off on the server, a search has no matches and asks nothing more: not an error. Not known
 *   (the read failed), it is tried.
 * - **Titles** by kind: `catalog?q=&type=` (series, movie, episode), in Silo's relevance order; box sets by
 *   `catalog/box-sets?q=` when the server has them; music has no Silo equivalent (none).
 * - **People:** `catalog/people?q=` (only people with film or show credits, where the server can tell).
 * - **The weak matches:** titles with one of the people found (`catalog?source=person`), and with a genre whose name
 *   matches (`catalog/filters/search?facet=genre`, then `catalog?genre=`), newest first.
 */
object SiloSearch {

    /** The requests of a search for [term]; null when search is switched off on the server. */
    internal suspend fun asks(silo: SiloSession, term: String): Asks? {
        val caps = capabilities(silo)
        return if (on(caps)) Asks(silo, term, caps) else null
    }

    /** Glacier's search ("title, genre, person"): titles, then titles of a matching person, then of a genre. */
    suspend fun search(silo: SiloSession, term: String): List<MediaItem> {
        val ask = asks(silo, term) ?: return emptyList()
        return coroutineScope {
            val titles = async { ask.titles("video", RESULT_LIMIT) }
            val byPerson = async { ask.titlesWith(people = ask.people().take(MATCH_LIMIT).map { it.id }) }
            val byGenre = async { ask.titlesWith(genres = ask.genres()) }
            mergeResults(titles.await(), byPerson.await(), byGenre.await(), limit = RESULT_LIMIT) { it.id }
        }
    }

    /** Library titles by id (those Seerr pointed to), in the given order: each one's own card. */
    suspend fun byIds(silo: SiloSession, ids: List<UUID>): List<MediaItem> {
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        return ids.take(BY_ID_MOST).mapNotNull { id ->
            val contentId = silo.ids.toNative(id, SiloIdKind.Item) ?: return@mapNotNull null
            try {
                mapper.item(
                    silo.get("$CATALOG/items/${segment(contentId)}?image_size=medium").siloAs(SiloCard.serializer()),
                )
            } catch (e: SiloError) {
                if (e.status != NOT_FOUND) throw e
                null
            }
        }
    }

    /** Before anything is typed: Silo has no suggestions, so the titles added last. */
    suspend fun suggestions(silo: SiloSession): List<MediaItem> {
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        return silo.get("$CATALOG?type=video&sort=-added_at&limit=$SUGGESTION_LIMIT&skip_total=true&image_size=medium")
            .siloAs(SiloPage.serializer(SiloCard.serializer())).items.map(mapper::item)
    }

    // ---- search capabilities

    @Serializable
    internal data class Capabilities(
        val state: String? = null,
        val allowed: Boolean? = null,
        @SerialName("people_media_scope") val peopleMediaScope: Boolean = false,
        @SerialName("box_sets") val boxSets: Boolean = false,
        @SerialName("facet_value_search") val facetValueSearch: Boolean = true,
    )

    private class Kept(val at: Long, val caps: Capabilities)

    private val kept = ConcurrentHashMap<String, Kept>()

    /** The clock (ms); tests set their own. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** Whether search is on: `available` and `allowed`; not known (null), it is tried. */
    internal fun on(caps: Capabilities?): Boolean =
        caps == null || ((caps.state == null || caps.state == "available") && caps.allowed != false)

    // the profile's search capabilities, kept CAPS_MS; null when Silo refused them (search is tried anyway). No answer
    // or a long pause is the search's own failure (the review's Major 2: the page says so and offers Retry)
    private suspend fun capabilities(silo: SiloSession): Capabilities? {
        val key = "${silo.key}|${silo.acting.profileId}"
        kept[key]?.takeIf { clock() - it.at < CAPS_MS }?.let { return it.caps }
        return try {
            silo.get("$CATALOG/search/capabilities").siloAs(Capabilities.serializer()).also {
                if (kept.size >= KEPT_MOST) kept.clear()
                kept[key] = Kept(clock(), it)
            }
        } catch (e: SiloError) {
            if (e.failure in FAILS_THE_SEARCH) throw e
            Log.w(TAG, "Silo's search capabilities didn't come (${e.status}, ${e.code}); searching anyway")
            null
        }
    }

    /** Forgets what was kept (tests). */
    internal fun forget() = kept.clear()

    // ---- one search's requests

    internal class Asks(
        private val silo: SiloSession,
        private val term: String,
        private val caps: Capabilities?,
    ) : SearchAsks {
        private val mapper = SiloMapper(silo.siloUrl, silo.ids)
        private val q = query(term)

        /** Music and the rest have no Silo equivalent; box sets only where the server has them. */
        override fun asks(kind: BaseItemKind): Boolean = when (kind) {
            BaseItemKind.SERIES, BaseItemKind.MOVIE, BaseItemKind.EPISODE -> true
            BaseItemKind.BOX_SET -> caps?.boxSets == true
            else -> false
        }

        override suspend fun kind(kind: BaseItemKind, limit: Int): List<MediaItem> = when (kind) {
            BaseItemKind.SERIES -> titles("series", limit)
            BaseItemKind.MOVIE -> titles("movie", limit)
            BaseItemKind.EPISODE -> titles("episode", limit)
            BaseItemKind.BOX_SET -> boxSets(limit)
            else -> emptyList() // music and the rest: none on Silo
        }

        suspend fun titles(type: String, limit: Int): List<MediaItem> =
            cards("$CATALOG?q=$q&type=$type&limit=${limit.coerceIn(1, PAGE_MOST)}&skip_total=true&image_size=medium")

        private suspend fun boxSets(limit: Int): List<MediaItem> {
            if (caps?.boxSets != true) return emptyList()
            val path = "$CATALOG/box-sets?q=$q&limit=${limit.coerceIn(1, BOX_SETS_MOST)}"
            return (optional { silo.get(path) } ?: return emptyList())
                .siloAs(SiloPage.serializer(SiloBoxSet.serializer())).items
                .filter { it.id.isNotEmpty() }
                .map { SiloDetails.boxSetCard(mapper, it) }
        }

        override suspend fun people(): List<MediaItem> {
            val scope = if (caps?.peopleMediaScope == true) "&media_scope=video" else ""
            return silo.get("$CATALOG/people?q=$q&limit=$PEOPLE_LIMIT$scope")
                .siloAs(SiloPage.serializer(SiloPerson.serializer())).items
                .map(::personCard)
        }

        override suspend fun genres(): List<UUID> {
            if (caps?.facetValueSearch == false) return emptyList()
            val found = (optional { silo.get("$CATALOG/filters/search?facet=genre&q=$q") } ?: return emptyList())
                .siloAs(FacetMatches.serializer())
            val names = found.values.map { it.value }.ifEmpty { found.matches }
            return names.filter { it.isNotBlank() }.take(MATCH_LIMIT).map { silo.ids.remember(SiloIdKind.Genre, it) }
        }

        override suspend fun titlesWith(people: List<UUID>, genres: List<UUID>): List<MediaItem> {
            val asks = people.mapNotNull { silo.ids.toNative(it, SiloIdKind.Person) }
                .map { "$CATALOG?source=person&person_id=${query(it)}" } +
                genres.mapNotNull { silo.ids.toNative(it, SiloIdKind.Genre) }.map { "$CATALOG?genre=${query(it)}" }
            if (asks.isEmpty()) return emptyList()
            val lists = coroutineScope {
                asks.map { path ->
                    async {
                        cards(
                            "$path&type=video&sort=-year&limit=$RELATED_LIMIT&skip_total=true&image_size=medium",
                        )
                    }
                }.awaitAll()
            }
            return mergeResults(*lists.toTypedArray(), limit = RELATED_LIMIT) { it.id }
                .sortedByDescending { it.year ?: 0 }
        }

        // a read a server may not have (an older Silo, the fake): none for a 404
        private suspend fun optional(read: suspend () -> JsonElement): JsonElement? = try {
            read()
        } catch (e: SiloError) {
            if (e.status != NOT_FOUND) throw e
            null
        }

        private suspend fun cards(path: String): List<MediaItem> =
            silo.get(path).siloAs(SiloPage.serializer(SiloCard.serializer())).items.map(mapper::item)

        // a person found by name, as a card of the search's people row
        private fun personCard(person: SiloPerson): MediaItem {
            val photo = silo.resolve(person.photoUrl)
            return MediaItem(
                id = silo.ids.remember(SiloIdKind.Person, person.id),
                kind = ItemKind.Person,
                title = person.name,
                sortName = null,
                year = null,
                communityRating = null,
                officialRating = null,
                runtimeMinutes = null,
                genres = emptyList(),
                overview = null,
                parentTitle = null,
                seasonNumber = null,
                episodeNumber = null,
                progress = null,
                remainingMinutes = null,
                unwatchedCount = null,
                isFavorite = false,
                played = false,
                childCount = null,
                quality = null,
                posterUrl = photo,
                thumbUrl = photo,
                backdropUrl = null,
            )
        }
    }

    /** `catalog/filters/search`'s answer: the facet's values whose name matches. */
    @Serializable
    internal data class FacetMatches(
        val matches: List<String> = emptyList(),
        val values: List<FacetValue> = emptyList(),
    )

    @Serializable
    internal data class FacetValue(val value: String = "", val count: Int? = null)

    private const val TAG = "SiloSearch"
    private val FAILS_THE_SEARCH = setOf(SiloFailure.Unreachable, SiloFailure.Busy, SiloFailure.UpgradeRequired)
    private const val NOT_FOUND = 404
    private const val RESULT_LIMIT = 48
    private const val SUGGESTION_LIMIT = 8
    private const val MATCH_LIMIT = 3
    private const val PEOPLE_LIMIT = 12
    private const val RELATED_LIMIT = 24
    private const val PAGE_MOST = 200
    private const val BOX_SETS_MOST = 20
    private const val BY_ID_MOST = 24
    private const val CAPS_MS = 5 * 60_000L
    private const val KEPT_MOST = 64
}
