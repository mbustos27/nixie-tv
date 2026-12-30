package io.github.glacier_jellyfin.androidtv.detail

import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.Season
import io.github.glacier_jellyfin.androidtv.core.data.media.versionLabels
import io.github.glacier_jellyfin.androidtv.core.designsystem.ActionButton
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierShapes
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.LocalAccent
import io.github.glacier_jellyfin.androidtv.core.designsystem.OptionRow
import io.github.glacier_jellyfin.androidtv.core.designsystem.OptionsPanel
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillButton
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillShape
import io.github.glacier_jellyfin.androidtv.core.designsystem.SpinningDiamond
import io.github.glacier_jellyfin.androidtv.core.designsystem.blockKeysWhile
import io.github.glacier_jellyfin.androidtv.core.designsystem.rememberEdgeSpec
import io.github.glacier_jellyfin.androidtv.core.designsystem.rememberRowPivotSpec
import io.github.glacier_jellyfin.androidtv.music.LocalNowPlaying
import io.github.glacier_jellyfin.androidtv.music.MINI_PLAYER_TOP
import io.github.glacier_jellyfin.androidtv.music.MiniPlayer
import io.github.glacier_jellyfin.androidtv.navigation.MINI_PLAYER_END
import io.github.glacier_jellyfin.androidtv.parental.PinDialog
import io.github.glacier_jellyfin.androidtv.parental.showsLock
import io.github.glacier_jellyfin.androidtv.player.serverCodecText
import io.github.glacier_jellyfin.androidtv.ui.Artwork
import io.github.glacier_jellyfin.androidtv.ui.CollectEvents
import io.github.glacier_jellyfin.androidtv.ui.DetailBackdrop
import io.github.glacier_jellyfin.androidtv.ui.FactsRow
import io.github.glacier_jellyfin.androidtv.ui.FilterChip
import io.github.glacier_jellyfin.androidtv.ui.GridCard
import io.github.glacier_jellyfin.androidtv.ui.ImagePageGround
import io.github.glacier_jellyfin.androidtv.ui.LocalCardSizes
import io.github.glacier_jellyfin.androidtv.ui.MediaRow
import io.github.glacier_jellyfin.androidtv.ui.PageEdge
import io.github.glacier_jellyfin.androidtv.ui.ProgressBar
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.glacier_jellyfin.androidtv.ui.qualityText
import io.github.glacier_jellyfin.androidtv.ui.runtimeText
import io.github.glacier_jellyfin.androidtv.ui.seasonLabel
import io.github.glacier_jellyfin.androidtv.ui.yearText
import io.github.mbustos27.nixie.tv.designsystem.NixiePictureMark
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.asAccentText
import io.github.mbustos27.nixie.tv.designsystem.nixiePlayArea
import io.github.mbustos27.nixie.tv.detail.CardReturn
import io.github.mbustos27.nixie.tv.detail.EpisodeTrail
import io.github.mbustos27.nixie.tv.detail.EpisodeTrailLine
import io.github.mbustos27.nixie.tv.detail.NIXIE_LAND_ON_SEASON
import io.github.mbustos27.nixie.tv.detail.UnreadSeasons
import io.github.mbustos27.nixie.tv.detail.cardReturn
import io.github.mbustos27.nixie.tv.detail.cardReturnPage
import io.github.mbustos27.nixie.tv.detail.nixieNoPlay
import io.github.mbustos27.nixie.tv.detail.rememberCardReturn
import io.github.mbustos27.nixie.tv.detail.rememberEpisodeTrailFocus
import io.github.mbustos27.nixie.tv.detail.rememberUnreadFocus
import io.github.mbustos27.nixie.tv.detail.trailHintFrom
import io.github.mbustos27.nixie.tv.play.playLabelText
import io.github.mbustos27.nixie.tv.play.rememberEndsAtClock
import io.github.mbustos27.nixie.tv.trailer.NixieTrailerWarmup
import io.github.mbustos27.nixie.tv.trailer.ReturnFocus
import io.github.mbustos27.nixie.tv.trailer.TmdbTrailers
import io.github.mbustos27.nixie.tv.trailer.nixieWarmTrailerOnFocus
import io.github.mbustos27.nixie.tv.trailer.rememberReturnFocus
import io.github.mbustos27.nixie.tv.trailer.returnFocusPage
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import kotlinx.coroutines.delay

private const val MEDIA_BACKDROP = 760
private const val EPISODE_BACKDROP = 720

/** Height of the part above the first row; focus there scrolls the page to the top. */
internal const val HEADER_REGION = 700

/** The same on every detail page: room between the buttons and the first row of cards, */
internal const val FIRST_ROW_TOP = 48

/** and below the last row, so it scrolls clear of the screen's bottom edge. */
internal const val LAST_ROW_BOTTOM = 120

private val MusicKinds = setOf(ItemKind.Album, ItemKind.Artist, ItemKind.Playlist)

/** Titles with the film page: one video to play (or a show with its seasons). */
private val VideoKinds = setOf(ItemKind.Movie, ItemKind.Series, ItemKind.MusicVideo)

@Composable
fun DetailScreen(
    onNavigate: (UiEvent.Navigate) -> Unit,
    onBack: () -> Unit,
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectEvents(viewModel.events, onNavigate)
    val details = state.details
    val pinPrompt by viewModel.pin.prompt.collectAsStateWithLifecycle()
    LaunchedEffect(state.leave) { if (state.leave) onBack() }

    val nowPlaying = LocalNowPlaying.current
    val pageFocus = remember { FocusRequester() }
    val miniFocus = remember { FocusRequester() }

    // A locked title asks for its PIN with no details yet: the dialog must stay operable.
    // A loader covers the page: the remote must not reach the navigation or anything else behind it.
    Box(
        Modifier.fillMaxSize().blockKeysWhile(details == null && !state.failed && pinPrompt == null, takeFocus = true),
    ) {
        // Down from the mini player lands where Up left.
        Box(Modifier.fillMaxSize().focusRequester(pageFocus).focusRestorer()) {
            CompositionLocalProvider(LocalMiniPlayerFocus provides miniFocus.takeIf { nowPlaying != null }) {
                when {
                    // Nixie (TV 1.5.5): also a page whose titles, songs or next episode's own page didn't load: the page
                    // before it stayed, with a Play that did nothing (or played another episode than the one picked).
                    state.failed -> ErrorState(onRetry = viewModel::load)

                    details == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        SpinningDiamond(110)
                    }

                    details.item.kind in VideoKinds -> MediaDetail(state, details, viewModel)

                    details.item.kind == ItemKind.Episode -> EpisodeDetail(state, details, viewModel)

                    details.item.kind == ItemKind.Collection -> CollectionDetail(state, details, viewModel)

                    details.item.kind in MusicKinds -> MusicDetail(state, details, viewModel)

                    else -> ComingSoonScreen(details.item.title, onBack = onBack)
                }
            }
        }
        // Detail pages have no top navigation: the mini player sits where it would be.
        if (nowPlaying != null) {
            MiniPlayer(
                nowPlaying = nowPlaying,
                onClick = viewModel::openNowPlaying,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = MINI_PLAYER_TOP.dp, end = MINI_PLAYER_END.dp)
                    .focusRequester(miniFocus)
                    .focusProperties { down = pageFocus },
            )
        }
        val panel = state.trackPanel
        if (panel != null && details != null) TrackSheet(panel, state, details, viewModel)
        val seasonSheet = state.seasonSheet
        if (seasonSheet != null && details != null) {
            SeasonSheet(
                season = state.seasons.firstOrNull { it.id == seasonSheet.id } ?: seasonSheet,
                showTitle = details.item.title,
                onToggle = { viewModel.toggleSeasonPlayed(seasonSheet) },
                onDismiss = viewModel::closeSeasonOptions,
            )
        }
        // A show and its episode pages share one theme song, so moving between them keeps it going.
        val themeArea =
            details?.let { d -> ((if (d.item.kind == ItemKind.Episode) d.seriesId else null) ?: d.item.id).toString() }
                ?: viewModel.routeThemeArea
        if (themeArea != null) ThemeSong(themeArea, source = state.themeSong)
        pinPrompt?.let { PinDialog(it, onKey = viewModel.pin::key, onDismiss = viewModel::dismissPin) }
    }
}

/** The mini player of a detail page while music is loaded, for Up from the page's buttons. */
internal val LocalMiniPlayerFocus = compositionLocalOf<FocusRequester?> { null }

/** Up from the buttons in this row goes to the [mini] player; focus search does not get there out of the page's list. */
internal fun Modifier.upTo(mini: FocusRequester?): Modifier = if (mini == null) this else focusProperties { up = mini }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaDetail(
    state: DetailState,
    details: ItemDetails,
    viewModel: DetailViewModel,
) {
    val item = details.item
    val listState = rememberLazyListState()
    val playReturn = rememberReturnFocus() // Nixie (TV 1.5.5): Back from the player is on Play (or Resume) again
    val playFocus = playReturn.requester
    var initialFocusDone by rememberSaveable(item.id) { mutableStateOf(false) }
    val trailerReturn = rememberReturnFocus() // Nixie (TV-S3)
    // Nixie (tv-gate-b): Back focuses the episode or cast card opened; (episode trail) a show opened from an
    // episode's season lands on that episode's card.
    val cardReturn = rememberCardReturn(landOn = viewModel.nixieLandOn)
    NixieTrailerWarmup(details) // Nixie (TV-S9): the YouTube trailer's player made ahead once the page is drawn
    val nixieUnread = rememberUnreadFocus(state, playFocus) // Nixie (TV 1.5.5)

    // Nixie (tv-fix-b): a key pressed on the page drops a return still waiting for its card.
    val nixiePage = Modifier.cardReturnPage(cardReturn).returnFocusPage(playReturn)
    Box(Modifier.fillMaxSize().background(ImagePageGround).then(nixiePage)) {
        ScrollingBackdrop(item.backdropUrl, MEDIA_BACKDROP, listState)
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberRowPivotSpec(listState, HEADER_REGION)) {
            // Nixie (TV 1.4.2): NixiePictureMark after the list (the gate's place of the theme's picture set apart).
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                item(key = "header") {
                    // Nixie (TV 1.4.2, text clear of pictures): a theme whose backdrop stands its picture at the right
                    // says where the text ends (NixieSlots.item.textEnd); the column stops there, buttons and all.
                    val nixieTextEnd = NixieTheme.slots.item.textEnd?.invoke(MEDIA_BACKDROP)
                    Column(
                        Modifier
                            .then(if (nixieTextEnd != null) Modifier.widthIn(max = nixieTextEnd.dp) else Modifier)
                            .padding(
                                start = PageEdge.dp,
                                end = if (nixieTextEnd != null) 0.dp else PageEdge.dp,
                                top = 130.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        Crumb(
                            listOfNotNull(
                                stringResource(
                                    if (item.kind == ItemKind.Series) {
                                        R.string.library_shows
                                    } else {
                                        R.string.library_movies
                                    },
                                ),
                                state.season?.number?.let { seasonLabel(it) }.takeIf { item.kind == ItemKind.Series },
                            ).joinToString(" · "),
                        )
                        Title(item.title, size = 84, maxWidth = 1180)
                        FactsRow(item, mediaFacts(details), tech = techLine(details))
                        item.overview?.let { Overview(it, maxWidth = 900) }
                        Row(
                            // Nixie: a theme's frame for the Play area (NixieSlots.item.playArea).
                            Modifier.padding(top = 10.dp).upTo(LocalMiniPlayerFocus.current).nixiePlayArea(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (!state.nixieNoPlay) PlayButtons(state, item, viewModel, playReturn) // Nixie (TV 1.5.5)
                            ActionButton(
                                onClick = viewModel::toggleFavorite,
                                icon = if (item.isFavorite) GlacierIcons.HeartFilled else GlacierIcons.Heart,
                                on = item.isFavorite,
                                contentDescription = stringResource(
                                    if (item.isFavorite) R.string.action_unfavorite else R.string.action_favorite,
                                ),
                            )
                            SeenButton(item.played, onClick = viewModel::togglePlayed)
                            // Nixie (tv103): also for a film or show TMDB may have a trailer for (asked on the press).
                            if (TmdbTrailers.offers(details, viewModel.nixieTmdbTrailers)) {
                                ActionButton(
                                    // Nixie (TV-S3): Back from the trailer lands on this button again.
                                    onClick = {
                                        trailerReturn.opened()
                                        viewModel.playTrailer()
                                    },
                                    label = stringResource(R.string.detail_trailer),
                                    // Nixie (TV-S9): the focus makes the trailer's player ahead again, if it was let go.
                                    modifier = Modifier.focusRequester(trailerReturn.requester)
                                        .nixieWarmTrailerOnFocus(details),
                                )
                            }
                            if (nixieTextEnd == null &&
                                (item.kind == ItemKind.Movie || item.kind == ItemKind.MusicVideo)
                            ) {
                                TrackChips(state, details, viewModel)
                            }
                        }
                        // Nixie (TV 1.4.2): in the shorter column the track chips have a line of their own under the
                        // buttons, one Down from Play (beside them they were laid over the picture).
                        if (nixieTextEnd != null && nixieHasTrackChips(details)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                TrackChips(state, details, viewModel, divider = false)
                            }
                        }
                    }
                    LaunchedEffect(item.id) {
                        if (!initialFocusDone) {
                            withFrameNanos { }
                            initialFocusDone = runCatching { playFocus.requestFocus() }.isSuccess
                        }
                    }
                }
                // Nixie (TV 1.5.5): seasons that couldn't be read, where they would be
                if (item.kind == ItemKind.Series && state.nixieSeasonsUnread) {
                    item(key = "unread") { UnreadSeasons(state, nixieUnread, onAgain = viewModel::nixieReadAgain) }
                }
                if (item.kind == ItemKind.Series && state.seasons.isNotEmpty() && !state.nixieSeasonsUnread) {
                    item(key = "seasons") {
                        // Nixie (TV 1.4.2): a show opened from an episode's trail lands on that season's chip.
                        SeasonChips(
                            state,
                            viewModel,
                            landing = cardReturn,
                            landSeason = viewModel.nixieLandSeason,
                            end = NixieTheme.slots.item.textEnd?.invoke(MEDIA_BACKDROP),
                        )
                    }
                    item(key = "episodes") {
                        UnreadSeasons(state, nixieUnread, onAgain = viewModel::nixieReadAgain) // Nixie (TV 1.5.5)
                        EpisodeRow(
                            episodes = state.episodes,
                            focusIndex = state.focusEpisode,
                            currentId = null,
                            onClick = viewModel::openEpisode,
                            modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
                            returnTo = cardReturn, // Nixie (tv-gate-b)
                        )
                    }
                }
                if (details.cast.isNotEmpty()) {
                    item(key = "cast") {
                        MediaRow(
                            title = stringResource(R.string.detail_cast),
                            gap = LocalCardSizes.current.castGap,
                            modifier = Modifier.padding(top = FIRST_ROW_TOP.dp),
                        ) {
                            items(
                                details.cast,
                                key = { it.id },
                            ) { person ->
                                CastCard(
                                    person.name,
                                    person.role,
                                    person.imageUrl,
                                    onClick = { viewModel.openPerson(person) },
                                    // Nixie (tv-gate-b): Back from the person focuses this card again.
                                    modifier = Modifier.cardReturn(cardReturn, person.id.toString()),
                                )
                            }
                        }
                    }
                }
                if (state.similar.isNotEmpty()) {
                    item(key = "similar") {
                        // Without a cast row this row sits right under the buttons, so it takes the cast row's gap.
                        MediaRow(
                            title = stringResource(R.string.detail_similar),
                            bottomPadding = LAST_ROW_BOTTOM,
                            modifier = Modifier.padding(top = if (details.cast.isEmpty()) FIRST_ROW_TOP.dp else 0.dp),
                        ) {
                            items(state.similar, key = { it.id }) { similar ->
                                GridCard(
                                    imageUrl = similar.posterUrl,
                                    title = similar.title,
                                    caption = yearText(similar),
                                    onClick = { viewModel.openSimilar(similar) },
                                    watched = similar.played,
                                    locked = similar.showsLock(),
                                )
                            }
                        }
                    }
                }
            }
        }
        // Nixie (TV 1.4.2): where the theme's picture set apart stands, for the gate; it scrolls with the backdrop.
        NixiePictureMark(
            MEDIA_BACKDROP,
            Modifier.graphicsLayer {
                translationY = if (listState.firstVisibleItemIndex == 0) {
                    -listState.firstVisibleItemScrollOffset.toFloat()
                } else {
                    -MEDIA_BACKDROP.dp.toPx()
                }
            },
        )
    }
}

@Suppress("MultiLineIfElse") // Nixie (episode trail): Glacier's Crumb lines stay as they are, behind an if
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeDetail(
    state: DetailState,
    details: ItemDetails,
    viewModel: DetailViewModel,
) {
    val episode = details.item
    val listState = rememberLazyListState()
    // Nixie (TV 1.5.5): Back from the player is on Play (or Resume) again, and from the show's page on Go to show. The
    // page is composed anew then, its first focus is spent, and the focus went to the first thing on it: the trail.
    val playReturn = rememberReturnFocus()
    val showReturn = rememberReturnFocus()
    val playFocus = playReturn.requester
    var initialFocusDone by rememberSaveable(details.item.id) { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    // Nixie (episode trail): the crumb's show and season are one press each (EpisodeTrailLine), one Up from Play.
    val nixieTrail = remember(details, state.season) { EpisodeTrail.of(details, lookedAt = state.season) }
    val nixieTrailFocus = rememberEpisodeTrailFocus()
    val nixieUnread = rememberUnreadFocus(state, playFocus) // Nixie (TV 1.5.5)

    Box(Modifier.fillMaxSize().background(ImagePageGround).returnFocusPage(playReturn, showReturn)) {
        ScrollingBackdrop(episode.backdropUrl, EPISODE_BACKDROP, listState, episode = true) // Nixie (TV 1.4.2)
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberRowPivotSpec(listState, HEADER_REGION)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                item(key = "header") {
                    Row(
                        Modifier.padding(start = PageEdge.dp, end = PageEdge.dp, top = 126.dp),
                        horizontalArrangement = Arrangement.spacedBy(56.dp),
                    ) {
                        EpisodeStill(episode)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            val season = episode.seasonNumber
                            val number = episode.episodeNumber
                            // Nixie (episode trail): in place of the crumb's plain line, which stays for an episode
                            // with no step up.
                            if (!nixieTrail.isEmpty) {
                                EpisodeTrailLine(
                                    nixieTrail,
                                    onOpen = viewModel::nixieOpenTrail,
                                    focus = nixieTrailFocus,
                                    down = playFocus,
                                    up = LocalMiniPlayerFocus.current,
                                )
                            }
                            if (nixieTrail.isEmpty) {
                                Crumb(
                                    if (season != null && number != null) {
                                        stringResource(
                                            R.string.episode_crumb,
                                            episode.parentTitle.orEmpty(),
                                            season,
                                            number,
                                        )
                                    } else {
                                        episode.parentTitle.orEmpty()
                                    },
                                )
                            }
                            Title(episode.title, size = 64, maxWidth = 1000)
                            val aired = details.premiereDate?.format(
                                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale),
                            )
                            FactsRow(
                                episode,
                                listOfNotNull(
                                    episode.runtimeMinutes?.takeIf { it > 0 }?.let { runtimeText(it) },
                                    endsAtText(episode),
                                    aired,
                                ),
                                tech = techLine(details),
                                size = 19,
                            )
                            episode.overview?.let { Overview(it, maxWidth = 760) }
                            val progress = episode.progress
                            val left = episode.remainingMinutes
                            if (progress != null && left != null) {
                                Text(
                                    stringResource(R.string.episode_progress, (progress * 100).toInt(), left),
                                    style = GlacierText.body(18, FontWeight.SemiBold),
                                    // Nixie: text in a picked accent reads at 4.5:1 (asAccentText).
                                    color = LocalAccent.current.main.asAccentText(),
                                )
                            }
                            Row(
                                // Nixie: a theme's frame for the Play area (NixieSlots.item.playArea).
                                // Nixie (episode trail): Up from the buttons is the trail, the mini player over it.
                                Modifier
                                    .padding(top = 6.dp)
                                    .upTo(nixieTrailFocus.entry(nixieTrail) ?: LocalMiniPlayerFocus.current)
                                    // Nixie (TV 1.4.2): the trail's mark, "Up leads here"
                                    .trailHintFrom(nixieTrailFocus)
                                    .nixiePlayArea(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                PlayButtons(state, episode, viewModel, playReturn, episodeLabel = true)
                                SeenButton(episode.played, onClick = viewModel::togglePlayed)
                                ActionButton(
                                    onClick = viewModel::toggleFavorite,
                                    icon = if (episode.isFavorite) GlacierIcons.HeartFilled else GlacierIcons.Heart,
                                    on = episode.isFavorite,
                                    contentDescription = stringResource(
                                        if (episode.isFavorite) R.string.action_unfavorite else R.string.action_favorite,
                                    ),
                                )
                                // Nixie (TV 1.1.1, F3): the way up to the show, whatever opened the episode (rule 8).
                                if (details.seriesId != null) {
                                    ActionButton(
                                        onClick = {
                                            showReturn.opened()
                                            viewModel.nixieGoToShow()
                                        },
                                        label = stringResource(R.string.nixie_go_to_show),
                                        modifier = Modifier.focusRequester(showReturn.requester),
                                    )
                                }
                                TrackChips(state, details, viewModel)
                            }
                        }
                    }
                    LaunchedEffect(episode.id) {
                        // Nixie (TV 1.5.5): the page moved on after a stop: the focus stays where the person has it
                        if (!initialFocusDone && state.nixieMovedTo != episode.id) {
                            withFrameNanos { }
                            initialFocusDone = runCatching { playFocus.requestFocus() }.isSuccess
                        }
                    }
                }
                // Nixie (TV 1.1.1, F3): the show's season chips above the row, which lists the chosen season's episodes.
                val seasonChips = state.seasons.size > 1
                if (state.episodes.size > 1 || seasonChips || state.nixieEpisodesUnread) { // Nixie (TV 1.5.5)
                    item(key = "more") {
                        Text(
                            stringResource(
                                R.string.episode_more,
                                state.season?.number?.let { seasonLabel(it) }
                                    ?: state.season?.name?.takeIf { it.isNotEmpty() }
                                    ?: seasonLabel(episode.seasonNumber ?: 1),
                            ),
                            style = GlacierText.display(28),
                            color = GlacierColors.Ice,
                            modifier = Modifier.padding(start = PageEdge.dp, top = 44.dp),
                        )
                        if (seasonChips) {
                            SeasonChips(
                                state,
                                viewModel,
                                onPick = viewModel::nixieShowSeason,
                                onOptions = null,
                                top = 18,
                            )
                        }
                        UnreadSeasons(state, nixieUnread, onAgain = viewModel::nixieReadAgain) // Nixie (TV 1.5.5)
                        EpisodeRow(
                            episodes = state.episodes,
                            focusIndex = state.focusEpisode,
                            currentId = episode.id,
                            onClick = viewModel::showEpisode,
                            modifier = Modifier.padding(bottom = 70.dp),
                        )
                    }
                }
            }
        }
    }
}

/** The backdrop scrolls away with the page, as it sits at the top of the design's scroll container. */
@Composable
internal fun ScrollingBackdrop(
    url: String?,
    height: Int,
    listState: LazyListState,
    // Nixie (TV 1.4.2): an episode's page (NixieSlots.item.episodeBackdrop).
    episode: Boolean = false,
) {
    DetailBackdrop(
        url = url,
        height = height,
        episode = episode,
        modifier = Modifier.graphicsLayer {
            translationY =
                if (listState.firstVisibleItemIndex == 0) {
                    -listState.firstVisibleItemScrollOffset.toFloat()
                } else {
                    -size.height
                }
        },
    )
}

/** One line; too long, it gives up [overflow]'s end (a folder path keeps its nearest part with a start ellipsis). */
@Composable
internal fun Crumb(text: String, overflow: TextOverflow = TextOverflow.Ellipsis) {
    // Nixie: a theme's crumb line (NixieSlots.item.crumb).
    NixieTheme.slots.item.crumb?.let { return it(text.uppercase()) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            GlacierIcons.ChevronLeft,
            contentDescription = null,
            tint = GlacierColors.Mist,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text.uppercase(),
            style = GlacierText.body(17).copy(letterSpacing = 0.06.em),
            color = GlacierColors.Mist,
            maxLines = 1,
            overflow = overflow,
        )
    }
}

@Composable
internal fun Title(
    text: String,
    size: Int,
    maxWidth: Int,
) {
    // Nixie: a theme's title (NixieSlots.item.title).
    NixieTheme.slots.item.title?.let { return it(text, size, maxWidth) }
    Text(
        text,
        style = GlacierText.display(size)
            .copy(lineHeight = (size * 1.03).sp, shadow = Shadow(Color(0x99000000), blurRadius = 30f)),
        color = GlacierColors.Ice,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = maxWidth.dp),
    )
}

@Composable
internal fun Overview(text: String, maxWidth: Int) {
    Text(
        text,
        style = GlacierText.body(21).copy(lineHeight = 34.sp),
        color = GlacierColors.Ice,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = maxWidth.dp),
    )
}

/** Play or resume, plus "From start" when there is progress (design `detBtnData`). */
@Composable
private fun PlayButtons(
    state: DetailState,
    item: MediaItem,
    viewModel: DetailViewModel,
    back: ReturnFocus, // Nixie (TV 1.5.5): was the button's FocusRequester
    episodeLabel: Boolean = false,
) {
    // A show resumes its next episode.
    val target = if (item.kind == ItemKind.Series) state.nextEpisode else item
    val left = target?.remainingMinutes?.takeIf { target.progress != null }
    // Nixie (TV 1.4.2): the label is worked out under a key of its own, before the button. Its words come from one
    // branch or another, and a change of branch after the page opened (a show's next episode arriving, a film's or
    // an episode's progress) took the button that follows out and drew it anew: the focus it held went to the next
    // thing that could take it, Favorite on a show's page. (EpisodeTrailScreenTest: Play keeps the focus when the next
    // episode comes late; without the key it fails, as a plain `val` and among the button's arguments.)
    val label = key(PLAY_LABEL_KEY) {
        // Nixie: "Resume S1 E4", "Play S2 E1" for an episode or a show's next one; Glacier's label for a film.
        playLabelText(target) ?: when {
            // The episode page already shows "x % watched · y min left" above the buttons.
            left != null && episodeLabel -> stringResource(R.string.hero_resume)

            left != null -> stringResource(R.string.detail_resume_left, left)

            episodeLabel -> stringResource(R.string.episode_play)

            else -> stringResource(R.string.hero_play)
        }
    }
    ActionButton(
        onClick = {
            back.opened()
            viewModel.play()
        },
        label = label,
        icon = GlacierIcons.Play,
        primary = true,
        modifier = Modifier.focusRequester(back.requester),
    )
    if (left != null && item.kind != ItemKind.Series) {
        // Nixie: "Play from the start".
        ActionButton(
            onClick = {
                back.opened()
                viewModel.play(fromStart = true)
            },
            label = stringResource(R.string.nixie_play_from_start),
        )
    }
}

private const val PLAY_LABEL_KEY = "play-label"

@Composable
internal fun SeenButton(played: Boolean, onClick: () -> Unit) {
    ActionButton(
        onClick = onClick,
        icon = if (played) GlacierIcons.SeenFilled else GlacierIcons.Seen,
        iconMark = if (played) GlacierIcons.SeenMark else null,
        on = played,
        contentDescription = stringResource(
            if (played) R.string.action_mark_unwatched else R.string.action_mark_watched,
        ),
    )
}

@Composable
private fun RowScope.TrackChips(
    state: DetailState,
    details: ItemDetails,
    viewModel: DetailViewModel,
    // Nixie (TV 1.4.2): no divider when the chips have a line of their own.
    divider: Boolean = true,
) {
    val tracks = details.tracks
    val versions = details.versions
    if (!nixieHasTrackChips(details)) return
    val versionFocus = remember { FocusRequester() }
    val audioFocus = remember { FocusRequester() }
    val subtitleFocus = remember { FocusRequester() }
    // Closing the sheet hands focus back to the chip that opened it; left alone,
    // it lands on the first button and the next OK would start playback.
    var opened by remember { mutableStateOf<TrackKind?>(null) }
    LaunchedEffect(state.trackPanel) {
        val panel = state.trackPanel
        if (panel != null) {
            opened = panel
            return@LaunchedEffect
        }
        val kind = opened ?: return@LaunchedEffect
        opened = null
        withFrameNanos { }
        val focus = when (kind) {
            TrackKind.Version -> versionFocus
            TrackKind.Audio -> audioFocus
            TrackKind.Subtitles -> subtitleFocus
        }
        runCatching { focus.requestFocus() }
    }
    if (divider) ActionDivider()
    val theatrical = stringResource(R.string.version_theatrical)
    val labels = remember(versions, theatrical) { versionLabels(versions, theatrical) }
    val version = state.selection?.versionId?.let { labels[it] }
    // A size ("2160p") always fits; the name of a cut may be long.
    val cutNames = versions.any { it.edition != null }
    val audio = tracks?.audio?.takeIf { it.isNotEmpty() }?.let { list ->
        trackChipContent(list.firstOrNull { it.index == state.selection?.audio }, subtitle = false)
    }
    val subtitles = tracks?.let {
        trackChipContent(
            it.subtitles.firstOrNull { track -> track.index == state.selection?.subtitle },
            subtitle = true,
        )
    }
    // The row may be short (episodes): the chips keep their width while they fit, else they share the rest in halves.
    // The version chip ("2160p") is short and keeps its width: the track chips give way. A cut's name stops at a width.
    Layout(
        content = {
            if (version != null) {
                TrackChip(
                    TrackChipContent(version, null),
                    icon = null,
                    onClick = { viewModel.openTracks(TrackKind.Version) },
                    modifier = Modifier.focusRequester(versionFocus),
                )
            }
            if (audio != null) {
                TrackChip(
                    audio,
                    icon = GlacierIcons.Speaker,
                    onClick = { viewModel.openTracks(TrackKind.Audio) },
                    modifier = Modifier.focusRequester(audioFocus),
                )
            }
            if (subtitles != null) {
                TrackChip(
                    subtitles,
                    icon = GlacierIcons.Subtitles,
                    onClick = { viewModel.openTracks(TrackKind.Subtitles) },
                    modifier = Modifier.focusRequester(subtitleFocus),
                )
            }
        },
        modifier = Modifier.weight(1f, fill = false),
    ) { chips, constraints ->
        val natural = chips.map { it.maxIntrinsicWidth(constraints.maxHeight) }
        val versionMax = if (cutNames) VERSION_CHIP_MAX.roundToPx() else Int.MAX_VALUE
        // Nixie (TV 1.4.2): a chip is drawn only with room for its words. In a row with no room left the chips stood
        // as empty boxes; now the last ones give way (subtitles, then audio) until the rest fit.
        val widths = nixieChipWidths(
            natural = natural,
            hasVersion = version != null,
            versionMax = versionMax,
            maxWidth = constraints.maxWidth,
            gap = CHIP_GAP.roundToPx(),
            least = MIN_CHIP.roundToPx(),
        )
        val placeables = chips.mapIndexed { i, chip -> chip.measure(Constraints.fixedWidth(widths.getOrElse(i) { 0 })) }
        val drawn = placeables.take(widths.size)
        val height = placeables.maxOfOrNull { it.height } ?: 0
        val gap = CHIP_GAP.roundToPx() * (drawn.size - 1).coerceAtLeast(0)
        layout(drawn.sumOf { it.width } + gap, height) {
            var x = 0
            // A chip that gave way is not placed: it is not drawn, read or focused.
            drawn.forEach { chip ->
                chip.placeRelative(x, (height - chip.height) / 2)
                x += chip.width + CHIP_GAP.roundToPx()
            }
        }
    }
}

/** Nixie (TV 1.4.2): the page has track chips to draw (a version, an audio track or subtitles to pick). */
internal fun nixieHasTrackChips(details: ItemDetails): Boolean = details.tracks != null || details.versions.isNotEmpty()

/**
 * Nixie (TV 1.4.2): the widths of the track chips that fit [maxWidth], first ones first; chips left out of the list are
 * not drawn. Glacier's sharing (the version chip keeps its width up to [versionMax]; of the others, a chip under an
 * equal share keeps its width and the wider one gets what is left), for as many chips as get [least] each: with less
 * room a chip was a box with no words.
 */
internal fun nixieChipWidths(
    natural: List<Int>,
    hasVersion: Boolean,
    versionMax: Int,
    maxWidth: Int,
    gap: Int,
    least: Int,
): List<Int> {
    for (count in natural.size downTo 1) {
        val gaps = gap * (count - 1)
        val fixed = if (hasVersion) natural.first().coerceAtMost(versionMax) else 0
        val shared = (if (hasVersion) natural.drop(1) else natural).take(count - if (hasVersion) 1 else 0)
        val room = (maxWidth - gaps - fixed).coerceAtLeast(0)
        // Too wide together: a chip under an equal share keeps its width, the wider one gets what is left.
        val share = room / shared.size.coerceAtLeast(1)
        val small = shared.filter { it <= share }
        val rest = (room - small.sum()) / (shared.size - small.size).coerceAtLeast(1)
        val sharedWidths = if (shared.sum() <= room) shared else shared.map { if (it <= share) it else rest }
        val widths = if (hasVersion) listOf(fixed) + sharedWidths else sharedWidths
        val fits = widths.sum() + gaps <= maxWidth
        if (fits && widths.indices.all { i -> widths[i] >= minOf(least, natural[i]) }) return widths
    }
    return emptyList()
}

/** Nixie (TV 1.4.2): the least width a track chip is drawn at: its icon and a few letters before the ellipsis. */
private val MIN_CHIP = 120.dp

/** The widest a version chip with a cut's name gets ("Director's Cut" fits). */
private val VERSION_CHIP_MAX = 240.dp

/** The action row's spacing, kept between the track chips. */
private val CHIP_GAP = 14.dp

@Composable
private fun TrackSheet(
    kind: TrackKind,
    state: DetailState,
    details: ItemDetails,
    viewModel: DetailViewModel,
) {
    if (kind == TrackKind.Version) return VersionSheet(state, details, viewModel)
    val tracks = details.tracks ?: return
    val audio = kind == TrackKind.Audio
    val list = if (audio) tracks.audio else tracks.subtitles
    val (options, indices) = trackOptions(list, subtitle = !audio)
    val current = if (audio) state.selection?.audio else state.selection?.subtitle
    val prefix = sheetPrefix(details.item)
    TrackPanel(
        title = stringResource(if (audio) R.string.track_audio else R.string.track_subtitles),
        subtitle = prefix + " · " + stringResource(R.string.track_next_playback),
        options = options,
        selected = indices.indexOf(current).coerceAtLeast(0),
        onPick = { i -> viewModel.pickTrack(kind, indices[i], options[i].full) },
        onDismiss = viewModel::closeTracks,
    )
}

/** The sheets name the title, an episode with its number. */
@Composable
private fun sheetPrefix(item: MediaItem): String = if (item.kind == ItemKind.Episode && item.episodeNumber != null) {
    stringResource(R.string.episode_badge, item.episodeNumber!!) + " · " + item.title
} else {
    item.title
}

/**
 * The title's files: "2160p", below it "HEVC · HDR · 58 GB". Cuts show their
 * name with the size as a pill: "Director's Cut" [1080p], "H.264 · 2 h 15 min · 20 GB".
 */
@Composable
private fun VersionSheet(
    state: DetailState,
    details: ItemDetails,
    viewModel: DetailViewModel,
) {
    val versions = details.versions
    val theatrical = stringResource(R.string.version_theatrical)
    val labels = remember(versions, theatrical) { versionLabels(versions, theatrical) }
    val context = LocalContext.current
    // Cuts differ in length; files of the same cut do not, so their length says nothing.
    val lengths = versions.map { it.runtimeMs?.let { ms -> ms / 60_000 } }
    val showLength = lengths.distinct().size > 1
    val cuts = versions.any { it.edition != null }
    val rows = versions.map { version ->
        val label = labels.getValue(version.id)
        val minutes = version.runtimeMs?.let { (it / 60_000).toInt() }
        val facts = listOfNotNull(
            version.sizeLabel.takeUnless { cuts || label.contains(it) },
            serverCodecText(version.videoCodec),
            qualityText(version.quality?.copy(uhd = false)),
            minutes?.takeIf { showLength }?.let { runtimeText(it) },
            version.sizeBytes?.let { Formatter.formatShortFileSize(context, it) },
        )
        TrackRow(
            label = if (cuts) label.replace(" ${version.sizeLabel}", "") else label,
            flag = null,
            facts = facts.joinToString(" · ").ifEmpty { null },
            marks = listOfNotNull(version.sizeLabel.takeIf { cuts }),
            full = label,
        )
    }
    val show = details.item.kind == ItemKind.Episode
    TrackPanel(
        title = stringResource(R.string.version),
        subtitle = sheetPrefix(
            details.item,
        ) + " · " + stringResource(if (show) R.string.version_for_show else R.string.version_for_movie),
        options = rows,
        selected = versions.indexOfFirst { it.id == state.selection?.versionId }.coerceAtLeast(0),
        onPick = { i -> viewModel.pickVersion(versions[i].id, rows[i].full) },
        onDismiss = viewModel::closeTracks,
    )
}

/** Long-running shows have more seasons than fit the width, so the chips scroll. */
@OptIn(ExperimentalFoundationApi::class) // LocalBringIntoViewSpec
@Composable
private fun SeasonChips(
    state: DetailState,
    viewModel: DetailViewModel,
    // Nixie (TV 1.1.1, F3): the episode page's chips list a season's episodes and have no options sheet.
    onPick: (Season) -> Unit = viewModel::selectSeason,
    onOptions: ((Season) -> Unit)? = viewModel::openSeasonOptions,
    top: Int = 54,
    // Nixie (TV 1.4.2): the page opened from an episode's show crumb lands on the chip of season [landSeason].
    landing: CardReturn? = null,
    landSeason: Int? = null,
    // Nixie (TV 1.4.2): where the row ends when a theme stands a picture at the right (NixieSlots.item.textEnd); the
    // chips of a show with many seasons scroll inside it, not over the picture.
    end: Int? = null,
) {
    // One requester per chip: Right/Left entering the row lands on the selected one, and closing the options sheet on the one it was for.
    val chips = remember { mutableMapOf<UUID, FocusRequester>() }
    val scroll = rememberScrollState()
    var activeBounds by remember { mutableStateOf<IntRange?>(null) }
    val edge = with(LocalDensity.current) { PageEdge.dp.roundToPx() }
    // Show the selected season on arrival, even when it sits far to the right.
    LaunchedEffect(activeBounds, scroll.viewportSize) {
        val bounds = activeBounds ?: return@LaunchedEffect
        val viewport = scroll.viewportSize.takeIf { it > 0 } ?: return@LaunchedEffect
        if (bounds.first < scroll.value || bounds.last > scroll.value + viewport) {
            scroll.scrollTo((bounds.first + bounds.last) / 2 - viewport / 2)
        }
    }
    val sheetId = state.seasonSheet?.id
    var sheetWas by remember { mutableStateOf<UUID?>(null) }
    var restoreTarget by remember { mutableStateOf<UUID?>(null) }
    LaunchedEffect(sheetId) {
        if (sheetId != null) {
            sheetWas = sheetId
        } else {
            // Back from the sheet: the chip it was opened on takes the focus again.
            val chip = sheetWas?.let { chips[it] } ?: return@LaunchedEffect
            // Entering the row redirects to the selected chip (onEnter) unless a restore target is pending.
            restoreTarget = sheetWas
            sheetWas = null
            withFrameNanos { }
            runCatching { chip.requestFocus() }
            restoreTarget = null
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(PageEdge)) {
        Row(
            Modifier
                .then(if (end != null) Modifier.widthIn(max = end.dp) else Modifier) // Nixie (TV 1.4.2)
                .padding(top = top.dp, bottom = 20.dp)
                .focusProperties {
                    onEnter =
                        { (restoreTarget ?: state.season?.id)?.let { id -> chips[id]?.requestFocus() } }
                }
                .focusGroup()
                .horizontalScroll(scroll)
                .padding(horizontal = PageEdge.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            state.seasons.forEach { season ->
                key(season.id) {
                    val selected = season.id == state.season?.id
                    val requester = remember { FocusRequester() }
                    DisposableEffect(season.id, requester) {
                        chips[season.id] = requester
                        onDispose { chips.remove(season.id) }
                    }
                    FilterChip(
                        label = season.number?.let { seasonLabel(it) } ?: season.name,
                        active = selected,
                        onClick = { onPick(season) },
                        height = 50,
                        fontSize = 18,
                        onLongClick = onOptions?.let { { it(season) } },
                        checked = season.played,
                        modifier = Modifier
                            .focusRequester(requester)
                            .then(
                                if (selected) {
                                    // Relative to the row's padded content; add the padding for scroll offsets.
                                    Modifier.onPlaced {
                                        activeBounds =
                                            (it.positionInParent().x.toInt() + edge).let { x -> x..x + it.size.width }
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            // Nixie (TV 1.4.2): the season a trail's show crumb came from, once it is the one listed.
                            .then(
                                if (landing != null && selected && season.number == landSeason) {
                                    Modifier.cardReturn(landing, NIXIE_LAND_ON_SEASON)
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
        }
    }
}

/** A season's options (holding OK on its chip): for now marking it watched or unwatched. */
@Composable
private fun SeasonSheet(
    season: Season,
    showTitle: String,
    onToggle: () -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember(season.id) { FocusRequester() }
    OptionsPanel(
        title = season.number?.let { seasonLabel(it) } ?: season.name,
        subtitle = showTitle,
        onDismiss = onDismiss,
        first = first,
    ) {
        OptionRow(
            label = stringResource(if (season.played) R.string.season_mark_unwatched else R.string.season_mark_watched),
            description = stringResource(
                if (season.played) R.string.season_mark_unwatched_desc else R.string.season_mark_watched_desc,
            ),
            onClick = onToggle,
            icon = GlacierIcons.Seen,
            modifier = Modifier.focusRequester(first),
        )
    }
}

/** Episodes of a season; entering the row lands on [focusIndex] (the first unwatched one). */
@Composable
internal fun EpisodeRow( // Nixie (tv-gate-b): internal for CardReturnTest
    episodes: List<MediaItem>,
    focusIndex: Int,
    currentId: UUID?,
    onClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    // Nixie (tv-gate-b): the page's memory of the episode opened, whose card Back focuses again.
    returnTo: CardReturn? = null,
) {
    val rowState = rememberLazyListState()
    val target = remember { FocusRequester() }
    LaunchedEffect(episodes, focusIndex) {
        if (episodes.isEmpty()) return@LaunchedEffect
        // Nixie (tv-gate-b): back from an episode's page, the row stays as it was left (its scroll is saved with the
        // page), not moved to the first unwatched one; scrolled to the episode only if it is out of view.
        val back = episodes.indexOfFirst { it.id.toString() == returnTo?.pending }
        if (back >= 0) {
            withFrameNanos { }
            if (rowState.layoutInfo.visibleItemsInfo.none { it.index == back }) rowState.scrollToItem(back)
            return@LaunchedEffect
        }
        rowState.scrollToItem(focusIndex.coerceIn(0, episodes.lastIndex))
    }
    MediaRow(
        title = null,
        gap = 26,
        state = rowState,
        bottomPadding = 0,
        modifier = modifier
            .focusProperties { onEnter = { target.requestFocus() } }
            .focusGroup(),
    ) {
        itemsIndexed(episodes, key = { _, episode -> episode.id }) { index, episode ->
            EpisodeCard(
                episode = episode,
                onClick = { onClick(episode) },
                current = episode.id == currentId,
                modifier = (if (index == focusIndex) Modifier.focusRequester(target) else Modifier)
                    .cardReturn(returnTo, episode.id.toString()), // Nixie (tv-gate-b)
            )
        }
    }
}

@Composable
private fun EpisodeStill(episode: MediaItem) {
    val accent = LocalAccent.current.main
    val shape = RoundedCornerShape(GlacierShapes.RadiusMd)
    Box(
        Modifier
            .size(620.dp, 349.dp)
            .clip(shape)
            .border(1.dp, GlacierColors.GlassBorder2, shape),
    ) {
        Artwork(episode.thumbUrl, Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0.42f to Color.Transparent, 1f to Color(0xB805090F)),
            ),
        )
        episode.episodeNumber?.let {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 20.dp, top = 18.dp)
                    .height(36.dp)
                    .clip(PillShape)
                    .background(GlacierColors.GlassFill2)
                    .border(1.dp, GlacierColors.GlassBorder2, PillShape)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.episode_badge, it),
                    style = GlacierText.body(16, FontWeight.Bold),
                    color = GlacierColors.Ice,
                )
            }
        }
        if (episode.played) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 20.dp, top = 18.dp)
                    .size(36.dp)
                    .clip(PillShape)
                    .background(accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    GlacierIcons.Check,
                    contentDescription = null,
                    // Nixie: black or white on an accent picked in Settings (GlacierColors.OnAccent).
                    tint = GlacierColors.OnAccent,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        episode.progress?.let {
            ProgressBar(
                it,
                track = Color(0x42E8F4F7),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
                    .height(6.dp),
            )
        }
    }
}

/** Year · runtime (movies) or seasons and episodes (shows) · genre. */
@Composable
private fun mediaFacts(details: ItemDetails): List<String> {
    val item = details.item
    val middle = if (item.kind == ItemKind.Series) {
        listOfNotNull(
            details.seasonCount?.let { pluralStringResource(R.plurals.count_seasons, it, it) },
            details.episodeCount?.let { pluralStringResource(R.plurals.count_episodes, it, it) },
        ).joinToString(" · ").ifEmpty { null }
    } else {
        listOfNotNull(item.runtimeMinutes?.takeIf { it > 0 }?.let { runtimeText(it) }, endsAtText(item))
            .joinToString("  ·  ").ifEmpty { null }
    }
    return listOfNotNull(yearText(item), middle, item.genres.firstOrNull())
}

/** When the item would end if played now, from the resume point if there is one. Ticks with the clock. */
@Composable
private fun endsAtText(item: MediaItem): String? {
    val minutes =
        (if (item.progress != null) item.remainingMinutes else item.runtimeMinutes)?.takeIf { it > 0 } ?: return null
    val now by produceState(LocalTime.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = LocalTime.now()
        }
    }
    // Nixie (tv-1.0.1): the TV's 12- or 24-hour clock.
    val clock = rememberEndsAtClock()
    return stringResource(R.string.detail_ends_at, now.plusMinutes(minutes.toLong()).format(clock))
}

private const val CLOCK_TICK_MS = 15_000L

/** The video format only, e.g. "4K HDR". Audio languages could grow the line without bound. */
private fun techLine(details: ItemDetails): String? = qualityText(details.item.quality)

@Composable
internal fun ErrorState(onRetry: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.detail_error), style = GlacierText.display(30), color = GlacierColors.Ice)
        PillButton(
            stringResource(R.string.action_retry),
            onClick = onRetry,
            primary = true,
            modifier = Modifier.focusRequester(focus),
        )
    }
}
