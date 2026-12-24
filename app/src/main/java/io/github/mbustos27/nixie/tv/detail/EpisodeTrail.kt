// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.Season
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import java.util.UUID

/*
 * The way up from an episode (desktop 1.7's item trail, ItemTrail.cs): its show and its season, each one press away.
 * The episode's page shows them as the line over its title ("Show › Season 2 › Episode 5", EpisodeTrailLine); an
 * episode's card on Home and See all has them in its menu ("Go to season", "Go to show").
 *
 * TV has no page for a season: a season is its show's page with that season chosen. So the two steps open the same
 * page and differ in where they land: the season's on the episode's own card in that season's list, the show's on the
 * page's Play button with the season chosen.
 *
 * Everything comes from what the episode already carries (its show's id and name, its season's number, and on its own
 * page its season's id): nothing is asked of the server to draw the trail. A step the episode cannot point at is left
 * out, never shown dead: no show id, no steps at all; neither a season id nor a season number, the show alone.
 */

/** One step up: its name ([title], a show's) or its number ([number], a season's), and the page it opens. */
data class TrailCrumb(
    val title: String?,
    val number: Int?,
    val route: DetailRoute,
)

/** An episode's way up; [episodeNumber] is the episode's own place, the trail's last (plain) part. */
data class EpisodeTrail(
    val show: TrailCrumb?,
    val season: TrailCrumb?,
    val episodeNumber: Int?,
) {
    /** No step to offer: the title is no episode, or it does not say which show it is of. */
    val isEmpty: Boolean get() = show == null && season == null

    companion object {
        val None = EpisodeTrail(null, null, null)

        /** A show's name on a crumb is cut past this many characters (TalkBack still reads it whole). */
        const val TITLE_MAX = 36

        /**
         * The trail of [item] as a card has it (Home, See all, a season's list): its show's id and name and its
         * season's number. On the episode's own page [seriesId] and [seasonId] are the page's, and [lookedAt] is the
         * season whose episodes the page lists (a season chip picked there): the show opens on that one.
         */
        fun of(
            item: MediaItem,
            seriesId: UUID? = item.seriesId,
            seasonId: UUID? = null,
            lookedAt: Season? = null,
        ): EpisodeTrail {
            if (item.kind != ItemKind.Episode || seriesId == null) return None
            val show = seriesId.toString()
            val number = item.seasonNumber
            val name = item.parentTitle?.trim()?.takeIf { it.isNotEmpty() }
            val showOn = lookedAt?.let { it.id to it.number } ?: (seasonId to number)
            val showCrumb = TrailCrumb(
                title = name,
                number = null,
                route = DetailRoute(
                    show,
                    themeArea = show,
                    seasonId = showOn.first?.toString(),
                    nixieSeason = showOn.second,
                ),
            )
            val seasonCrumb = if (seasonId == null && number == null) {
                null
            } else {
                TrailCrumb(
                    title = null,
                    number = number,
                    route = DetailRoute(
                        show,
                        themeArea = show,
                        seasonId = seasonId?.toString(),
                        nixieSeason = number,
                        nixieEpisodeId = item.id.toString(),
                    ),
                )
            }
            return EpisodeTrail(showCrumb, seasonCrumb, item.episodeNumber)
        }

        /** The trail on the episode's own page. */
        fun of(details: ItemDetails, lookedAt: Season? = null): EpisodeTrail =
            of(details.item, details.seriesId ?: details.item.seriesId, details.seasonId, lookedAt)

        /** [title] as a crumb shows it: whole, or cut to [max] characters with an ellipsis. */
        fun short(title: String, max: Int = TITLE_MAX): String =
            if (title.length <= max) title else title.take(max - 1).trimEnd() + "…"
    }
}

/**
 * Where a show's page opened from a trail lands: on the season numbered [seasonNumber] when the season's id is not
 * known or names no season of the show (a Silo show's season ids are the show's own), and on the card of [episodeId]
 * in that season's list.
 */
data class TrailLanding(val seasonNumber: Int?, val episodeId: UUID?) {
    /** The season to open on among the show's [seasons]; null when the route names none or the show has no such one. */
    fun seasonOf(seasons: List<Season>): Season? =
        seasonNumber?.let { number -> seasons.firstOrNull { it.number == number } }

    /**
     * As [seasonOf], for a show with more than one season of that number (a server lists two "Season 1"s for a show
     * kept in two folders): the one whose [episodes] hold the episode to land on, else the first. The seasons'
     * episodes are asked for only then.
     */
    suspend fun seasonOf(seasons: List<Season>, episodes: suspend (Season) -> List<MediaItem>): Season? {
        val numbered = seasons.filter { seasonNumber != null && it.number == seasonNumber }
        if (numbered.size < 2 || episodeId == null) return numbered.firstOrNull()
        return numbered.firstOrNull { season -> episodes(season).any { it.id == episodeId } } ?: numbered.first()
    }

    companion object {
        /** What [route] asks for; an id that is no id asks for nothing. */
        fun of(route: DetailRoute): TrailLanding = TrailLanding(
            seasonNumber = route.nixieSeason,
            episodeId = route.nixieEpisodeId?.let { runCatching { UUID.fromString(it) }.getOrNull() },
        )
    }
}
