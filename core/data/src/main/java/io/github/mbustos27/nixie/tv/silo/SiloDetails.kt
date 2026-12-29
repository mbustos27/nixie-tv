// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("TooManyFunctions")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.EpisodeNeighbours
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LocalTrailer
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.PersonDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.Season
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.media.YouTubeTrailer
import io.github.glacier_jellyfin.androidtv.core.data.media.isYouTubeId
import io.github.glacier_jellyfin.androidtv.core.data.media.plainText
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SubtitleMode
import io.github.mbustos27.nixie.tv.data.TidyNames
import io.github.mbustos27.nixie.tv.data.skips.ShowInfo
import io.github.mbustos27.nixie.tv.data.trailers.TmdbTitle
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * TV 1.1 (C): a title's page, its seasons and episodes, people and similar titles on Silo's own API, as Glacier's own
 * models (through [SiloMapper] and the session's [SiloIdMap]). DetailRepository's methods hand over to these on a Silo
 * session with a one-line `// Nixie:` hook; on Jellyfin nothing here runs.
 * - **A page** is `catalog/items/{id}` (a film, show, season or episode): versions with their tracks and chapters, cast,
 *   crew, `extras` (trailer files) and `videos` (trailers on a video site). A box set (`boxset:<id>`, desktop's form) is
 *   `catalog/box-sets/{id}`.
 * - **Episodes are listed by the season's id** (`catalog/items/{season}/episodes`); `items/{series}/episodes` is a 404.
 *   Silo has no previous or next episode call: [neighbours] works them out from the season lists, and [nextEpisode]
 *   is the show's `play_content_id`.
 * - **People** are `catalog/people/{id}`, their titles `catalog?source=person`; similar titles
 *   `recommendations/similar/{id}`.
 * A season's list doesn't name its show: the show's title and poster are kept from the last page read of it.
 */
object SiloDetails {

    /** A title's, season's, box set's or collection's page; [preferences] say whether subtitles are "only forced". */
    suspend fun details(
        silo: SiloSession,
        id: UUID,
        preferences: ServerPreferencesRepository? = null,
    ): ItemDetails {
        val (kind, native) = silo.ids.toNative(id) ?: throw notFound()
        val onlyForced = preferences?.preferences?.value?.subtitleMode == SubtitleMode.OnlyForced
        return when (kind) {
            SiloIdKind.Item, SiloIdKind.Season -> page(silo, native, onlyForced)
            SiloIdKind.Collection -> collectionPage(collection(silo, native))
            else -> throw notFound()
        }
    }

    private suspend fun page(
        silo: SiloSession,
        contentId: String,
        onlyForced: Boolean,
    ): ItemDetails {
        val root = silo.get("$CATALOG/items/${segment(contentId)}?image_size=large")
        val card = root.siloAs(SiloCard.serializer())
        val facts = root.siloAs(PageFacts.serializer())
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        val details = mapper.details(card)
        remember(silo, card)
        pages[pageKey(silo, contentId)] = Kept(silo.now(), facts.extras)
        val tracks = facts.versions.associate { mapper.fileIdOf(it.fileId) to SiloTracks.choices(it, onlyForced) }
        return details.copy(
            tracks = facts.versions.firstOrNull()?.let { tracks[mapper.fileIdOf(it.fileId)] },
            trailers = trailers(card, facts),
            episodeCount = details.episodeCount ?: card.userData?.let { episodesOf(it) }
                .takeIf { details.item.kind == ItemKind.Series },
            versions = details.versions.map { it.copy(tracks = tracks[it.id]) },
        )
    }

    // a show's episodes as its roll-up counts them (the page of a show names no episode count)
    private fun episodesOf(rollup: SiloWatchRollup): Int? {
        val watched = rollup.watchedCount ?: return null
        val left = rollup.unplayedCount ?: return null
        return (watched + left).takeIf { it > 0 }
    }

    /**
     * What the Trailer button plays: the trailer files (`extras` of kind trailer), the site's trailers (YouTube only:
     * trailers before teasers, the official ones first, each video once), and the film or show on TMDB for TV 1.0.3's
     * lookup when Silo lists none.
     */
    internal fun trailers(card: SiloCard, facts: PageFacts = PageFacts()): Trailers = Trailers(
        localCount = facts.extras.count { it.kind.equals(TRAILER, ignoreCase = true) },
        youTube = card.videos
            .filter { it.site.equals("YouTube", ignoreCase = true) && it.kind.lowercase() in TRAILER_KINDS }
            .filter { isYouTubeId(it.siteKey) }
            .sortedWith(compareBy({ !it.kind.equals(TRAILER, ignoreCase = true) }, { !it.isOfficial }))
            .distinctBy { it.siteKey }
            .map { YouTubeTrailer(it.siteKey, it.name?.takeIf(String::isNotBlank)) },
        nixieTmdb = TmdbTitle.ofSilo(card.type, card.tmdbId),
    )

    // ---- collections: box sets (desktop's id form "boxset:<id>"), personal collections and libraries' collections

    /**
     * A collection's card: a box set's `catalog/box-sets/{id}`; else a personal collection's `collections/{id}`; else (a
     * 404 there) the library collection of that id among the profile's libraries' (`library/{id}/collections`).
     */
    internal suspend fun collection(silo: SiloSession, native: String): MediaItem {
        SiloMade.card(SiloCatalogReader.of(silo), native)?.let { return it }
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        native.removePrefix(BOX_SET).takeIf { it != native }?.let { set ->
            val root = silo.get("$CATALOG/box-sets/${segment(set)}?image_size=large")
            val inner = (root as? JsonObject)?.get("box_set") as? JsonObject ?: root as? JsonObject ?: throw notFound()
            val withId = if ("id" in inner) inner else JsonObject(inner + ("id" to JsonPrimitive(set)))
            return boxSetCard(mapper, withId.siloAs(SiloBoxSet.serializer()))
        }
        val own = optional { silo.get("/api/v2/collections/${segment(native)}").siloAs(SiloCollection.serializer()) }
        val found = own ?: libraryCollection(silo, native) ?: throw notFound()
        return collectionCard(silo, mapper, found.copy(id = native))
    }

    // a library collection: it isn't at collections/{id} (404), only in its library's list
    private suspend fun libraryCollection(silo: SiloSession, id: String): SiloCollection? {
        val libraries = silo.get("/api/v2/user/libraries").siloAs(SiloPage.serializer(SiloLibrary.serializer())).items
        for (library in libraries.take(LIBRARIES_MOST)) {
            val list = optional {
                silo.get("/api/v2/library/${segment(library.id)}/collections")
                    .siloAs(SiloLibraryCollections.serializer())
            } ?: continue
            list.collections.firstOrNull { it.id == id }?.let { return it }
        }
        return null
    }

    private fun collectionPage(item: MediaItem) = ItemDetails(
        item = item,
        cast = emptyList(),
        tracks = null,
        trailers = Trailers(localCount = 0, youTube = emptyList()),
        seriesId = null,
        seasonId = null,
        premiereDate = null,
        seasonCount = null,
        episodeCount = null,
    )

    /** A box set as a card ([SiloMapper.boxSet]), its name tidied as TMDb gives it ([TidyNames.collection]). */
    internal fun boxSetCard(mapper: SiloMapper, box: SiloBoxSet): MediaItem =
        mapper.boxSet(box).let { it.copy(title = TidyNames.collection(it.title, fromTmdb = true)) }

    private fun collectionCard(
        silo: SiloSession,
        mapper: SiloMapper,
        collection: SiloCollection,
    ): MediaItem = MediaItem(
        id = mapper.collectionId(collection.id),
        kind = ItemKind.Collection,
        title = TidyNames.collection(collection.title ?: collection.name.orEmpty(), fromTmdb = false),
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = plainText(collection.description),
        parentTitle = null,
        seasonNumber = null,
        episodeNumber = null,
        progress = null,
        remainingMinutes = null,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = collection.itemCount,
        quality = null,
        posterUrl = silo.resolve(collection.posterUrl),
        thumbUrl = silo.resolve(collection.backdropUrl) ?: silo.resolve(collection.posterUrl),
        backdropUrl = silo.resolve(collection.backdropUrl),
    )

    // a read a server may answer 404 to: null then
    private suspend fun <T> optional(read: suspend () -> T): T? = try {
        read()
    } catch (e: SiloError) {
        if (e.status != NOT_FOUND) throw e
        null
    }

    // ---- trailers

    /** The title's trailer files (`extras` of kind trailer), in Silo's order; the page just read is used again. */
    suspend fun localTrailers(silo: SiloSession, id: UUID): List<LocalTrailer> {
        val contentId = silo.ids.toNative(id, SiloIdKind.Item) ?: return emptyList()
        val extras = pages[pageKey(silo, contentId)]?.takeIf { silo.now() - it.at < KEEP_MS }?.value
            ?: silo.get("$CATALOG/items/${segment(contentId)}?image_size=medium").siloAs(PageFacts.serializer()).extras
        return extras.filter { it.kind.equals(TRAILER, ignoreCase = true) }.map { extra ->
            LocalTrailer(
                id = silo.ids.remember(SiloIdKind.Item, extra.contentId),
                name = extra.title?.takeIf(String::isNotBlank),
                durationMs = extra.durationSeconds?.takeIf { it > 0 }?.let { it * MS },
                imageUrl = silo.resolve(extra.stillUrl),
            )
        }
    }

    // ---- seasons and episodes

    /** A show's seasons, by number (specials, season 0, first, as Jellyfin lists them). */
    suspend fun seasons(silo: SiloSession, seriesId: UUID): List<Season> {
        val series = silo.ids.toNative(seriesId, SiloIdKind.Item) ?: return emptyList()
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        return seasonList(silo, series).map(mapper::season)
    }

    private suspend fun seasonList(silo: SiloSession, series: String): List<SiloSeason> =
        silo.get("$CATALOG/series/${segment(series)}/seasons?image_size=medium")
            .siloAs(SiloPage.serializer(SiloSeason.serializer())).items
            .sortedBy { it.seasonNumber ?: Int.MAX_VALUE }

    /** A season's episodes in order, listed by the season's own id. */
    suspend fun episodes(
        silo: SiloSession,
        seriesId: UUID,
        seasonId: UUID,
    ): List<MediaItem> {
        val season = silo.ids.toNative(seasonId, SiloIdKind.Season) ?: return emptyList()
        val series = silo.ids.toNative(seriesId, SiloIdKind.Item)
        return episodeList(silo, season).map { episodeItem(silo, it, series) }
    }

    private suspend fun episodeList(silo: SiloSession, season: String): List<SiloEpisode> =
        silo.get("$CATALOG/items/${segment(season)}/episodes?image_size=medium")
            .siloAs(SiloPage.serializer(SiloEpisode.serializer())).items
            .sortedBy { it.episodeNumber ?: Int.MAX_VALUE }

    private fun episodeItem(
        silo: SiloSession,
        episode: SiloEpisode,
        series: String?,
    ): MediaItem {
        val show = series?.let { shows[showKey(silo, it)] }
        return SiloMapper(silo.siloUrl, silo.ids).episode(episode, series, show?.title, show?.posterUrl)
    }

    /**
     * The episode to play for a show: its `play_content_id` (in progress, else the next unwatched one), read fresh;
     * none for a show watched to the end with nothing of it under way again (desktop's rule).
     */
    suspend fun nextEpisode(silo: SiloSession, seriesId: UUID): MediaItem? {
        val series = silo.ids.toNative(seriesId, SiloIdKind.Item) ?: return null
        val show = silo.get("$CATALOG/items/${segment(series)}?image_size=small").siloAs(SiloCard.serializer())
        remember(silo, show)
        val next = nextOf(show) ?: return null
        val episode = silo.get("$CATALOG/items/${segment(next)}?image_size=medium").siloAs(SiloCard.serializer())
        return SiloMapper(silo.siloUrl, silo.ids).item(episode)
    }

    /** The content id a show's card plays next, or null (desktop's `NextOf`). */
    internal fun nextOf(show: SiloCard): String? {
        val next = show.playContentId?.takeIf { it.isNotBlank() && it != show.contentId } ?: return null
        val finished = show.userState?.played ?: show.userData?.played ?: false
        val underway = (show.userData?.inProgressCount ?: 0) > 0
        return if (finished && !underway) null else next
    }

    /**
     * The episodes before and after [episodeId] across the show's seasons, from the season lists. Specials (season 0)
     * neighbour only specials: the last special is not "before" episode 1.
     */
    suspend fun neighbours(
        silo: SiloSession,
        seriesId: UUID,
        episodeId: UUID,
    ): EpisodeNeighbours {
        val none = EpisodeNeighbours(null, null)
        val series = silo.ids.toNative(seriesId, SiloIdKind.Item) ?: return none
        val episode = silo.ids.toNative(episodeId, SiloIdKind.Item) ?: return none
        val number = seasonNumberOf(silo, episode) ?: return none
        val seasons = seasonList(silo, series).filter { (it.seasonNumber == 0) == (number == 0) }
        val at = seasons.indexOfFirst { it.seasonNumber == number }.takeIf { it >= 0 } ?: return none
        val here = episodeList(silo, seasons[at].contentId)
        val index = here.indexOfFirst { it.contentId == episode }.takeIf { it >= 0 } ?: return none
        val previous = here.getOrNull(index - 1)
            ?: seasons.getOrNull(at - 1)?.let { episodeList(silo, it.contentId).lastOrNull() }
        val next = here.getOrNull(index + 1)
            ?: seasons.getOrNull(at + 1)?.let { episodeList(silo, it.contentId).firstOrNull() }
        return EpisodeNeighbours(
            previous = previous?.let { episodeItem(silo, it, series) },
            next = next?.let { episodeItem(silo, it, series) },
        )
    }

    // the season an episode is in: its packed content id says it (episode-tvdb-73587-1-2), else its card
    private suspend fun seasonNumberOf(silo: SiloSession, episode: String): Int? =
        PACKED_EPISODE.matchEntire(episode)?.groupValues?.get(1)?.toIntOrNull()
            ?: silo.get("$CATALOG/items/${segment(episode)}?image_size=small").siloAs(SiloCard.serializer())
                .also { remember(silo, it) }.seasonNumber

    // ---- similar titles, people

    /** Titles like [id] (`recommendations/similar`); none when Silo has none for it (404, or not a film or show). */
    suspend fun similar(silo: SiloSession, id: UUID): List<MediaItem> {
        val contentId = silo.ids.toNative(id, SiloIdKind.Item) ?: return emptyList()
        val page = try {
            silo.get("/api/v2/recommendations/similar/${segment(contentId)}?limit=$SIMILAR_LIMIT&image_size=medium")
        } catch (e: SiloError) {
            if (e.status == NOT_FOUND || e.status == UNPROCESSABLE) return emptyList()
            throw e
        }
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        return page.siloAs(SiloPage.serializer(SiloCard.serializer())).items.map(mapper::item)
    }

    /** A person's page, with their films and shows in this server's libraries, newest first, through [screen]. */
    suspend fun person(
        silo: SiloSession,
        id: UUID,
        screen: suspend (List<MediaItem>) -> List<MediaItem> = { it },
    ): PersonDetails {
        val person = silo.ids.toNative(id, SiloIdKind.Person) ?: throw notFound()
        val read = silo.get("$CATALOG/people/${segment(person)}").siloAs(SiloPerson.serializer())
        val titles = allPages(silo, "$CATALOG?source=person&person_id=${query(person)}&type=video&sort=-year")
        val ordered = titles.sortedWith(
            compareByDescending<SiloCard> { it.year ?: 0 }.thenBy { (it.sortTitle ?: it.title).lowercase() },
        )
        val details = SiloMapper(silo.siloUrl, silo.ids).person(read, ordered)
        val kept = screen(details.credits.map { it.item }).associateBy { it.id }
        return details.copy(credits = details.credits.mapNotNull { c -> kept[c.item.id]?.let { c.copy(item = it) } })
    }

    // a list read to its end (cursor only), at most PERSON_MOST titles
    private suspend fun allPages(silo: SiloSession, path: String): List<SiloCard> {
        val out = ArrayList<SiloCard>()
        var cursor: String? = null
        do {
            val after = cursor?.let { "&cursor=${query(it)}" }.orEmpty()
            val page = silo.get("$path&limit=$PAGE&skip_total=true&image_size=medium$after")
                .siloAs(SiloPage.serializer(SiloCard.serializer()))
            out += page.items
            cursor = page.page?.nextCursor?.takeIf { page.page.hasMore && page.items.isNotEmpty() }
        } while (cursor != null && out.size < PERSON_MOST)
        return out
    }

    /** The library's person for a TMDB cast member: the one with that TMDB id, else the only one of that name. */
    suspend fun findPerson(
        silo: SiloSession,
        tmdbId: Int,
        name: String,
    ): UUID? {
        if (name.isBlank()) return null
        val people = silo.get("$CATALOG/people?q=${query(name.trim())}&limit=$PERSON_MATCH_LIMIT")
            .siloAs(SiloPage.serializer(SiloPerson.serializer())).items
        val found = people.firstOrNull { it.tmdbId?.trim()?.toIntOrNull() == tmdbId }
            ?: people.filter { it.name.equals(name.trim(), ignoreCase = true) }.singleOrNull()
        return found?.let { silo.ids.remember(SiloIdKind.Person, it.id) }
    }

    /** A show's or film's public ids and genres, for the online skip lookup (kept for the session). */
    suspend fun showInfo(silo: SiloSession, id: UUID): ShowInfo? {
        val contentId = silo.ids.toNative(id, SiloIdKind.Item) ?: return null
        val key = showKey(silo, contentId)
        infos[key]?.let { return it }
        val root = silo.get("$CATALOG/items/${segment(contentId)}?image_size=small")
        val card = root.siloAs(SiloCard.serializer())
        val packed = PROVIDER_ID.matchEntire(contentId)?.groupValues?.takeIf { it[1] == "tvdb" }?.get(2)
        val tvdb = root.siloAs(PageFacts.serializer()).tvdbId ?: packed
        val named = listOf("Tmdb" to card.tmdbId, "Imdb" to card.imdbId, "Tvdb" to tvdb)
        val ids = named.mapNotNull { (k, v) -> v?.takeIf(String::isNotBlank)?.let { k to it } }.toMap()
        return ShowInfo(ids, card.genres).also { keep(infos, key, it) }
    }

    // ---- what is kept between reads

    private class Kept<T>(val at: Long, val value: T)

    private class Show(val title: String?, val posterUrl: String?)

    private val shows = ConcurrentHashMap<String, Show>()
    private val pages = ConcurrentHashMap<String, Kept<List<SiloExtra>>>()
    private val infos = ConcurrentHashMap<String, ShowInfo>()

    /** Forgets what was kept (tests). */
    internal fun forget() {
        shows.clear()
        pages.clear()
        infos.clear()
    }

    // a show's title and poster, from its own page or one of its episodes', for the season lists
    private fun remember(silo: SiloSession, card: SiloCard) {
        when (card.type.lowercase()) {
            "series" -> keep(shows, showKey(silo, card.contentId), Show(card.title, card.posterUrl))

            "episode", "season" -> card.seriesId?.let { series ->
                val known = shows[showKey(silo, series)]
                val show = Show(card.seriesTitle ?: known?.title, card.seriesPosterUrl ?: known?.posterUrl)
                keep(shows, showKey(silo, series), show)
            }
        }
    }

    private fun <T> keep(
        map: ConcurrentHashMap<String, T>,
        key: String,
        value: T,
    ) {
        if (map.size >= KEPT_MOST) map.clear()
        map[key] = value
    }

    private fun showKey(silo: SiloSession, contentId: String) = "${silo.serverId}|$contentId"

    private fun pageKey(silo: SiloSession, contentId: String) = "${silo.key}|${silo.acting.profileId}|$contentId"

    // the clock (ms); tests set their own
    internal var clock: () -> Long = System::currentTimeMillis

    private fun SiloSession.now() = clock()

    internal fun notFound() = SiloError(SiloFailure.Other, NOT_FOUND, code = "not_found")

    /** [text] as one path segment. */
    internal fun segment(text: String): String = query(text)

    /** [text] as a query value. */
    internal fun query(text: String): String = URLEncoder.encode(text, Charsets.UTF_8.name()).replace("+", "%20")

    internal const val CATALOG = "/api/v2/catalog"
    internal const val BOX_SET = "boxset:"
    private const val TRAILER = "trailer"
    private val TRAILER_KINDS = setOf("trailer", "teaser")
    private val PACKED_EPISODE = Regex("episode-[a-z]+-[0-9]+-([0-9]+)-[0-9]+")
    private val PROVIDER_ID = Regex("[a-z]+-([a-z]+)-([0-9]+)")
    private const val NOT_FOUND = 404
    private const val UNPROCESSABLE = 422
    private const val SIMILAR_LIMIT = 12
    private const val PERSON_MATCH_LIMIT = 20
    private const val PAGE = 200
    private const val PERSON_MOST = 600
    private const val LIBRARIES_MOST = 12
    private const val KEEP_MS = 60_000L
    private const val KEPT_MOST = 256
    private const val MS = 1_000L
}

/** TV 1.1 (C): the members of a title's page S0's [SiloCard] leaves out: the versions' tracks and markers, the extras. */
@Serializable
internal data class PageFacts(
    val versions: List<SiloVersionFacts> = emptyList(),
    val extras: List<SiloExtra> = emptyList(),
    @SerialName("tvdb_id") val tvdbId: String? = null,
)

/** One file of a title with its tracks and markers (`FileVersion`, as `catalog/items/{id}` and `watch/{id}` give it). */
@Serializable
data class SiloVersionFacts(
    @SerialName("file_id") val fileId: String,
    /** Seconds (`catalog/items`); `watch/{id}` names it [durationSeconds]. */
    val duration: Double? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("effective_audio_track_index") val effectiveAudio: Int? = null,
    @SerialName("video_tracks") val videoTracks: List<SiloVideoTrack> = emptyList(),
    @SerialName("audio_tracks") val audioTracks: List<SiloAudioTrack> = emptyList(),
    @SerialName("subtitle_tracks") val subtitleTracks: List<SiloSubtitleTrack> = emptyList(),
    val intro: SiloSpan? = null,
    val credits: SiloSpan? = null,
    val recap: SiloSpan? = null,
    val preview: SiloSpan? = null,
    @SerialName("marker_segments") val markerSegments: List<SiloMarkerSegment> = emptyList(),
) {
    /** The file's length in seconds, whichever way it was named. */
    val seconds: Double? get() = (durationSeconds ?: duration)?.takeIf { it > 0 }
}

// SiloVideoTrack, SiloAudioTrack and SiloSubtitleTrack are D's (SiloPlayModels.kt): one shape for watch/{id} and
// catalog/items/{id}.

/**
 * A marker on a version, in seconds: `{start, end}` on `watch/{id}` and `catalog/items/{id}`; `{start_seconds,
 * end_seconds}` on `markers/files/{id}`. An empty object is no marker.
 */
@Serializable
data class SiloSpan(
    val start: Double? = null,
    val end: Double? = null,
    @SerialName("start_seconds") val startSeconds: Double? = null,
    @SerialName("end_seconds") val endSeconds: Double? = null,
) {
    val from: Double? get() = start ?: startSeconds
    val to: Double? get() = end ?: endSeconds
}

// SiloMarkerSegment (one occurrence of a marker; a file may have two credits) is D's too, in SiloPlayModels.kt.

/**
 * A library's or a personal collection (`collections/{id}`, or one of `library/{id}/collections`): a personal one names
 * itself `name`, a library's `title`.
 */
@Serializable
internal data class SiloCollection(
    val id: String = "",
    val title: String? = null,
    val name: String? = null,
    val description: String? = null,
    @SerialName("item_count") val itemCount: Int? = null,
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("backdrop_url") val backdropUrl: String? = null,
)

/** `library/{id}/collections`: a library's collections. */
@Serializable
internal data class SiloLibraryCollections(val collections: List<SiloCollection> = emptyList())
