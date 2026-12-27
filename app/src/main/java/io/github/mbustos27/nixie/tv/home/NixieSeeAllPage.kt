// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import androidx.tv.material3.Text
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillButton
import io.github.glacier_jellyfin.androidtv.core.designsystem.SpinningDiamond
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.home.continueSubtitle
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.navigation.routeFor
import io.github.glacier_jellyfin.androidtv.parental.PinDialog
import io.github.glacier_jellyfin.androidtv.parental.PinGate
import io.github.glacier_jellyfin.androidtv.parental.showsLock
import io.github.glacier_jellyfin.androidtv.ui.CollectEvents
import io.github.glacier_jellyfin.androidtv.ui.ContinueCard
import io.github.glacier_jellyfin.androidtv.ui.LocalCardSizes
import io.github.glacier_jellyfin.androidtv.ui.PageEdge
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.NixieHomeExtras
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.NixieSeeAll
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.detail.cardReturn
import io.github.mbustos27.nixie.tv.detail.cardReturnPage
import io.github.mbustos27.nixie.tv.detail.rememberCardReturn
import io.github.mbustos27.nixie.tv.library.nixieListEnd
import io.github.mbustos27.nixie.tv.silo.SiloRows
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/*
 * TV 1.2 (F5, desktop 1.13's "See all on every row"): a Home row that holds more than Home shows ends with See all,
 * which opens this page: the row's titles as Silo has them, past Home's 16 (at most 200), in the row's own order.
 * Continue watching's and Up next's cards play on OK as on Home (holding OK opens the card's menu, with Details); the
 * watchlist's and a holiday's open the title's page. Back goes back to Home, to the See all card.
 */

/**
 * See all of Home's row [rowId] (a NixieRowIds id). TV 1.5: a For you row's [key] and [label] are Silo's own, its label
 * the page's title.
 */
@Serializable
data class NixieSeeAllRoute(
    val rowId: String,
    val key: String = "",
    val label: String = "",
) {
    companion object {
        /** See all of [row] as [extras] show it. */
        fun of(row: String, extras: NixieHomeExtras): NixieSeeAllRoute {
            val forYou = extras.forYouRows().firstOrNull { it.first == row }?.second
            return NixieSeeAllRoute(row, forYou?.key.orEmpty(), forYou?.label.orEmpty())
        }
    }
}

/**
 * What the page shows: the row's titles once read; [failed] when Silo couldn't be asked; [cut] when the row holds more
 * than were read (the count says "200+").
 */
data class NixieSeeAllState(
    val titles: List<MediaItem> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    val cut: Boolean = false,
)

/** The page's titles ([NixieSeeAll]), read again after a title played (its progress, its place in the row). */
@HiltViewModel
class NixieSeeAllViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val seeAll: NixieSeeAll,
    parental: ParentalControl,
    private val ageFilter: AgeFilter,
    playback: PlaybackRepository,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<NixieSeeAllRoute>()
    val row: String = route.rowId

    /** A For you row's title, in Silo's words; empty for the rows Nixie names. */
    val label: String = route.label

    private val _state = MutableStateFlow(NixieSeeAllState())
    val state: StateFlow<NixieSeeAllState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val pin = PinGate(viewModelScope, parental) { _events.send(it) }

    private var reading: Job? = null

    init {
        load()
        viewModelScope.launch { playback.stopped.collect { load(quietly = true) } }
    }

    /** Reads the row; [quietly] keeps what shows while it does, and keeps it if the read fails. */
    fun load(quietly: Boolean = false) {
        reading?.cancel()
        if (!quietly) _state.value = _state.value.copy(loading = true, failed = false)
        reading = viewModelScope.launch {
            val read = runSuspendCatching { seeAll.titles(row, key = route.key, label = label) }
            read.exceptionOrNull()?.let { Log.w(TAG, "See all of a Home row failed (${SiloRows.why(it)})") }
            _state.value = read.fold(
                onSuccess = { NixieSeeAllState(it.items, loading = false, cut = it.cut) },
                onFailure = { _state.value.copy(loading = false, failed = !quietly || _state.value.failed) },
            )
            Log.d(TAG, "See all: ${read.getOrNull()?.items?.size ?: "no"} titles")
        }
    }

    /** OK on a card: Continue watching's and Up next's play (through the PIN gate, as on Home); the rest open. */
    fun open(item: MediaItem) = if (plays(row)) play(item) else details(item)

    fun details(item: MediaItem) = send(UiEvent.Navigate(routeFor(item)))

    /** The card's menu's "Go to season" or "Go to show" (the episode trail). */
    fun go(route: DetailRoute) = send(UiEvent.Navigate(route))

    private fun play(item: MediaItem) = pin.openTitle(
        ageFilter,
        id = item.id,
        name = item.title,
        rating = item.officialRating,
        parents = listOfNotNull(item.seriesId),
    ) {
        send(UiEvent.Navigate(if (item.kind == ItemKind.Series) routeFor(item) else PlayerRoute(item.id.toString())))
    }

    private fun send(event: UiEvent) {
        viewModelScope.launch { _events.send(event) }
    }

    companion object {
        private const val TAG = "Home"

        /** Whether row [row]'s cards play on OK (Continue watching, Up next), as on Home. */
        fun plays(row: String) = row == NixieRowIds.CONTINUE || row == NixieRowIds.UP_NEXT
    }
}

/** The See all page. */
@Composable
fun NixieSeeAllScreen(onNavigate: (UiEvent.Navigate) -> Unit, viewModel: NixieSeeAllViewModel = hiltViewModel()) {
    CollectEvents(viewModel.events, onNavigate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pinPrompt by viewModel.pin.prompt.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        NixieSeeAllPage(
            row = viewModel.row,
            state = state,
            onOpen = viewModel::open,
            onDetails = viewModel::details,
            onRetry = { viewModel.load() },
            onGo = viewModel::go,
            label = viewModel.label,
        )
        pinPrompt?.let { PinDialog(it, onKey = viewModel.pin::key, onDismiss = viewModel.pin::dismiss) }
    }
}

/** The test tags of the page's parts. */
object NixieSeeAllTags {
    const val GRID = "nixie-see-all-grid"
    const val NONE = "nixie-see-all-none"
    const val FAILED = "nixie-see-all-failed"
}

/**
 * The page of row [row]: its title and count ("200+" when it was cut off), then its titles in a grid, the first one
 * focused (or, back from a title, that title's card). Continue watching's and Up next's cards are Home's ([onOpen]
 * plays; holding OK opens the card's menu, whose Details is [onDetails] and whose "Go to season" and "Go to show" are
 * [onGo]); the others' are the watchlist's and seasonal rows' ([onOpen] opens). A title gone when the row is read again
 * (played to the end) hands the focus to its neighbour.
 */
@Composable
fun NixieSeeAllPage(
    row: String,
    state: NixieSeeAllState,
    onOpen: (MediaItem) -> Unit,
    onDetails: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onGo: (DetailRoute) -> Unit = {},
    label: String = "",
) {
    val cardReturn = rememberCardReturn()
    val first = remember { FocusRequester() }
    val titles = state.titles
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    var focused by rememberSaveable { mutableStateOf<String?>(null) }
    // The card whose menu is open (holding OK on a Continue watching or Up next card, as on Home).
    var menu by remember { mutableStateOf<MediaItem?>(null) }
    LaunchedEffect(titles.isNotEmpty()) {
        if (titles.isEmpty()) return@LaunchedEffect
        withFrameNanos { }
        requestFocusWhenReady({ first })
    }
    NixieKeepGridFocus(titles.map { it.id.toString() }, { focused }, { focused = it }, { requesters[it] })
    Column(
        modifier
            .cardReturnPage(cardReturn)
            .fillMaxSize()
            .padding(start = PageEdge.dp, end = PageEdge.dp, top = PAGE_TOP.dp),
    ) {
        val title = nixieRowTitle(row)?.let { stringResource(it) } ?: label
        val counted = !(state.loading && titles.isEmpty())
        val line = when {
            !counted -> ""
            state.cut -> stringResource(R.string.nixie_see_all_count_cut, titles.size)
            else -> pluralStringResource(R.plurals.count_titles, titles.size, titles.size)
        }
        NixieTheme.slots.browse.libraryHeader?.invoke(title, line, Modifier) ?: Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = GlacierText.display(50), color = GlacierColors.Ice)
            Text(line, style = GlacierText.body(19), color = GlacierColors.Mist)
        }
        Spacer(Modifier.height(HEADER_GAP.dp))
        when {
            state.loading && titles.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                SpinningDiamond(110)
            }

            state.failed && titles.isEmpty() -> Column(
                Modifier.testTag(NixieSeeAllTags.FAILED),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                Text(
                    stringResource(R.string.nixie_see_all_failed),
                    style = GlacierText.body(21),
                    color = GlacierColors.Mist,
                )
                val retry = remember { FocusRequester() }
                PillButton(
                    stringResource(R.string.action_retry),
                    onClick = onRetry,
                    modifier = Modifier.focusRequester(retry),
                )
                LaunchedEffect(Unit) { runCatching { retry.requestFocus() } }
            }

            titles.isEmpty() -> Text(
                stringResource(R.string.nixie_see_all_none),
                style = GlacierText.body(21),
                color = GlacierColors.Mist,
                modifier = Modifier.testTag(NixieSeeAllTags.NONE),
            )

            else -> SeeAllGrid(row, titles, onOpen, { menu = it }, first) { item, cardModifier ->
                val key = item.id.toString()
                val requester = remember(key) { requesters.getOrPut(key) { FocusRequester() } }
                cardModifier
                    .cardReturn(cardReturn, key)
                    .focusRequester(requester)
                    .onFocusChanged { if (it.isFocused) focused = key }
            }
        }
    }
    // The card's menu: Details (its page); Remove stays on Home, where its Undo card is.
    NixieRemoveSheetHost(
        menu,
        onRemove = {},
        onCancel = { menu = null },
        returnTo = { requesters[it.id.toString()] },
        onDetails = {
            val item = menu
            menu = null
            item?.let(onDetails)
        },
        removable = { false },
        onGo = { route ->
            menu = null
            onGo(route)
        },
    )
}

/**
 * See all's grid read again ([keys] changed): a focused card that went (played to the end, or as Back brought the
 * page back) hands the focus to its neighbour, the next one or else the one before, as Home's rows do
 * ([focusAfterChange]); with none left the page says the row is empty.
 */
@Composable
private fun NixieKeepGridFocus(
    keys: List<String>,
    focused: () -> String?,
    setFocused: (String?) -> Unit,
    requester: (String) -> FocusRequester?,
) {
    // The keys shown before, kept as the page is left for a title and composed again on the way back.
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    // The focused card as the keys changed: the card that goes may hand the focus elsewhere before the effect runs.
    val focusedThen = remember(keys) { focused() }
    LaunchedEffect(keys) {
        val was = shown?.split(KEY_SEPARATOR)
        shown = keys.joinToString(KEY_SEPARATOR)
        val last = focusedThen?.takeIf { was != null && it in was && it !in keys } ?: return@LaunchedEffect
        val target = focusAfterChange(was.orEmpty(), keys, last) ?: return@LaunchedEffect
        setFocused(target)
        // Asked for a few frames: the page's first focus and a card's return come a frame or two after it is drawn.
        repeat(KEEP_FRAMES) {
            withFrameNanos { }
            requester(target)?.let { runCatching { it.requestFocus() } }
        }
    }
}

@Composable
private fun SeeAllGrid(
    row: String,
    titles: List<MediaItem>,
    onOpen: (MediaItem) -> Unit,
    onMenu: (MediaItem) -> Unit,
    first: FocusRequester,
    returning: @Composable (MediaItem, Modifier) -> Modifier,
) {
    val sizes = LocalCardSizes.current
    LazyVerticalGrid(
        columns = GridCells.FixedSize(sizes.continueWidth.dp),
        state = rememberLazyGridState(),
        horizontalArrangement = Arrangement.spacedBy(sizes.rowGap.dp),
        verticalArrangement = Arrangement.spacedBy(GRID_GAP.dp),
        // Room for the focus ring and scale on the edges.
        contentPadding = PaddingValues(top = 12.dp, bottom = PAGE_BOTTOM.dp, start = 12.dp, end = 12.dp),
        modifier = Modifier.testTag(NixieSeeAllTags.GRID).fillMaxSize(),
    ) {
        itemsIndexed(titles, key = { _, title -> title.id }) { index, item ->
            // tv-1.0-r1: Right on the last card stays there; the first card takes the page's first focus.
            val base = Modifier
                .nixieListEnd(index == titles.lastIndex, rail = null)
                .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
            val cardModifier = returning(item, base)
            if (NixieSeeAllViewModel.plays(row)) {
                ContinueCard(
                    title = if (item.kind == ItemKind.Episode) item.parentTitle ?: item.title else item.title,
                    subtitle = if (row == NixieRowIds.CONTINUE) continueSubtitle(item) else upNextSubtitle(item),
                    imageUrl = item.showThumbUrl ?: item.posterUrl,
                    progress = item.progress.takeIf { row == NixieRowIds.CONTINUE },
                    onClick = { onOpen(item) },
                    modifier = cardModifier,
                    locked = item.showsLock(),
                    onLongClick = { onMenu(item) },
                )
            } else {
                NixieTitleCard(item, onClick = { onOpen(item) }, modifier = cardModifier)
            }
        }
    }
}

private const val PAGE_TOP = 80
private const val PAGE_BOTTOM = 90
private const val HEADER_GAP = 26
private const val GRID_GAP = 32
