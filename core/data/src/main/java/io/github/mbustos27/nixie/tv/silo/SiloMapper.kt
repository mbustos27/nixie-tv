// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MagicNumber", "TooManyFunctions")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.CastMember
import io.github.glacier_jellyfin.androidtv.core.data.media.Chapter
import io.github.glacier_jellyfin.androidtv.core.data.media.Credit
import io.github.glacier_jellyfin.androidtv.core.data.media.HdrFormat
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.Library
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryPage
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaVersion
import io.github.glacier_jellyfin.androidtv.core.data.media.PersonDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.Season
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.media.VideoQuality
import io.github.glacier_jellyfin.androidtv.core.data.media.YouTubeTrailer
import io.github.glacier_jellyfin.androidtv.core.data.media.editionOf
import io.github.glacier_jellyfin.androidtv.core.data.media.isYouTubeId
import io.github.glacier_jellyfin.androidtv.core.data.media.plainText
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * TV 1.1 (S0): Silo's answers ([SiloModels]) as Glacier's own models, so every screen shows a Silo title as it shows
 * a Jellyfin one. The counterpart of Glacier's MediaMapper, which builds image URLs from Jellyfin's tags: here every
 * picture is the presigned URL Silo gave ([SiloImages.resolve]), never built and never with a token.
 * - **Ids** go through [ids] ([SiloIds]): a title's or a season's UUID is the one Silo's Jellyfin layer gives it, so
 *   what Nixie keyed by those carries over. A name-based one is kept in the map (saved per server).
 * - A **file's** id ([MediaVersion.id], [ItemDetails.fileId]) is [SiloIdKind.MediaSource]'s UUID in the layer's 32-digit
 *   form; stream D turns it back into Silo's `file_id` with `ids.toNative(uuid, SiloIdKind.MediaSource)`.
 * - What a model holds that Silo doesn't answer stays empty: tracks (stream D), trickplay (D), TMDB's id for the
 *   trailer lookup (C).
 */
class SiloMapper(private val siloUrl: String, val ids: SiloIdMap) {

    /** A catalog card or a title's page as a card. */
    fun item(card: SiloCard): MediaItem {
        val kind = kindOf(card.type)
        val data = SiloUserData.of(card)
        val art = pictures(card, kind == ItemKind.Episode)
        val ongoing = kind == ItemKind.Series && isOngoing(card.showStatus)
        val counted = kind == ItemKind.Series || kind == ItemKind.Season
        return MediaItem(
            id = idOf(card),
            kind = kind,
            title = card.title,
            sortName = card.sortTitle,
            year = card.year ?: yearOf(card.releaseDate ?: card.firstAirDate),
            endYear = yearOf(card.lastAirDate).takeIf { kind == ItemKind.Series && !ongoing },
            ongoing = ongoing,
            communityRating = card.ratingTmdb?.toFloat(),
            officialRating = card.contentRating?.takeIf { it.isNotBlank() },
            runtimeMinutes = card.runtime ?: card.durationSeconds?.let { (it / 60).toInt() },
            runtimeMs = card.durationSeconds?.let { (it * 1000).toLong() } ?: card.runtime?.let { it * 60_000L },
            genres = card.genres,
            overview = plainText(card.overview),
            parentTitle = card.seriesTitle.takeIf { kind == ItemKind.Episode || kind == ItemKind.Season },
            seriesId = card.seriesId?.let { ids.remember(SiloIdKind.Item, it) },
            seasonNumber = card.seasonNumber,
            episodeNumber = card.episodeNumber,
            progress = data.progress?.takeIf { it > 0f },
            remainingMinutes = remainingMinutes(data),
            resumePositionMs = data.positionMs,
            unwatchedCount = data.unplayedCount?.takeIf { counted && it > 0 },
            isFavorite = data.isFavorite,
            played = data.played,
            childCount = card.seasonCount.takeIf { kind == ItemKind.Series },
            quality = quality(card.overlay),
            posterUrl = art.poster,
            thumbUrl = art.thumb,
            showThumbUrl = art.showThumb,
            backdropUrl = art.backdrop,
        )
    }

    private class Pictures(
        val poster: String?,
        val thumb: String?,
        val showThumb: String?,
        val backdrop: String?,
    )

    // an episode's card: its own still as the thumb, its show's poster and art; any other card: its own pictures
    private fun pictures(card: SiloCard, episode: Boolean): Pictures {
        val stillIsBackdrop = card.backdropIsEpisodeStill == true
        val poster = if (episode) episodePoster(card) else url(card.posterUrl)
        val still = if (episode) episodeStill(card) else null
        val thumb = still ?: url(card.thumbUrl) ?: url(card.backdropUrl) ?: url(card.seriesBackdropUrl)
        val ownBackdrop = url(card.backdropUrl).takeUnless { stillIsBackdrop }
        val backdrop = ownBackdrop ?: url(card.seriesBackdropUrl) ?: url(card.backdropUrl)
        return Pictures(poster, thumb, if (episode) url(card.seriesBackdropUrl) ?: thumb else thumb, backdrop)
    }

    private fun episodePoster(card: SiloCard): String? {
        val own = url(card.posterUrl).takeUnless { card.posterIsEpisodeStill == true }
        return url(card.seriesPosterUrl) ?: url(card.seasonPosterUrl) ?: own
    }

    private fun episodeStill(card: SiloCard): String? = when {
        card.posterIsEpisodeStill == true -> url(card.posterUrl)
        card.backdropIsEpisodeStill == true -> url(card.backdropUrl)
        else -> null
    }

    /** An episode of a season's list; [seriesId] and [seriesTitle] are the show's (the list doesn't name it). */
    fun episode(
        episode: SiloEpisode,
        seriesId: String?,
        seriesTitle: String?,
        seriesPosterUrl: String? = null,
    ): MediaItem {
        val data = SiloUserData.of(episode.userData, episode.runtime)
        val still = url(episode.stillUrl)
        return MediaItem(
            id = ids.remember(SiloIdKind.Item, episode.contentId),
            kind = ItemKind.Episode,
            title = episode.title,
            sortName = null,
            year = yearOf(episode.airDate),
            communityRating = null,
            officialRating = null,
            runtimeMinutes = episode.runtime,
            runtimeMs = episode.runtime?.let { it * 60_000L },
            genres = emptyList(),
            overview = plainText(episode.overview),
            parentTitle = seriesTitle,
            seriesId = seriesId?.let { ids.remember(SiloIdKind.Item, it) },
            seasonNumber = episode.seasonNumber,
            episodeNumber = episode.episodeNumber,
            progress = data.progress?.takeIf { it > 0f },
            remainingMinutes = remainingMinutes(data),
            resumePositionMs = data.positionMs,
            unwatchedCount = null,
            isFavorite = false,
            played = data.played,
            childCount = null,
            quality = null,
            posterUrl = url(seriesPosterUrl),
            thumbUrl = still,
            showThumbUrl = still,
            backdropUrl = still,
        )
    }

    /** A season of a show; its id is its own content id's ([SiloIdKind.Season]). */
    fun season(season: SiloSeason): Season = Season(
        id = ids.remember(SiloIdKind.Season, season.contentId),
        number = season.seasonNumber,
        name = season.title,
        unwatchedCount = season.userData?.unplayedCount,
    )

    /** A title's page (`catalog/items/{id}`). */
    fun details(card: SiloCard): ItemDetails {
        val item = item(card)
        val versions = card.versions.map { version(it, card.title) }
        val first = card.versions.firstOrNull()
        return ItemDetails(
            item = item,
            cast = card.cast.sortedBy { it.order ?: Int.MAX_VALUE }.mapNotNull(::castMember),
            tracks = null,
            trailers = trailers(card),
            seriesId = item.seriesId,
            seasonId = if (item.kind == ItemKind.Episode && card.seriesId != null && card.seasonNumber != null) {
                seasonIdOf(card.seriesId, card.seasonNumber)
            } else {
                null
            },
            premiereDate = dateOf(card.releaseDate ?: card.firstAirDate ?: card.airDate),
            seasonCount = card.seasonCount,
            episodeCount = card.episodeCount,
            chapters = first?.chapters.orEmpty().map(::chapter),
            tagline = card.tagline?.takeIf { it.isNotBlank() },
            directors = card.crew.filter { it.job.equals("Director", ignoreCase = true) }.map { it.name }.distinct(),
            studios = (card.studios.ifEmpty { card.networks }).distinct(),
            versions = if (versions.size > 1) versions else emptyList(),
            fileId = first?.let { fileIdOf(it.fileId) },
        )
    }

    /** A person's page; [credits] are their titles in this server's libraries, newest first. */
    fun person(person: SiloPerson, credits: List<SiloCard> = emptyList()): PersonDetails = PersonDetails(
        id = ids.remember(SiloIdKind.Person, person.id),
        name = person.name,
        biography = plainText(person.bio),
        born = dateOf(person.birthDate),
        birthplace = person.birthplace?.takeIf { it.isNotBlank() },
        imageUrl = url(person.photoUrl),
        isFavorite = false,
        credits = credits.map { Credit(item(it), role = null) },
        tmdbId = person.tmdbId?.toIntOrNull(),
    )

    /** One of the profile's libraries; null for a kind TV doesn't show (books, audiobooks, manga, podcasts). */
    fun library(library: SiloLibrary): Library? {
        val kind = libraryKind(library.type) ?: return null
        return Library(
            id = ids.remember(SiloIdKind.Library, library.id),
            name = library.name,
            kind = kind,
            itemCount = null,
            imageUrl = url(library.posterUrl),
        )
    }

    /** A catalog page as Glacier's [LibraryPage] (in Silo's order; [LibraryPage.total] only when Silo says it exactly). */
    fun page(page: SiloPage<SiloCard>): LibraryPage = LibraryPage(
        items = page.items.map(::item),
        total = page.total?.toInt()?.takeIf { page.totalExact },
        serverOrder = true,
    )

    fun castMember(credit: SiloCast): CastMember? {
        val person = credit.personId?.takeIf { it.isNotBlank() } ?: return null
        return CastMember(
            id = ids.remember(SiloIdKind.Person, person),
            name = credit.name,
            role = credit.character?.takeIf { it.isNotBlank() },
            imageUrl = url(credit.photoUrl),
        )
    }

    /**
     * The UUID of a card: a season's of its own kind, a collection's of the collection kind (the review's Minor 9, as
     * desktop's `SiloCatalogMap.Collection`), any other title's of the item kind.
     */
    fun idOf(card: SiloCard): UUID = when (kindOf(card.type)) {
        ItemKind.Season -> ids.remember(SiloIdKind.Season, card.contentId)
        ItemKind.Collection -> collectionId(card.contentId)
        else -> ids.remember(SiloIdKind.Item, card.contentId)
    }

    /** A collection's UUID (a library or personal collection: its `id`), as desktop keys it. */
    fun collectionId(id: String): UUID = ids.remember(SiloIdKind.Collection, id)

    /** A box set's UUID (a TMDb collection a library gathers, `catalog/box-sets`): desktop's `boxset:` form. */
    fun boxSetId(id: String): UUID = ids.remember(SiloIdKind.Collection, BOX_SET + id)

    /** A box set (`CatalogBoxSet`) as a collection card. */
    fun boxSet(set: SiloBoxSet): MediaItem = MediaItem(
        id = boxSetId(set.id),
        kind = ItemKind.Collection,
        title = set.title,
        sortName = null,
        year = set.firstYear,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = plainText(set.overview),
        parentTitle = null,
        seasonNumber = null,
        episodeNumber = null,
        progress = null,
        remainingMinutes = null,
        unwatchedCount = set.movieCount?.let { count -> (count - (set.playedCount ?: 0)).takeIf { it > 0 } },
        isFavorite = false,
        played = set.movieCount != null && set.movieCount > 0 && set.playedCount == set.movieCount,
        childCount = set.movieCount,
        quality = null,
        posterUrl = url(set.posterUrl),
        thumbUrl = url(set.backdropUrl),
        backdropUrl = url(set.backdropUrl),
    )

    /** A file's id as the layer writes a media source's: 32 hex digits. */
    fun fileIdOf(fileId: String): String = ids.remember(SiloIdKind.MediaSource, fileId).toString().replace("-", "")

    /** A season's UUID from its show and number (Silo writes `season-<provider>-<id>-<n>` from the show's id). */
    private fun seasonIdOf(seriesId: String, number: Int): UUID? {
        val show = seriesId.removePrefix("series-").takeIf { it != seriesId } ?: return null
        return ids.remember(SiloIdKind.Season, "season-$show-$number")
    }

    private fun version(version: SiloVersion, title: String): MediaVersion {
        val (width, height) = sizeOf(version.resolution)
        val name = version.editionRaw?.takeIf { it.isNotBlank() } ?: version.resolution
        return MediaVersion(
            id = fileIdOf(version.fileId),
            name = name,
            edition = editionOf(version.editionRaw, title),
            width = width,
            height = height,
            quality = VideoQuality(
                uhd = (width ?: 0) >= UHD_MIN_WIDTH,
                hdr = if (version.hdr) HdrFormat.Hdr10 else null,
            )
                .takeIf { it.uhd || it.hdr != null },
            videoCodec = version.codecVideo,
            sizeBytes = version.fileSize,
            runtimeMs = version.duration?.let { it * 1000 },
            tracks = null,
            trickplay = null,
        )
    }

    private fun chapter(chapter: SiloChapter) =
        Chapter(chapter.title, (chapter.startSeconds * 1000).toLong(), url(chapter.thumbnailUrl))

    private fun trailers(card: SiloCard): Trailers = Trailers(
        localCount = card.extras.count { it.kind.equals("trailer", ignoreCase = true) },
        youTube = card.videos
            .filter {
                it.site.equals(
                    "YouTube",
                    ignoreCase = true,
                ) && it.kind.lowercase() in TRAILER_KINDS && isYouTubeId(it.siteKey)
            }
            .sortedByDescending { it.isOfficial }
            .map { YouTubeTrailer(it.siteKey, it.name) },
    )

    private fun remainingMinutes(data: SiloUserData): Int? {
        val duration = data.durationMs ?: return null
        if (data.positionMs <= 0) return null
        return ((duration - data.positionMs) / 60_000L).toInt()
    }

    private fun url(text: String?): String? = SiloImages.resolve(siloUrl, text)

    companion object {
        private const val UHD_MIN_WIDTH = 3200
        private const val BOX_SET = "boxset:"
        private val TRAILER_KINDS = setOf("trailer", "teaser")

        fun kindOf(type: String): ItemKind = when (type.lowercase()) {
            "movie" -> ItemKind.Movie
            "series" -> ItemKind.Series
            "season" -> ItemKind.Season
            "episode" -> ItemKind.Episode
            "box_set", "boxset", "collection" -> ItemKind.Collection
            else -> ItemKind.Other
        }

        fun libraryKind(type: String): LibraryKind? = when (type.lowercase()) {
            "movies", "movie", "films" -> LibraryKind.Movies
            "series", "shows", "tv", "tvshows", "anime" -> LibraryKind.Shows
            "music" -> LibraryKind.Music
            "musicvideos", "music_videos" -> LibraryKind.MusicVideos
            "homevideos", "home_videos", "videos", "other" -> LibraryKind.HomeVideos
            else -> null
        }

        /** A show still on the air: TMDb's and TheTVDB's words for it. */
        fun isOngoing(status: String?): Boolean = when (status?.trim()?.lowercase()) {
            "continuing", "returning series", "returning", "in production", "airing", "upcoming" -> true
            else -> false
        }

        /** Width and height of a resolution Silo names ("2160p", "1080p", "4k"); nulls when it names none. */
        fun sizeOf(resolution: String?): Pair<Int?, Int?> = when (resolution?.trim()?.lowercase()) {
            "2160p", "4k", "uhd" -> 3840 to 2160
            "1440p" -> 2560 to 1440
            "1080p", "1080i", "fhd" -> 1920 to 1080
            "720p", "hd" -> 1280 to 720
            "576p", "576i" -> 720 to 576
            "480p", "480i", "sd" -> 720 to 480
            else -> null to null
        }

        /** "4K" and "HDR" of a card's best file; null for plain HD. */
        fun quality(overlay: SiloOverlay?): VideoQuality? {
            overlay ?: return null
            val uhd = (sizeOf(overlay.resolution).first ?: 0) >= UHD_MIN_WIDTH
            val hdr = hdrOf(overlay.hdr)
            return VideoQuality(uhd, hdr).takeIf { uhd || hdr != null }
        }

        /** The HDR format a badge names ("HDR10", "Dolby Vision", "HLG"...); null for SDR or none. */
        fun hdrOf(badge: String?): HdrFormat? {
            val it = badge?.trim()?.lowercase()?.takeUnless { it.isEmpty() || it in NOT_HDR } ?: return null
            return when {
                DOLBY.any { word -> word in it } -> HdrFormat.DolbyVision
                "10+" in it || "plus" in it -> HdrFormat.Hdr10Plus
                "hlg" in it -> HdrFormat.Hlg
                else -> HdrFormat.Hdr10
            }
        }

        private val NOT_HDR = setOf("sdr", "false", "none")
        private val DOLBY = listOf("dolby", "dovi", "dv")

        private fun dateOf(text: String?): LocalDate? = try {
            text?.takeIf { it.length >= 10 }?.let { LocalDate.parse(it.take(10)) }
        } catch (e: DateTimeParseException) {
            null
        }

        private fun yearOf(text: String?): Int? = dateOf(text)?.year
    }
}
