// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.ui.FilterChip
import io.github.glacier_jellyfin.androidtv.ui.seasonLabel
import io.github.mbustos27.nixie.tv.trailer.ReturnFocus
import io.github.mbustos27.nixie.tv.trailer.rememberReturnFocus

/*
 * The episode page's trail (EpisodeTrail): "Show › Season 2 › Episode 5" over the episode's title, in place of the
 * crumb's plain line. The show and the season are chips (the page's own season chips, FilterChip, so every theme
 * draws them its way and shows the focus its way); the episode is plain text, it is the page.
 *
 * The page's first focus stays on Play. One Up from the buttons lands on the season (the nearest step up), Left from
 * there is the show, Down goes back to Play. Left and Right move between the two crumbs only: Right from the season
 * and Left from the show stay. Up from a crumb goes to the mini player while music is loaded, and is left to the
 * page otherwise (nothing is over the line). Back from the page a crumb opened focuses that crumb again.
 */

/** The test tags of the trail's parts. */
object EpisodeTrailTags {
    const val SHOW = "nixie-trail-show"
    const val SEASON = "nixie-trail-season"
    const val EPISODE = "nixie-trail-episode"

    /** TV 1.4.2: the mark that says Up leads here, drawn while the page's buttons have the focus. */
    const val HINT = "nixie-trail-hint"
}

/** The trail's focus: each crumb's requester, which also takes the focus back when Back returns from its page. */
@Stable
class EpisodeTrailFocus internal constructor(val show: ReturnFocus, val season: ReturnFocus) {
    /**
     * TV 1.4.2: the page's buttons have the focus ([trailHintFrom]); the line then shows its mark, a small chevron up
     * at its end. Nothing on screen said that Up from Play leads to the trail.
     */
    var buttonsFocused by mutableStateOf(false)
        internal set

    /** Where Up from the page's buttons lands: the season, else the show; null when [trail] has no step. */
    fun entry(trail: EpisodeTrail): FocusRequester? = when {
        trail.season != null -> season.requester
        trail.show != null -> show.requester
        else -> null
    }
}

@Composable
fun rememberEpisodeTrailFocus(): EpisodeTrailFocus {
    val show = rememberReturnFocus()
    val season = rememberReturnFocus()
    return remember(show, season) { EpisodeTrailFocus(show, season) }
}

/** TV 1.4.2: on the page's button row, tells [focus] whether a button has the focus (the trail's mark). */
fun Modifier.trailHintFrom(focus: EpisodeTrailFocus): Modifier = onFocusChanged { focus.buttonsFocused = it.hasFocus }

/** What a season's crumb shows: "Season 3", "Specials" for season 0, "Season" when it has no number. */
@Composable
fun trailSeasonLabel(number: Int?): String =
    if (number != null) seasonLabel(number) else stringResource(R.string.nixie_trail_season)

/**
 * The way to a season in words, as the card's menu shows it and TalkBack reads a season's crumb: "Go to Season 3",
 * "Go to Specials" for season 0, "Go to season" when it has no number.
 */
@Composable
fun goToSeasonLabel(number: Int?): String = when (number) {
    null -> stringResource(R.string.nixie_go_to_season)
    0 -> stringResource(R.string.nixie_go_to_specials)
    else -> stringResource(R.string.nixie_go_to_season_n, number)
}

/**
 * The line of [trail], which has a step to offer (the page draws its plain crumb otherwise). [onOpen] opens a crumb's
 * page; [down] is the page's Play button, [up] what is over the page (the mini player while music is loaded).
 */
@Composable
fun EpisodeTrailLine(
    trail: EpisodeTrail,
    onOpen: (DetailRoute) -> Unit,
    focus: EpisodeTrailFocus,
    modifier: Modifier = Modifier,
    down: FocusRequester? = null,
    up: FocusRequester? = null,
) {
    Row(
        modifier.focusProperties {
            down?.let { this.down = it }
            up?.let { this.up = it }
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CRUMB_GAP.dp),
    ) {
        trail.show?.let { crumb ->
            val name = crumb.title
            Crumb(
                label = name?.let { EpisodeTrail.short(it) } ?: stringResource(R.string.nixie_trail_show),
                spoken = name?.let { stringResource(R.string.nixie_trail_go_show, it) }
                    ?: stringResource(R.string.nixie_go_to_show),
                tag = EpisodeTrailTags.SHOW,
                focus = focus.show,
                // Right is the season, and nothing else; Left stays on the line's first crumb.
                left = FocusRequester.Cancel,
                right = if (trail.season != null) focus.season.requester else FocusRequester.Cancel,
                onClick = { onOpen(crumb.route) },
            )
        }
        trail.season?.let { crumb ->
            if (trail.show != null) Separator()
            Crumb(
                label = trailSeasonLabel(crumb.number),
                spoken = goToSeasonLabel(crumb.number),
                tag = EpisodeTrailTags.SEASON,
                focus = focus.season,
                // Left is the show; Right stays: focus search would leave the line for whatever is beside it.
                left = focus.show.requester.takeIf { trail.show != null },
                right = FocusRequester.Cancel,
                onClick = { onOpen(crumb.route) },
            )
        }
        trail.episodeNumber?.let { number ->
            Separator()
            Text(
                stringResource(R.string.nixie_trail_episode, number),
                // TV 1.4.2: the page's own place reads as text does (it was the dimmest thing on the line).
                style = GlacierText.body(CRUMB_FONT, FontWeight.SemiBold),
                color = GlacierColors.Ice,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(EpisodeTrailTags.EPISODE),
            )
        }
        // TV 1.4.2: its room is always kept, so the line does not move when the mark comes and goes; no words.
        Box(Modifier.size(HINT_SIZE.dp), contentAlignment = Alignment.Center) {
            if (focus.buttonsFocused) {
                Icon(
                    GlacierIcons.ChevronDown,
                    contentDescription = null,
                    tint = GlacierColors.Mist,
                    modifier = Modifier.size(HINT_SIZE.dp).rotate(HALF_TURN).testTag(EpisodeTrailTags.HINT),
                )
            }
        }
    }
}

@Composable
private fun Crumb(
    label: String,
    spoken: String,
    tag: String,
    focus: ReturnFocus,
    left: FocusRequester?,
    right: FocusRequester,
    onClick: () -> Unit,
) {
    FilterChip(
        label = label,
        active = false,
        onClick = {
            focus.opened()
            onClick()
        },
        height = CRUMB_HEIGHT,
        fontSize = CRUMB_FONT,
        modifier = Modifier
            .testTag(tag)
            .focusRequester(focus.requester)
            .focusProperties {
                this.left = left ?: FocusRequester.Cancel
                this.right = right
            }
            .semantics { contentDescription = spoken },
    )
}

@Composable
private fun Separator() {
    Text("›", style = GlacierText.body(SEPARATOR_FONT, FontWeight.SemiBold), color = GlacierColors.Mist)
}

/**
 * TV 1.4.2: the trail at the size of the page's season chips and facts line. At 17 sp in a 44 dp chip it was the smallest
 * text on the page, hard to read from the couch.
 */
internal const val CRUMB_HEIGHT = 50
internal const val CRUMB_FONT = 19
internal const val SEPARATOR_FONT = 24
private const val CRUMB_GAP = 14
private const val HINT_SIZE = 22
private const val HALF_TURN = 180f
