// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/*
 * TV 1.1 (S0): Silo's answers as the OpenAPI names them (only the members Nixie for TV reads; every other member is
 * left out when read). SiloMapper turns them into Glacier's own models; nothing on the screens sees these.
 */

/** Silo's JSON reader: unknown members are left out, a null where a default stands reads as the default. */
val SiloJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    isLenient = true
}

/** [root] as [serializer]'s type; [SiloFailure.Malformed] when it isn't. */
fun <T> JsonElement.siloAs(serializer: KSerializer<T>): T = try {
    SiloJson.decodeFromJsonElement(serializer, this)
} catch (e: kotlinx.serialization.SerializationException) {
    throw SiloError(SiloFailure.Malformed, ANSWERED, cause = e)
} catch (e: IllegalArgumentException) {
    throw SiloError(SiloFailure.Malformed, ANSWERED, cause = e)
}

/** The status of an answer whose body didn't fit the contract. */
private const val ANSWERED = 200

/** A catalog card (`CatalogItem`) or a title's page (`CatalogItemDetail`, which adds the members after [userState]). */
@Serializable
data class SiloCard(
    @SerialName("content_id") val contentId: String,
    /** movie, series, season, episode (audiobook, ebook, podcast, podcast_episode: not shown on TV). */
    val type: String = "",
    val title: String = "",
    @SerialName("sort_title") val sortTitle: String? = null,
    val year: Int? = null,
    val overview: String? = null,
    val genres: List<String> = emptyList(),
    @SerialName("content_rating") val contentRating: String? = null,
    @SerialName("rating_tmdb") val ratingTmdb: Double? = null,
    /** The critics' score, 0 to 100, and the title's tags: what backs a rating ([SiloMade]). */
    @SerialName("rating_rt_critic") val ratingCritics: Double? = null,
    val keywords: List<String> = emptyList(),
    /** Minutes. */
    val runtime: Int? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("position_seconds") val positionSeconds: Double? = null,
    @SerialName("progress_updated_at") val progressUpdatedAt: String? = null,
    @SerialName("series_id") val seriesId: String? = null,
    @SerialName("series_title") val seriesTitle: String? = null,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("last_air_date") val lastAirDate: String? = null,
    @SerialName("air_date") val airDate: String? = null,
    @SerialName("show_status") val showStatus: String? = null,
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("poster_is_episode_still") val posterIsEpisodeStill: Boolean? = null,
    @SerialName("backdrop_url") val backdropUrl: String? = null,
    @SerialName("backdrop_is_episode_still") val backdropIsEpisodeStill: Boolean? = null,
    @SerialName("thumb_url") val thumbUrl: String? = null,
    @SerialName("logo_url") val logoUrl: String? = null,
    @SerialName("series_poster_url") val seriesPosterUrl: String? = null,
    @SerialName("season_poster_url") val seasonPosterUrl: String? = null,
    @SerialName("series_backdrop_url") val seriesBackdropUrl: String? = null,
    /** The title to play when the card is a series or season (its next episode). */
    @SerialName("play_content_id") val playContentId: String? = null,
    /** On a continue-watching card: in_progress or next_up. */
    @SerialName("item_source") val itemSource: String? = null,
    @SerialName("user_state") val userState: SiloUserState? = null,
    @SerialName("user_data") val userData: SiloWatchRollup? = null,
    @SerialName("overlay_summary") val overlay: SiloOverlay? = null,
    // the title's page
    val tagline: String? = null,
    val cast: List<SiloCast> = emptyList(),
    val crew: List<SiloCrew> = emptyList(),
    val studios: List<String> = emptyList(),
    val networks: List<String> = emptyList(),
    @SerialName("season_count") val seasonCount: Int? = null,
    @SerialName("episode_count") val episodeCount: Int? = null,
    val versions: List<SiloVersion> = emptyList(),
    val videos: List<SiloVideo> = emptyList(),
    val extras: List<SiloExtra> = emptyList(),
    @SerialName("tmdb_id") val tmdbId: String? = null,
    @SerialName("imdb_id") val imdbId: String? = null,
)

/** The viewer's flags on a title (`CatalogItemUserState`). */
@Serializable
data class SiloUserState(
    @SerialName("is_favorite") val isFavorite: Boolean = false,
    val played: Boolean = false,
    @SerialName("in_watchlist") val inWatchlist: Boolean = false,
    @SerialName("not_interested") val notInterested: Boolean = false,
    @SerialName("unplayed_count") val unplayedCount: Int? = null,
    @SerialName("watched_count") val watchedCount: Int? = null,
)

/** A title's or a season's watching (`WatchRollup`). */
@Serializable
data class SiloWatchRollup(
    val played: Boolean = false,
    @SerialName("position_seconds") val positionSeconds: Double? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("unplayed_count") val unplayedCount: Int? = null,
    @SerialName("watched_count") val watchedCount: Int? = null,
    @SerialName("in_progress_count") val inProgressCount: Int? = null,
    @SerialName("is_in_progress") val isInProgress: Boolean? = null,
    @SerialName("last_file_id") val lastFileId: String? = null,
)

/** The best file's technical badges (`CatalogItemOverlay`). */
@Serializable
data class SiloOverlay(
    val resolution: String? = null,
    val hdr: String? = null,
    @SerialName("video_codec") val videoCodec: String? = null,
)

@Serializable
data class SiloCast(
    @SerialName("person_id") val personId: String? = null,
    val name: String = "",
    val character: String? = null,
    @SerialName("photo_url") val photoUrl: String? = null,
    val order: Int? = null,
)

@Serializable
data class SiloCrew(
    @SerialName("person_id") val personId: String? = null,
    val name: String = "",
    val job: String? = null,
    @SerialName("photo_url") val photoUrl: String? = null,
)

/** One file of a title (`FileVersion`). */
@Serializable
data class SiloVersion(
    @SerialName("file_id") val fileId: String,
    val container: String? = null,
    @SerialName("codec_video") val codecVideo: String? = null,
    @SerialName("codec_audio") val codecAudio: String? = null,
    val resolution: String? = null,
    val hdr: Boolean = false,
    /** Seconds. */
    val duration: Long? = null,
    @SerialName("file_size") val fileSize: Long? = null,
    /** Kbit/s. */
    val bitrate: Long? = null,
    @SerialName("edition_key") val editionKey: String? = null,
    @SerialName("edition_raw") val editionRaw: String? = null,
    @SerialName("file_name") val fileName: String? = null,
    val chapters: List<SiloChapter> = emptyList(),
    val intro: SiloMarker? = null,
    val credits: SiloMarker? = null,
    val recap: SiloMarker? = null,
    val preview: SiloMarker? = null,
    @SerialName("multi_episode_start") val multiEpisodeStart: Int? = null,
    @SerialName("multi_episode_end") val multiEpisodeEnd: Int? = null,
)

@Serializable
data class SiloChapter(
    val index: Int = 0,
    val title: String = "",
    @SerialName("start_seconds") val startSeconds: Double = 0.0,
    @SerialName("end_seconds") val endSeconds: Double = 0.0,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
)

/** A stretch of a file (intro, credits, recap, preview), in seconds. */
@Serializable
data class SiloMarker(val start: Double = 0.0, val end: Double = 0.0)

/** A trailer or clip on another site (`ItemVideoInfo`). */
@Serializable
data class SiloVideo(
    val kind: String = "",
    val site: String = "",
    @SerialName("site_key") val siteKey: String = "",
    val name: String? = null,
    @SerialName("is_official") val isOfficial: Boolean = false,
)

/** A trailer or extra file on the server (`ItemExtraInfo`). */
@Serializable
data class SiloExtra(
    @SerialName("content_id") val contentId: String,
    val kind: String = "",
    val title: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Long? = null,
    @SerialName("still_url") val stillUrl: String? = null,
)

/** A season of a show (`Season`): it has its own content id (`season-tvdb-73587-1`). */
@Serializable
data class SiloSeason(
    @SerialName("content_id") val contentId: String,
    @SerialName("season_number") val seasonNumber: Int? = null,
    val title: String = "",
    @SerialName("episode_count") val episodeCount: Int? = null,
    @SerialName("is_specials") val isSpecials: Boolean = false,
    val overview: String? = null,
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("play_content_id") val playContentId: String? = null,
    @SerialName("user_data") val userData: SiloWatchRollup? = null,
)

/** An episode in a season's list (`Episode`). */
@Serializable
data class SiloEpisode(
    @SerialName("content_id") val contentId: String,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    val title: String = "",
    val overview: String? = null,
    /** Minutes. */
    val runtime: Int? = null,
    @SerialName("air_date") val airDate: String? = null,
    @SerialName("still_url") val stillUrl: String? = null,
    @SerialName("still_is_episode_still") val stillIsEpisodeStill: Boolean? = null,
    @SerialName("user_data") val userData: SiloWatchRollup? = null,
)

@Serializable
data class SiloPerson(
    val id: String,
    val name: String = "",
    val bio: String? = null,
    @SerialName("birth_date") val birthDate: String? = null,
    val birthplace: String? = null,
    @SerialName("photo_url") val photoUrl: String? = null,
    @SerialName("tmdb_id") val tmdbId: String? = null,
)

/** A box set: the movies of one TMDb collection a library gathers (`CatalogBoxSet`). */
@Serializable
data class SiloBoxSet(
    val id: String,
    val title: String = "",
    val overview: String? = null,
    @SerialName("first_year") val firstYear: Int? = null,
    @SerialName("movie_count") val movieCount: Int? = null,
    @SerialName("played_count") val playedCount: Int? = null,
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("backdrop_url") val backdropUrl: String? = null,
    @SerialName("library_id") val libraryId: String? = null,
)

/** One of the profile's libraries (`UserLibrary`). */
@Serializable
data class SiloLibrary(
    val id: String,
    val name: String = "",
    /** movies, series, ... (books, audiobooks, manga and podcasts: not shown on TV). */
    val type: String = "",
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("sort_order") val sortOrder: Int = 0,
)

/** A list's cursor state (`PageInfo`). */
@Serializable
data class SiloPageInfo(
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("next_cursor") val nextCursor: String? = null,
)

/**
 * A page of a list (`CatalogBrowseCollection`, `SeasonCollection`, ...). Silo pages by cursor only: [page]'s
 * `next_cursor` reads on; [windowCursor] goes back as `cursor=` with `seek=` for a jump (never `window_cursor=`: 422).
 */
@Serializable
data class SiloPage<T>(
    val items: List<T> = emptyList(),
    val page: SiloPageInfo? = null,
    /** Items in the whole result; an estimate unless [totalExact]. */
    val total: Long? = null,
    @SerialName("total_exact") val totalExact: Boolean = false,
    @SerialName("window_cursor") val windowCursor: String? = null,
)
