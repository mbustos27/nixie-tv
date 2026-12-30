// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillButton
import io.github.glacier_jellyfin.androidtv.detail.DetailState
import io.github.glacier_jellyfin.androidtv.ui.PageEdge
import io.github.mbustos27.nixie.tv.home.requestFocusWhenReady

/** TV 1.5.5: what a show's (or an episode's) page couldn't read, for its words and Try again; null for nothing. */
val DetailState.nixieUnread: Int?
    get() = when {
        nixieSeasonsUnread -> R.string.nixie_seasons_unread
        nixieEpisodesUnread -> R.string.nixie_episodes_unread
        else -> null
    }

/** TV 1.5.5: a show with no episode known to play (nothing could be read): its page has no Play. */
val DetailState.nixieNoPlay: Boolean
    get() = item?.kind == ItemKind.Series && nixieUnread != null && nextEpisode == null && episodes.isEmpty()

/** TV 1.5.5: the focus of [UnreadSeasons]'s Try again, kept by the page: it goes back to Play once the read worked. */
class UnreadFocus {
    val requester = FocusRequester()

    /** Try again holds the focus, or held it when it went away with its words ([unread]). */
    internal var held = false
    internal var unread = false
}

/**
 * TV 1.5.5 (parity with desktop 1.24.1): the page of a show whose seasons (or the listed season's episodes) the server
 * didn't give says so where they would be, with Try again. Without an episode to play the page has no Play either, and
 * Try again takes the focus; once a press of it worked, Play does.
 */
@Composable
fun rememberUnreadFocus(state: DetailState, play: FocusRequester): UnreadFocus {
    val focus = remember { UnreadFocus() }
    focus.unread = state.nixieUnread != null
    LaunchedEffect(state.nixieNoPlay) { if (state.nixieNoPlay) requestFocusWhenReady({ focus.requester }) }
    LaunchedEffect(state.nixieUnread == null) {
        if (state.nixieUnread != null || !focus.held) return@LaunchedEffect
        focus.held = false
        requestFocusWhenReady({ play })
    }
    return focus
}

/** The words and the button, in the page's list. */
@Composable
fun UnreadSeasons(
    state: DetailState,
    focus: UnreadFocus,
    onAgain: () -> Unit,
) {
    val words = state.nixieUnread ?: return
    Column(
        Modifier.padding(start = PageEdge.dp, end = PageEdge.dp, top = 44.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(stringResource(words), style = GlacierText.body(21), color = GlacierColors.Mist)
        PillButton(
            stringResource(R.string.action_retry),
            onClick = onAgain,
            primary = true,
            modifier = Modifier
                .focusRequester(focus.requester)
                // the button going away with the words is not the person leaving it
                .onFocusChanged { if (it.isFocused || focus.unread) focus.held = it.isFocused },
        )
    }
}
