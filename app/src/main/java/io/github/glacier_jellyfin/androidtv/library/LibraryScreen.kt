package io.github.glacier_jellyfin.androidtv.library

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.AlphabetLetters
import io.github.glacier_jellyfin.androidtv.core.data.media.FolderMedia
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryScope
import io.github.glacier_jellyfin.androidtv.core.data.media.LibrarySort
import io.github.glacier_jellyfin.androidtv.core.data.media.ListGroup
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.NameOrder
import io.github.glacier_jellyfin.androidtv.core.data.media.railLetter
import io.github.glacier_jellyfin.androidtv.core.data.settings.MusicVideoView
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.LocalAccent
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillButton
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillShape
import io.github.glacier_jellyfin.androidtv.core.designsystem.SpinningDiamond
import io.github.glacier_jellyfin.androidtv.core.designsystem.ToggleChip
import io.github.glacier_jellyfin.androidtv.core.designsystem.blockKeysWhile
import io.github.glacier_jellyfin.androidtv.core.designsystem.focusScale
import io.github.glacier_jellyfin.androidtv.core.designsystem.startKey
import io.github.glacier_jellyfin.androidtv.music.MusicActionsSheet
import io.github.glacier_jellyfin.androidtv.music.SONG_ROW_GAP
import io.github.glacier_jellyfin.androidtv.music.SongRow
import io.github.glacier_jellyfin.androidtv.navigation.BackFromTop
import io.github.glacier_jellyfin.androidtv.navigation.LocalLibraryKinds
import io.github.glacier_jellyfin.androidtv.navigation.NavTarget
import io.github.glacier_jellyfin.androidtv.navigation.TopNav
import io.github.glacier_jellyfin.androidtv.parental.showsLock
import io.github.glacier_jellyfin.androidtv.player.formatTime
import io.github.glacier_jellyfin.androidtv.ui.CardShape
import io.github.glacier_jellyfin.androidtv.ui.CollectEvents
import io.github.glacier_jellyfin.androidtv.ui.FilterChip
import io.github.glacier_jellyfin.androidtv.ui.GridCard
import io.github.glacier_jellyfin.androidtv.ui.LocalCardSizes
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.glacier_jellyfin.androidtv.ui.ratingText
import io.github.glacier_jellyfin.androidtv.ui.runtimeText
import io.github.glacier_jellyfin.androidtv.ui.yearText
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.underline
import io.github.mbustos27.nixie.tv.home.nixieLibraryTarget
import io.github.mbustos27.nixie.tv.home.requestFocusWhenReady
import io.github.mbustos27.nixie.tv.library.GridArtSizes
import io.github.mbustos27.nixie.tv.library.NIXIE_LIBRARY_ERROR
import io.github.mbustos27.nixie.tv.library.NixieBarKeys
import io.github.mbustos27.nixie.tv.library.NixieGridArt
import io.github.mbustos27.nixie.tv.library.NixieGridCells
import io.github.mbustos27.nixie.tv.library.NixieHeldDown
import io.github.mbustos27.nixie.tv.library.NixieKeepRowsInPlace
import io.github.mbustos27.nixie.tv.library.NixieLibraryNotice
import io.github.mbustos27.nixie.tv.library.NixieLostTitle
import io.github.mbustos27.nixie.tv.library.NixieOrderButton
import io.github.mbustos27.nixie.tv.library.NixieOwnScope
import io.github.mbustos27.nixie.tv.library.NixiePrefetchArt
import io.github.mbustos27.nixie.tv.library.NixieRestoreMark
import io.github.mbustos27.nixie.tv.library.NixieTitleFocus
import io.github.mbustos27.nixie.tv.library.nixieBackToBar
import io.github.mbustos27.nixie.tv.library.nixieBackToPage
import io.github.mbustos27.nixie.tv.library.nixieFocusFirst
import io.github.mbustos27.nixie.tv.library.nixieHoldDown
import io.github.mbustos27.nixie.tv.library.nixieListEnd
import io.github.mbustos27.nixie.tv.library.nixieRowEnd
import io.github.mbustos27.nixie.tv.library.nixieScroll
import io.github.mbustos27.nixie.tv.library.nixieStopWords
import io.github.mbustos27.nixie.tv.library.nixieWaitFocus
import io.github.mbustos27.nixie.tv.library.nixieWaitWords
import io.github.mbustos27.nixie.tv.library.rememberGridArtSizes
import io.github.mbustos27.nixie.tv.library.rememberHeldDown
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.launch

private const val HEADER_ITEMS = 2
private const val ROW_PIVOT = 330
private const val ROW_TOLERANCE = 48

/** Where the A–Z rail sits until the first row of cards is known. */
internal const val RAIL_TOP = 150

@OptIn(ExperimentalFoundationApi::class) // LocalBringIntoViewSpec
@Composable
fun LibraryScreen(
    onNavigate: (UiEvent.Navigate) -> Unit,
    /** The title Back came from after "More like this" led away from the one opened here, once. */
    takeReturnFocus: () -> String? = { null },
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    CollectEvents(viewModel.events, onNavigate)
    val sizes = LocalCardSizes.current
    val density = LocalDensity.current

    // Nixie (TV-S2): the rows ahead are composed before they scroll in, and the row just left stays composed.
    val gridState = rememberLazyGridState(cacheWindow = NixieGridCells.cacheWindow)
    val firstCardFocus = remember { FocusRequester() }
    val jumpFocus = remember { FocusRequester() }
    val railFocus = remember { FocusRequester() }
    val gridFocus = remember { FocusRequester() }
    var initialFocusDone by rememberSaveable { mutableStateOf(false) }
    // Back from a detail page the screen is composed anew; focus goes back to the card the
    // user left from (the grid keeps its scroll), not to the nav on top.
    var lastFocusId by rememberSaveable { mutableStateOf<String?>(null) }
    // Nixie (TV 1.4, grid): the card that holds restoreFocus, moved only when the focus leaves the grid or is put back,
    // not at every move (NixieRestoreMark).
    val restoreMark = remember { NixieRestoreMark(lastFocusId) }
    // Where the first row of cards sits with the grid at its top; the A–Z rail stays level with it.
    var railTop by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(gridState) {
        snapshotFlow { firstRowHome(gridState) }.collect { top -> if (top != null) railTop = top }
    }
    val restoreFocus = remember { FocusRequester() }
    // Nixie (TV-S2): followed outside the composition, so a move in the grid does not compose the whole screen again.
    LaunchedEffect(Unit) { snapshotFlow { lastFocusId }.collect { it?.let(viewModel::focused) } }
    // By id: titles loaded in before them (on the way back up after a jump) move them down.
    var focusedId by remember { mutableStateOf<String?>(null) }
    val jumpTargetState = remember { mutableStateOf<String?>(null) }
    var jumpTarget by jumpTargetState
    var sortAnchor by remember { mutableStateOf<Rect?>(null) }
    // The menu takes the focus with it when it closes; it goes back to the sort button.
    val sortButtonFocus = remember { FocusRequester() }
    var sortMenuWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.sortMenuOpen) {
        if (state.sortMenuOpen) {
            sortMenuWasOpen = true
        } else if (sortMenuWasOpen) {
            sortMenuWasOpen = false
            withFrameNanos { }
            runCatching { sortButtonFocus.requestFocus() }
        }
    }
    var viewAnchor by remember { mutableStateOf<Rect?>(null) }
    val viewButtonFocus = remember { FocusRequester() }
    var viewMenuWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.viewMenuOpen) {
        if (state.viewMenuOpen) {
            viewMenuWasOpen = true
        } else if (viewMenuWasOpen) {
            viewMenuWasOpen = false
            withFrameNanos { }
            runCatching { viewButtonFocus.requestFocus() }
        }
    }
    // A song's options sheet takes the focus with it when it closes; it goes back to the song.
    val sheet by viewModel.musicActions.sheet.collectAsStateWithLifecycle()
    var sheetWasOpen by remember { mutableStateOf(false) }
    // Opened from the toolbar's options button, it goes back there.
    val optionsButtonFocus = remember { FocusRequester() }
    var sheetFromToolbar by remember { mutableStateOf(false) }
    LaunchedEffect(sheet == null) {
        if (sheet != null) {
            sheetWasOpen = true
        } else if (sheetWasOpen) {
            sheetWasOpen = false
            withFrameNanos { }
            runCatching { (if (sheetFromToolbar) optionsButtonFocus else restoreFocus).requestFocus() }
            sheetFromToolbar = false
        }
    }
    val songsTitle = stringResource(R.string.scope_songs)
    // A music video queue is named after the folder it comes from, else after the tab.
    val videosTitle = state.folderPath.lastOrNull()?.name?.takeIf { state.inFolders } ?: stringResource(
        R.string.scope_music_videos,
    )
    // Songs are a one-column list: title, artist and album need the width.
    val songList = state.query.scope == LibraryScope.Songs
    // Music videos are 16:9 cards, fewer to a row.
    val wide = state.query.scope == LibraryScope.MusicVideos
    val columns = if (songList) {
        1
    } else if (wide) {
        sizes.wideColumns
    } else {
        sizes.gridColumns
    }
    // Where each title sits in the grid: after the title and toolbar, and after the heading of its group and those before.
    val positions = remember(state.items) { gridPositions(state.items) }
    val gridCount =
        HEADER_ITEMS + state.items.size +
            (positions.lastOrNull()?.let { it - HEADER_ITEMS - state.items.lastIndex } ?: 0)
    val showRail = state.query.railed && state.letters.isNotEmpty()
    // Back among the cards or on the A–Z rail first goes up to the tabs, from there to the navigation bar.
    // Pressed there, it goes home. A library opened from another page goes back to that page.
    val activeChip = remember { FocusRequester() }
    val navFocus = remember { FocusRequester() }
    var inToolbar by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Nixie (tv-gate-b): a library opened from another page (Libraries, a genre, a title's library) goes straight back
    // to it from its cards in one press, where its card has the focus again; a page of the top bar keeps Glacier's way.
    val backToPage = nixieBackToPage(viewModel.inNavBar, viewModel.nixieFromBar)
    // Nixie (TV 1.5.0): until the page has given its first card the focus, it sits on the page as a whole (the loader's),
    // then for a moment on the bar: Back pressed there left for Home. It goes to the bar, as from the titles.
    var nixieBar by remember { mutableStateOf(false) }
    var nixieArrived by remember { mutableStateOf(false) }
    BackHandler(enabled = ((!inToolbar && !nixieBar) || !nixieArrived) && !backToPage) {
        // Pressed again on the bar before the page was composed anew, which turns this handler off: home, as from the bar.
        if (nixieArrived && nixieBar) {
            viewModel.onNav(NavTarget.Home)
            return@BackHandler
        }
        nixieArrived = true
        scope.launch {
            // After a jump the list starts at the letter: under the toolbar it starts at the top again.
            viewModel.toStart()
            // The toolbar is a grid item and not composed while the grid is scrolled down.
            gridState.scrollToItem(0)
            withFrameNanos { }
            // Nixie (TV 1.1.1, F4): the first Back from the titles goes up to the top bar, on this page's entry (Google's
            // top navigation); Back there goes home (TopNav). In a music video subfolder it still goes to the tabs,
            // whose Back goes up a folder.
            if (nixieBackToBar(state.inFolders, state.folderPath.size)) {
                nixieFocusFirst(navFocus, activeChip, sortButtonFocus)
            } else {
                nixieFocusFirst(activeChip, sortButtonFocus)
            }
        }
    }
    // In a music video folder, Back on the toolbar goes up a folder before it goes to the bar.
    // The folder it came from gets the focus up in the parent, as in Photos & Videos.
    var enteredFolder by remember { mutableStateOf(false) }
    var leftFolderId by remember { mutableStateOf<String?>(null) }
    // Nixie (TV 1.1.1, F4): Back on the tabs goes up to the bar (backHome off), and Back there goes home.
    BackFromTop(inToolbar, backHome = false, navFocus, viewModel::onNav) {
        val left = state.folderPath.lastOrNull()?.id?.toString()
        (state.inFolders && viewModel.folderUp()).also {
            if (it) {
                leftFolderId = left
                enteredFolder = true
            }
        }
    }

    // The folder view: an entry's focus is kept like a card's. Into a subfolder, the focus goes to its first entry.
    val folder = state.folder?.takeIf { state.inFolders }
    // A key pressed on the page before the titles came: the user moved on (the first load of a
    // big library takes a while) and the focus stays where they put it.
    var keyPressed by remember { mutableStateOf(false) }
    fun entryFocus(id: String, first: Boolean): Modifier =
        (if (first) Modifier.focusRequester(firstCardFocus) else Modifier)
            .then(if (id == restoreMark.id) Modifier.focusRequester(restoreFocus) else Modifier)
            .onFocusChanged {
                if (it.isFocused) {
                    nixieArrived = true
                    focusedId = id
                    lastFocusId = id
                }
            }
    LaunchedEffect(folder) {
        if (folder == null || folder.isEmpty || (initialFocusDone && !enteredFolder)) return@LaunchedEffect
        // Nixie (TV 1.5.0): Back went up to the bar while the folder loaded: the focus stays there.
        if (nixieBar && keyPressed && !enteredFolder) {
            initialFocusDone = true
            return@LaunchedEffect
        }
        enteredFolder = false
        val cameFrom = leftFolderId
        leftFolderId = null
        // Back through the navigation bar: the entry focused when the library was left, if still in this folder.
        val restored = (cameFrom ?: viewModel.restoredFocus.takeIf { !initialFocusDone && !keyPressed })
            ?.takeIf { id ->
                folder.folders.any { it.id.toString() == id } ||
                    folder.media.any { it is FolderMedia.Video && it.item.id.toString() == id }
            }
        if (restored != null) {
            lastFocusId = restored
            restoreMark.mark(restored)
            // Further down than what is composed: scroll there first (after the title, toolbar and headings).
            val videos = folder.media.filterIsInstance<FolderMedia.Video>()
            val folderIndex = folder.folders.indexOfFirst { it.id.toString() == restored }
            val position = if (folderIndex >= 0) {
                HEADER_ITEMS + 1 + folderIndex
            } else {
                HEADER_ITEMS + (if (folder.folders.isEmpty()) 0 else folder.folders.size + 1) + 1 +
                    videos.indexOfFirst { it.item.id.toString() == restored }
            }
            gridState.scrollToItem(position)
        }
        withFrameNanos { }
        initialFocusDone =
            runCatching { (if (restored != null) restoreFocus else firstCardFocus).requestFocus() }.isSuccess
    }

    // Nixie (TV-S2): the list's start, read by a card when it gets the focus; the cards' artwork sizes; the next rows'
    // artwork fetched before they scroll in.
    val offsetNow = rememberUpdatedState(state.offset)
    val art = rememberGridArtSizes(sizes, density)
    NixiePrefetchArt(gridState, state.items, positions, columns, art, enabled = !songList && folder == null)
    // Nixie (TV-S13): titles loaded in before those on screen (above a jump's letter) leave them where they are.
    NixieKeepRowsInPlace(gridState, state.items, positions)

    // Nixie (TV-S1): the first row drawn, for the detailed log's timing.
    LaunchedEffect(state.items.isNotEmpty()) {
        if (state.items.isNotEmpty()) {
            withFrameNanos { }
            viewModel.firstRowShown()
        }
    }

    // Load the next page when the grid gets within three rows of the end.
    LaunchedEffect(gridState, gridCount, songList) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (last >=
                    gridCount - (if (songList) SONG_LOOKAHEAD else 3 * columns)
                ) {
                    viewModel.loadMore()
                }
            }
    }

    // Once per composition: a filter change later empties and refills the grid, and the
    // focus stays on the chip then.
    var focusPlaced by remember { mutableStateOf(false) }
    // Revealing the title Back came from can load more titles while the effect runs.
    val currentPositions by rememberUpdatedState(positions)
    LaunchedEffect(state.items.isNotEmpty()) {
        if (state.items.isEmpty() || focusPlaced) return@LaunchedEffect
        focusPlaced = true
        // Back after "More like this": the title the user came back from, when it is here.
        val returned = takeReturnFocus()?.takeIf { viewModel.reveal(it, columns) }
        if (returned != null) {
            lastFocusId = returned
            restoreMark.mark(returned)
        } else if (!initialFocusDone && !keyPressed) {
            // Back through the navigation bar: the title focused when the library was left, if still there.
            viewModel.restoredFocus?.takeIf { viewModel.reveal(it, columns) }?.let {
                lastFocusId = it
                restoreMark.mark(it)
                initialFocusDone = true
            }
        }
        withFrameNanos { }
        if (!initialFocusDone && keyPressed) {
            initialFocusDone = true
            return@LaunchedEffect
        }
        if (!initialFocusDone) {
            initialFocusDone = runCatching { firstCardFocus.requestFocus() }.isSuccess
            return@LaunchedEffect
        }
        val index = state.items.indexOfFirst { it.id.toString() == lastFocusId }
        if (index < 0) {
            runCatching { firstCardFocus.requestFocus() }
            return@LaunchedEffect
        }
        if (gridState.layoutInfo.visibleItemsInfo.none { it.index == currentPositions[index] }) {
            gridState.scrollToItem(currentPositions[index])
            withFrameNanos { }
        }
        runCatching { restoreFocus.requestFocus() }
    }
    val titleFocus = remember { NixieTitleFocus() } // Nixie (TV 1.5.5)
    LaunchedEffect(state.jumpTo) {
        val index = state.jumpTo ?: return@LaunchedEffect
        val onTitles = titleFocus.wanted // Nixie (TV 1.5.5): gone among the titles before it landed
        // Only the grid moves: the focus stays on the rail so the user can pick the next
        // letter, and Left then enters the grid at the first title of this one.
        jumpTarget = state.items.getOrNull(index)?.id?.toString()
        focusedId = jumpTarget
        // A group's first title: its heading comes into view with it.
        val position = positions.getOrNull(index)
            ?.let { if (startsGroup(state.items, index)) it - 1 else it } ?: return@LaunchedEffect
        // Nixie (TV 1.5.5): a key pressed as it lands ends the scroll, not the landing.
        nixieScroll {
            gridState.scrollToItem(position)
            withFrameNanos { }
            // Settle the row where focused rows sit, not under the nav.
            val row = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == position }
            if (row != null) {
                val top = row.offset.y - gridState.layoutInfo.viewportStartOffset
                gridState.scrollBy((top - with(density) { ROW_PIVOT.dp.toPx() }))
            }
        }
        if (onTitles) requestFocusWhenReady({ jumpFocus }) // Nixie (TV 1.5.5): on the letter's first title then
        viewModel.jumpHandled()
    }
    NixieLostTitle(titleFocus, taken = { viewModel.state.value.jumpTo != null || sheet != null }) { at ->
        val same = state.items.indexOfFirst { it.id.toString() == focusedId }
        val index = if (same >= 0) same else minOf(at, state.items.lastIndex)
        val id = state.items.getOrNull(index)?.id?.toString() ?: return@NixieLostTitle
        lastFocusId = id
        restoreMark.mark(id)
        if (gridState.layoutInfo.visibleItemsInfo.none { it.key.toString() == id }) {
            nixieScroll { gridState.scrollToItem(currentPositions[index]) }
        }
        requestFocusWhenReady({ restoreFocus })
    }
    // Nixie (TV 1.5.4): Load the rest pressed: the last title takes the focus from the button before it goes.
    var nixieRest by remember { mutableIntStateOf(0) }
    LaunchedEffect(nixieRest) { if (nixieRest > 0) requestFocusWhenReady({ restoreFocus }) }
    // Nixie (tv-gate-b): Down on the last row of what is loaded waits for the titles below (HeldDown.kt).
    val heldDown = rememberHeldDown()
    val heldCard = { focusedId.takeUnless { inToolbar } }
    NixieHeldDown(heldDown, gridState, heldCard, state.items.size, state.loading, state.failed, viewModel::loadMore)

    // Nixie (TV 1.4, grid): what the cards share, made once, and their callbacks, kept across compositions
    // (GridEntry is skipped when nothing of its own changed).
    val targets = remember {
        GridEntryTargets(jumpFocus, firstCardFocus, restoreFocus, railFocus, jumpTargetState, restoreMark)
    }
    val lookahead = if (songList) SONG_LOOKAHEAD else 3 * columns
    val onCardFocused: (String, Int) -> Unit = remember(lookahead, columns, viewModel) {
        { id, index ->
            nixieArrived = true
            focusedId = id
            lastFocusId = id
            titleFocus.on(index) // Nixie (TV 1.5.5)
            // After a jump far down the list starts there: the titles before it load on the way back up.
            // Nixie (TV-S2): read when focused, so a new page leaves the card's modifiers as they were.
            if (offsetNow.value > 0 && index < lookahead) viewModel.loadBefore(columns)
        }
    }
    // Music videos play in the music player, like songs.
    val onOpen: (MediaItem) -> Unit = remember(videosTitle, viewModel) {
        { item ->
            if (item.kind == ItemKind.MusicVideo) viewModel.playVideo(item, videosTitle) else viewModel.open(item)
        }
    }
    val onPlaySong: (MediaItem) -> Unit = remember(songsTitle, viewModel) {
        { item -> viewModel.play(item, songsTitle) }
    }

    val page = Modifier.fillMaxSize().onFocusChanged { titleFocus.page(it.hasFocus) } // Nixie (TV 1.5.5)
    // The first load covers the page: the remote must not reach the toolbar or the navigation behind it.
    Box(
        // Nixie (TV 1.5.4): not while the server's pause is waited out (minutes, maybe): the tabs and filters work.
        page.nixieWaitFocus(state, activeChip, sortButtonFocus).blockKeysWhile(
            !state.failed && state.loading && state.items.isEmpty() && folder == null && state.nixieWaitUntil == null,
            takeFocus = true,
            // Nixie (TV 1.5.0): Back went up to the bar while the titles load: its entries work.
            pass = if (nixieBar && nixieArrived) NixieBarKeys else emptySet(),
        ).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) {
                keyPressed = true
                if (it.key != Key.Back && it.key != Key.Escape) nixieArrived = true // Nixie (TV 1.5.0)
            }
            false
        },
    ) {
        Row(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalBringIntoViewSpec provides rememberGridPivotSpec(gridState)) {
                LazyVerticalGrid(
                    state = gridState,
                    // Cells as wide as the cards, packed from the left like the design's rows.
                    // The song list is as wide as the cards' rows, so the toolbar ends in the same place on every tab.
                    columns = GridCells.FixedSize(
                        if (songList) {
                            (sizes.gridColumns * sizes.posterWidth + (sizes.gridColumns - 1) * sizes.gridGap).dp
                        } else if (wide) {
                            sizes.wideWidth.dp
                        } else {
                            sizes.posterWidth.dp
                        },
                    ),
                    // Without the A–Z rail the list keeps its width, so the toolbar and songs stay where they are.
                    contentPadding = PaddingValues(
                        start = 80.dp,
                        end = if (showRail) 22.dp else RAIL_SPACE.dp,
                        top = 150.dp,
                        bottom = 120.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(sizes.gridGap.dp),
                    verticalArrangement = Arrangement.spacedBy(if (songList) SONG_ROW_GAP.dp else 38.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .focusRequester(gridFocus)
                        // Nixie (TV 1.4, grid): the focus leaves the grid: the card left holds restoreFocus for the way back.
                        .onFocusChanged {
                            if (!it.hasFocus) {
                                restoreMark.mark(lastFocusId)
                                // Nixie (TV 1.5.5): with its title, or to the rail or the bar?
                                titleFocus.left(viewModel.state.value.lost(focusedId))
                            }
                        }
                        .nixieHoldDown(
                            heldDown,
                            gridState,
                            heldCard,
                            count = { state.items.size },
                            more = { !state.complete && !state.failed && !state.inFolders },
                            ask = viewModel::loadMore,
                        )
                        // Moving in with the D-pad (Down from the bar) lands on the card left last. Not a focus
                        // restorer: it would also take a request for another card, such as Left from the A–Z rail.
                        .focusProperties {
                            onEnter =
                                {
                                    if (requestedFocusDirection != FocusDirection.Enter) {
                                        runCatching { restoreFocus.requestFocus() }
                                    }
                                }
                        }
                        .focusGroup(),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "title") { Header(state) }
                    item(span = { GridItemSpan(maxLineSpan) }, key = "chips") {
                        val toolbarScope = rememberCoroutineScope()
                        Toolbar(
                            // The song rows sit closer together than cards: the toolbar keeps the cards' distance.
                            modifier = Modifier.padding(
                                vertical = if (songList) (38 - SONG_ROW_GAP).dp else 0.dp,
                            ).onFocusChanged {
                                inToolbar = it.hasFocus
                                if (it.hasFocus) {
                                    titleFocus.settled() // Nixie (TV 1.5.5)
                                    toolbarScope.launch { gridState.animateScrollToItem(0) }
                                }
                            },
                            state = state,
                            onScope = viewModel::setScope,
                            onFavoritesOnly = viewModel::toggleFavoritesOnly,
                            onUnwatchedOnly = viewModel::toggleUnwatchedOnly,
                            onSortMenu = viewModel::toggleSortMenu,
                            onSortAnchor = { sortAnchor = it },
                            sortButtonFocus = sortButtonFocus,
                            activeChip = activeChip,
                            onViewMenu = viewModel::toggleViewMenu,
                            onViewAnchor = { viewAnchor = it },
                            viewButtonFocus = viewButtonFocus,
                            onVideoOptions = {
                                sheetFromToolbar = true
                                viewModel.videosOptions(videosTitle)
                            },
                            optionsButtonFocus = optionsButtonFocus,
                            // Nixie (tv-1.0-r1): the sort menu's own flip (the active sort picked again), so it is kept.
                            onFlipOrder = { viewModel.setSort(viewModel.state.value.query.sort) },
                        )
                    }
                    if (folder != null) {
                        // Folders and videos each in rows of their own, always under their heading, as in a home video folder.
                        if (folder.folders.isNotEmpty()) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "section-folders",
                            ) { SectionHeading(stringResource(R.string.folder_section_folders)) }
                        }
                        folder.folders.forEachIndexed { index, sub ->
                            item(key = "folder-${sub.id}") {
                                FolderTile(
                                    sub,
                                    onClick = {
                                        enteredFolder = true
                                        viewModel.openFolder(sub)
                                    },
                                    onLongClick = { viewModel.folderOptions(sub) },
                                    modifier = entryFocus(sub.id.toString(), first = index == 0)
                                        .then(
                                            if (index == folder.folders.lastIndex) {
                                                Modifier.focusProperties {
                                                    end =
                                                        FocusRequester.Cancel
                                                }
                                            } else {
                                                Modifier
                                            },
                                        ),
                                )
                            }
                        }
                        if (folder.media.isNotEmpty()) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "section-videos",
                            ) { SectionHeading(stringResource(R.string.folder_section_videos)) }
                        }
                        folder.media.filterIsInstance<FolderMedia.Video>().forEachIndexed { index, video ->
                            val media = video.item
                            item(key = media.id) {
                                GridCard(
                                    imageUrl = media.thumbUrl ?: media.posterUrl,
                                    title = media.title,
                                    caption = media.parentTitle,
                                    onClick = { viewModel.playVideo(media, videosTitle) },
                                    onLongClick = { viewModel.videoOptions(media) },
                                    shape = CardShape.Wide,
                                    locked = media.showsLock(),
                                    modifier = entryFocus(
                                        media.id.toString(),
                                        first = folder.folders.isEmpty() && index == 0,
                                    ),
                                )
                            }
                        }
                    }
                    // Nixie (TV 1.4, grid): what each card needs from the list, read here and handed to GridEntry, so a
                    // page that comes in (or the loading flag) composes only the cards whose own values changed.
                    val items = state.items
                    val sort = state.query.sort.takeUnless { state.query.listedByName }
                    items.forEachIndexed { index, item ->
                        val group = item.group
                        if (group != null && startsGroup(items, index)) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                // Nixie (TV-S1): with its first title, as a group can come back further down
                                // (the server's order puts titles without a rating among those at 0).
                                key = "group-$group-${item.id}",
                                contentType = NixieGridCells.HEADING, // Nixie (TV-S2)
                            ) {
                                GroupHeading(group, state.query.sort, cards = !songList)
                            }
                        }
                        // Nixie (TV-S2): typed cells, so a card scrolled in reuses a card's composition.
                        // Nixie (TV-S13): after a jump rows start at its letter: the list's first row may end early.
                        val span = NixieGridCells.span(state.offset, state.rowPhase, index)
                        val last = index == items.lastIndex
                        // A group's last row is often short: Right goes to the rail, not up to the row above.
                        val groupEnd = showRail && group != null && (last || startsGroup(items, index + 1))
                        item(
                            key = item.id,
                            span = span,
                            contentType = NixieGridCells.typeOf(item),
                        ) {
                            GridEntry(
                                item = item,
                                index = index,
                                last = last,
                                groupEnd = groupEnd,
                                rail = showRail,
                                rowEnd = span != null,
                                sort = sort,
                                art = art,
                                targets = targets,
                                onFocused = onCardFocused,
                                onOpen = onOpen,
                                onPlaySong = onPlaySong,
                                onSongOptions = viewModel::songOptions,
                                onVideoOptions = viewModel::videoOptions,
                            )
                        }
                    }
                    when {
                        state.failed -> item(span = { GridItemSpan(maxLineSpan) }, key = NIXIE_LIBRARY_ERROR) {
                            // Where the titles would be; below titles already there it only needs its own height.
                            InFreeSpace(gridState, NIXIE_LIBRARY_ERROR, fill = state.items.isEmpty()) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(20.dp),
                                ) {
                                    Text(
                                        nixieStopWords(state), // Nixie (TV 1.5.4): and why
                                        style = GlacierText.body(21),
                                        color = GlacierColors.Mist,
                                        textAlign = TextAlign.Center,
                                    )
                                    PillButton(
                                        // Nixie (TV 1.5.4): with titles there the list goes on from them, the focus on
                                        // the last one meanwhile (the button goes away with the error).
                                        stringResource(
                                            if (state.items.isEmpty() || state.inFolders) {
                                                R.string.action_retry
                                            } else {
                                                R.string.nixie_library_load_rest
                                            },
                                        ),
                                        // The button goes away with the error: the titles take the focus, as on a first load.
                                        onClick = {
                                            keyPressed = false
                                            state.items.lastOrNull()?.takeIf { !state.inFolders }?.let {
                                                lastFocusId = it.id.toString()
                                                restoreMark.mark(lastFocusId)
                                                nixieRest++
                                            }
                                            viewModel.retry()
                                        },
                                        primary = true,
                                    )
                                }
                            }
                        }

                        state.loading && state.items.isEmpty() && folder == null -> item(
                            span = { GridItemSpan(maxLineSpan) },
                            key = "loading",
                        ) {
                            InFreeSpace(gridState, "loading", screenCentred = true) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(28.dp),
                                ) {
                                    SpinningDiamond(90)
                                    // Nixie (TV 1.5.4): the server asked for a wait: until when.
                                    state.nixieWaitUntil?.let {
                                        Text(
                                            nixieWaitWords(it),
                                            style = GlacierText.body(21),
                                            color = GlacierColors.Mist,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                    // A big list takes a while the first time: say how far it has come.
                                    progress?.takeIf { it.isFor(state.query) }?.let {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                stringResource(
                                                    R.string.library_loading_progress,
                                                    it.loaded,
                                                    countText(state.query.scope, state.query.kind, it.total),
                                                ),
                                                style = GlacierText.body(21),
                                                color = GlacierColors.Mist,
                                                textAlign = TextAlign.Center,
                                            )
                                            Text(
                                                stringResource(R.string.library_loading_once),
                                                style = GlacierText.body(17),
                                                color = GlacierColors.Mist,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        state.complete && state.items.isEmpty() -> item(
                            span = { GridItemSpan(maxLineSpan) },
                            key = "empty",
                        ) {
                            InFreeSpace(gridState, "empty", screenCentred = true) {
                                // Nixie (tv-home-two-rows): the Collections page on a server with none says so.
                                Text(
                                    stringResource(
                                        // Nixie: with nothing made, the Made by Nixie tab's own words
                                        when {
                                            state.inFolders -> R.string.folder_empty
                                            state.query.nixieMade -> R.string.nixie_made_none
                                            state.query.favoritesOnly && state.query.kind == LibraryKind.Music -> R.string.library_empty_music_favorites
                                            state.query.favoritesOnly -> R.string.library_empty_favorites
                                            state.query.unwatchedOnly -> R.string.library_empty_unwatched
                                            state.query.nixieAllCollections -> R.string.nixie_collections_none
                                            else -> R.string.library_empty
                                        },
                                    ),
                                    style = GlacierText.body(21),
                                    color = GlacierColors.Mist,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.width(720.dp),
                                )
                            }
                        }

                        else -> Unit
                    }
                }
            }
            // Nixie (TV-S2): the focused title's letter is read in the rail's own scope, not by the whole screen.
            if (showRail) {
                NixieOwnScope {
                    // The rail is composed again only when the letter changes, not at every move.
                    val items = state.items
                    val current by remember(items) {
                        derivedStateOf { items.firstOrNull { it.id.toString() == focusedId }?.let(::letterOf) }
                    }
                    AlphabetRail(
                        letters = state.letters,
                        descending = state.query.orderDescending,
                        current = current,
                        focus = railFocus,
                        onLetter = { viewModel.jumpToLetter(it, columns) },
                        // Left lands on the title a letter jumped to, while it is on screen (visible items carry the titles' ids as keys).
                        onLeft = {
                            val target = jumpTarget
                            target != null &&
                                gridState.layoutInfo.visibleItemsInfo.any { it.key.toString() == target } &&
                                runCatching { jumpFocus.requestFocus() }.getOrDefault(false)
                        },
                        modifier = Modifier
                            .padding(end = 22.dp)
                            .offset { IntOffset(0, if (railTop >= 0) railTop else RAIL_TOP.dp.roundToPx()) },
                    )
                }
            }
        }

        val anchor = sortAnchor
        if (state.sortMenuOpen && anchor != null) {
            SortMenu(
                sorts = state.query.sorts,
                current = state.query.sort,
                label = { stringResource(it.label) },
                anchor = anchor,
                onSort = viewModel::setSort,
                onDismiss = { viewModel.toggleSortMenu(false) },
                descending = state.query.descending,
            )
        }

        val view = state.musicVideoView
        val viewMenuAnchor = viewAnchor
        if (state.viewMenuOpen && view != null && viewMenuAnchor != null) {
            SortMenu(
                sorts = MusicVideoView.entries,
                current = view,
                label = { stringResource(it.label) },
                anchor = viewMenuAnchor,
                onSort = viewModel::setMusicVideoView,
                onDismiss = { viewModel.toggleViewMenu(false) },
            )
        }

        // Nixie (TV-S1): a wait for the whole list while titles are on screen (an A–Z jump) says how far it has come,
        // under the top bar's end; read in its own scope, so the count moving composes only this line.
        if (state.items.isNotEmpty()) {
            val corner = Modifier.align(Alignment.TopEnd).padding(top = 112.dp, end = 24.dp)
            NixieOwnScope {
                progress?.takeIf { it.isFor(state.query) }?.let {
                    Text(
                        stringResource(
                            R.string.library_loading_progress,
                            it.loaded,
                            countText(state.query.scope, state.query.kind, it.total),
                        ),
                        style = GlacierText.body(17),
                        color = GlacierColors.Mist,
                        modifier = corner,
                    )
                }
            }
        }

        // Nixie (TV 1.5.4): how long the list waits for the server, or why it stopped, with titles on screen.
        NixieLibraryNotice(state, gridState, Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp))

        MusicActionsSheet(viewModel.musicActions)

        TopNav(
            // Nixie: a starred library's page lights its own entry; the Collections page its (tv-home-two-rows).
            active = if (state.query.nixieAllCollections) {
                NavTarget.Collections
            } else {
                nixieLibraryTarget(state.query.kind, state.query.libraryId)
            },
            kinds = LocalLibraryKinds.current,
            userName = state.userName,
            onSelect = viewModel::onNav,
            down = gridFocus,
            focusRequester = navFocus,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 34.dp)
                .onFocusChanged { nixieBar = it.hasFocus },
            backHome = viewModel.inNavBar && nixieArrived, // Nixie (TV 1.5.0)
        )
    }
}

/**
 * Nixie (TV 1.4, grid): what every card of the grid shares (made once per screen): the focus requesters a card may hold,
 * the A–Z jump's target and the card that holds the restore focus ([NixieRestoreMark]).
 */
@Stable
internal class GridEntryTargets(
    val jumpFocus: FocusRequester,
    val firstCardFocus: FocusRequester,
    val restoreFocus: FocusRequester,
    val railFocus: FocusRequester,
    val jumpTarget: State<String?>,
    val restoreMark: NixieRestoreMark,
)

/** For the tests (TV 1.4, grid): how many times a [GridEntry]'s own composition ran; a page that comes in runs none. */
@VisibleForTesting
internal object GridEntryRuns {
    var count = 0
}

/**
 * Nixie (TV 1.4, grid): one title of the library grid, a card or a song's row. Its own composable, with what it shows
 * and does as parameters, so it is skipped when a page comes in and nothing of its own changed: the cards on and around
 * the screen (about 60 on a 1080p TV) were all composed again at each page, a stall on a 2 GB box. [last] is the list's
 * last title, [groupEnd] its group's last (Right goes to the A–Z [rail] from both), [rowEnd] a short first row's last.
 */
@Suppress("LongParameterList") // Nixie: the values of one card, each compared for skipping
@Composable
internal fun GridEntry(
    item: MediaItem,
    index: Int,
    last: Boolean,
    groupEnd: Boolean,
    rail: Boolean,
    rowEnd: Boolean,
    sort: LibrarySort?,
    art: GridArtSizes,
    targets: GridEntryTargets,
    onFocused: (String, Int) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onPlaySong: (MediaItem) -> Unit,
    onSongOptions: (MediaItem) -> Unit,
    onVideoOptions: (MediaItem) -> Unit,
) {
    GridEntryRuns.count++
    val id = item.id.toString()
    // Nixie (TV-S2): each card follows only whether it is the one to focus, not every move.
    val isJumpTarget by remember(id) { derivedStateOf { id == targets.jumpTarget.value } }
    val isRestored by remember(id) { derivedStateOf { id == targets.restoreMark.id } }
    val focus = when {
        isJumpTarget -> Modifier.focusRequester(targets.jumpFocus)
        index == 0 -> Modifier.focusRequester(targets.firstCardFocus)
        else -> Modifier
    }.then(if (isRestored) Modifier.focusRequester(targets.restoreFocus) else Modifier)
        // A group's last row is often short: Right goes to the rail, not up to the row above.
        .then(if (groupEnd) Modifier.focusProperties { end = targets.railFocus } else Modifier)
        // Nixie (tv-1.0-r1): the list's last card too, grouped or not: to the rail, else it stays.
        .nixieListEnd(last, targets.railFocus.takeIf { rail })
    val onFocus = Modifier.onFocusChanged { if (it.isFocused) onFocused(id, index) }
    if (item.kind == ItemKind.Song) {
        SongRow(
            title = item.title,
            durationMs = item.runtimeMs,
            coverUrl = item.posterUrl,
            showCover = true,
            artist = item.parentTitle,
            album = item.album,
            showArtist = true,
            showAlbum = true,
            onClick = { onPlaySong(item) },
            onOptions = { onSongOptions(item) },
            modifier = focus.then(onFocus),
        )
    } else {
        GridCard(
            // Nixie (TV-S2, TV-S1): the artwork asked at the card's size, posters as the web.
            imageUrl = NixieGridArt.cardUrl(item, art),
            title = item.title,
            caption = captionFor(item, sort = sort),
            onClick = { onOpen(item) },
            onLongClick = if (item.kind == ItemKind.MusicVideo) ({ onVideoOptions(item) }) else null,
            shape = when (item.kind) {
                ItemKind.Album, ItemKind.Playlist -> CardShape.Square
                ItemKind.Artist -> CardShape.Round
                ItemKind.MusicVideo -> CardShape.Wide
                else -> CardShape.Poster
            },
            // Played means nothing for music: music videos carry no check.
            watched = item.played && item.kind in WatchedKinds, // Nixie (TV-S2): made once
            // Collections and shows count what is left to watch; a collection's size is in the caption.
            count = item.unwatchedCount.takeIf {
                item.kind == ItemKind.Collection ||
                    item.kind == ItemKind.Series
            },
            locked = item.showsLock(),
            // Nixie (TV-S13): a short first row's last card keeps its width.
            modifier = focus.then(onFocus).nixieRowEnd(rowEnd),
        )
    }
}

/**
 * [content] in the middle of the space the titles would fill: from the grid item [key] down to
 * the grid's bottom edge. Without [fill] just in the middle of its own row. [screenCentred] puts it
 * in the middle of the screen across, wherever the grid ends (with or without the A–Z rail).
 */
@Composable
private fun InFreeSpace(
    gridState: LazyGridState,
    key: String,
    fill: Boolean = true,
    screenCentred: Boolean = false,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    // Read in a derived state: the layout info changes with every scrolled pixel.
    val height by remember(gridState, key) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val top = info.visibleItemsInfo.firstOrNull { it.key == key }?.offset?.y
            top?.let { with(density) { (info.viewportEndOffset - info.afterContentPadding - it).toDp() } }
        }
    }
    val min = if (fill) LOADER_MIN_HEIGHT.dp else 0.dp
    val screenWidth = LocalWindowInfo.current.containerSize.width
    var shift by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier
            .fillMaxWidth()
            .then(if (fill) Modifier.height((height ?: min).coerceAtLeast(min)) else Modifier)
            .then(
                if (screenCentred) {
                    Modifier.onGloballyPositioned {
                        shift =
                            screenWidth / 2f - (it.positionInRoot().x + it.size.width / 2f)
                    }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.graphicsLayer { translationX = shift }) { content() } }
}

/** The small heading over a group of a list sorted by something else than the title. */
@Composable
private fun GroupHeading(
    group: ListGroup,
    sort: LibrarySort,
    cards: Boolean,
) {
    Text(
        groupLabel(group, sort),
        style = GlacierText.body(19, FontWeight.SemiBold),
        color = GlacierColors.Mist,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        // The grid keeps its row gap below the heading too: drawn lower, it sits with its cards.
        modifier = if (cards) {
            Modifier.offset(y = GROUP_HEADING_DROP.dp)
        } else {
            Modifier.padding(start = 24.dp, top = 8.dp)
        },
    )
}

/** The heading over a music video folder's subfolders or videos, drawn like a group heading. */
@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = GlacierText.body(19, FontWeight.SemiBold),
        color = GlacierColors.Mist,
        modifier = Modifier.offset(y = GROUP_HEADING_DROP.dp),
    )
}

@Composable
private fun groupLabel(group: ListGroup, sort: LibrarySort): String = when (group) {
    is ListGroup.Month -> {
        val locale = LocalLocale.current.platformLocale
        YearMonth.of(group.year, group.month)
            .format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "LLLLyyyy"), locale))
    }

    is ListGroup.Year -> group.year.toString()

    is ListGroup.Stars -> stringResource(R.string.group_stars, group.stars)

    is ListGroup.Length ->
        if (group.toMinutes <= 60) {
            stringResource(R.string.group_minutes, group.fromMinutes, group.toMinutes)
        } else {
            stringResource(R.string.group_hours, hoursText(group.fromMinutes), hoursText(group.toMinutes))
        }

    is ListGroup.Name -> group.name

    ListGroup.Unknown -> stringResource(
        when (sort) {
            LibrarySort.DateAdded -> R.string.group_unknown_date
            LibrarySort.Year -> R.string.group_unknown_year
            LibrarySort.Rating -> R.string.group_unknown_rating
            LibrarySort.Runtime -> R.string.group_unknown_length
            LibrarySort.Artist -> R.string.group_unknown_artist
            LibrarySort.Album, LibrarySort.Title -> R.string.group_unknown_album
        },
    )
}

/** 90 minutes as "1:30". */
private fun hoursText(minutes: Int): String = "%d:%02d".format(Locale.ROOT, minutes / 60, minutes % 60)

@Composable
private fun Header(state: LibraryState) {
    // Nixie (tv-home-two-rows): the Collections page is called that.
    val title = state.title ?: stringResource(
        if (state.query.nixieAllCollections) R.string.scope_collections else state.query.kind.title,
    )
    // Nixie: a theme's heading (NixieSlots.browse.libraryHeader) with the same two lines.
    NixieTheme.slots.browse.libraryHeader?.let { header ->
        return header(title, headerLine(state), Modifier)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = GlacierText.display(50), color = GlacierColors.Ice)
        // The sort button already shows sort and order, so the line only counts. It keeps its
        // height while a filter loads, so the chips below do not jump up.
        val total = state.total
        // In the folder view, the way down to the folder shown instead.
        Text(
            when {
                state.inFolders ->
                    (listOf(stringResource(R.string.scope_music_videos)) + state.folderPath.map { it.name })
                        .joinToString(" › ")

                total != null -> countText(state.query.scope, state.query.kind, total)

                else -> " "
            },
            style = GlacierText.body(19),
            color = GlacierColors.Mist,
        )
    }
}

// Nixie: the line under a library's title, as Glacier's Header writes it.
@Composable
private fun headerLine(state: LibraryState): String {
    val total = state.total
    return when {
        state.inFolders ->
            (listOf(stringResource(R.string.scope_music_videos)) + state.folderPath.map { it.name }).joinToString(" › ")

        total != null -> countText(state.query.scope, state.query.kind, total)

        else -> " "
    }
}

@Composable
private fun Toolbar(
    modifier: Modifier,
    state: LibraryState,
    onScope: (LibraryScope) -> Unit,
    onFavoritesOnly: () -> Unit,
    onUnwatchedOnly: () -> Unit,
    onSortMenu: (Boolean) -> Unit,
    onSortAnchor: (Rect) -> Unit,
    sortButtonFocus: FocusRequester,
    activeChip: FocusRequester,
    onViewMenu: (Boolean) -> Unit,
    onViewAnchor: (Rect) -> Unit,
    viewButtonFocus: FocusRequester,
    /** The options for the music videos Play would play. */
    onVideoOptions: () -> Unit,
    optionsButtonFocus: FocusRequester,
    /** Nixie (tv-1.0-r1): flips the list's direction (the Collections page's order button). */
    onFlipOrder: () -> Unit,
) {
    Row(
        modifier
            // Moving into the toolbar lands on the active filter, not the geometrically nearest chip.
            // A request for one control (the sort button after its menu closes) is left alone.
            .focusProperties {
                onEnter =
                    { if (requestedFocusDirection != FocusDirection.Enter) activeChip.requestFocus() }
            }
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        state.scopes.forEach { scope ->
            val active = scope == state.query.scope
            FilterChip(
                label = stringResource(scope.label),
                active = active,
                onClick = { onScope(scope) },
                modifier = if (active) Modifier.focusRequester(activeChip) else Modifier,
            )
        }
        Spacer(Modifier.weight(1f))
        // The filters narrow every tab, so they sit apart from the tabs, by the sort. Music videos choose their view there instead.
        val view = state.musicVideoView
        if (state.query.scope == LibraryScope.MusicVideos) {
            ToolbarButton(
                null,
                GlacierIcons.More,
                onClick = onVideoOptions,
                contentDescription = stringResource(R.string.music_options),
                modifier = Modifier.focusRequester(optionsButtonFocus),
            )
            if (view != null) {
                SortButton(
                    label = stringResource(view.label),
                    open = state.viewMenuOpen,
                    onClick = { onViewMenu(!state.viewMenuOpen) },
                    icon = GlacierIcons.Grid,
                    modifier = Modifier
                        .focusRequester(viewButtonFocus)
                        .onGloballyPositioned { onViewAnchor(it.boundsInRoot()) },
                )
            }
        } else if (state.query.filterable) {
            if (state.query.kind != LibraryKind.Music) {
                ToggleChip(
                    label = stringResource(R.string.scope_unwatched),
                    on = state.query.unwatchedOnly,
                    icon = GlacierIcons.Seen,
                    iconOn = GlacierIcons.Seen,
                    onClick = onUnwatchedOnly,
                )
            }
            ToggleChip(
                label = stringResource(R.string.scope_favorites),
                on = state.query.favoritesOnly,
                icon = GlacierIcons.Heart,
                iconOn = GlacierIcons.HeartFilled,
                onClick = onFavoritesOnly,
            )
        }
        // Nixie (tv-1.0-r1): the Collections page's direction, flipped in one press (NixieCollectionsPage).
        NixieOrderButton(state.query, onFlip = onFlipOrder)
        // Genres are always listed by name.
        if (!state.query.listedByName) {
            SortButton(
                label = stringResource(state.query.sort.label),
                open = state.sortMenuOpen,
                descending = state.query.descending,
                onClick = { onSortMenu(!state.sortMenuOpen) },
                modifier = Modifier
                    .focusRequester(sortButtonFocus)
                    .onGloballyPositioned { onSortAnchor(it.boundsInRoot()) },
            )
        }
    }
}

/** A–Z rail next to the grid, shown when sorting by title. Letters without titles are dimmed. */
@Composable
internal fun AlphabetRail(
    letters: Set<Char>,
    descending: Boolean,
    current: Char?,
    /** On the current letter, else the first one with titles. */
    focus: FocusRequester,
    onLetter: (Char) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Left from a letter: true when it put the focus somewhere itself, such as on the title a letter
     * jumped to; false leaves Left to the nearest title.
     */
    onLeft: (() -> Boolean)? = null,
) {
    val direction = LocalLayoutDirection.current
    val order = if (descending) AlphabetLetters.reversed() else AlphabetLetters
    val focused = current?.takeIf { it in letters } ?: order.firstOrNull { it in letters }
    Column(
        // Coming in from any side lands on the current letter, not the nearest one. Before the
        // caller's modifier, so its focus properties still reach the letters.
        Modifier
            .focusProperties { onEnter = { runCatching { focus.requestFocus() } } }
            .focusGroup()
            .onPreviewKeyEvent { event ->
                event.type == KeyEventType.KeyDown && event.key == direction.startKey && onLeft?.invoke() == true
            }
            .then(modifier)
            .width(48.dp)
            .clip(PillShape)
            .background(GlacierColors.GlassFill)
            .border(1.dp, GlacierColors.GlassBorder, PillShape)
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        order.forEach { letter ->
            RailLetter(
                letter,
                available = letter in letters,
                current = letter == current,
                onClick = { onLetter(letter) },
                modifier = if (letter == focused) Modifier.focusRequester(focus) else Modifier,
            )
        }
    }
}

@Composable
private fun RailLetter(
    letter: Char,
    available: Boolean,
    current: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val accent = LocalAccent.current.main
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // Nixie: a theme's letter colours (NixieSlots.browse.letterRail).
    val look = NixieTheme.slots.browse.letterRail?.invoke(focused, current, available)
    Box(
        modifier
            .focusScale(focused)
            .size(34.dp, 20.dp)
            .clip(PillShape)
            .background(
                look?.background ?: when {
                    focused -> accent
                    current -> accent.copy(alpha = 0.18f)
                    else -> Color.Transparent
                },
            )
            .then(look?.let { Modifier.underline(it.underline) } ?: Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = available, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            letter.toString(),
            style = GlacierText.body(14, FontWeight.Bold),
            // Nixie: black or white on an accent picked in Settings (GlacierColors.OnAccent).
            color = look?.foreground ?: when {
                focused -> GlacierColors.OnAccent
                current -> GlacierColors.Ice
                available -> GlacierColors.Mist
                else -> Color(0x38E8F4F7)
            },
        )
    }
}

/**
 * Vertical scrolling of grid rows: a focused row settles [ROW_PIVOT] from the
 * top, ignoring small offsets within the same row. The header scrolls itself
 * back to the top when it gains focus (see [Toolbar]), so the spec leaves
 * anything above the first row alone.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberGridPivotSpec(gridState: LazyGridState, headerItems: Int = HEADER_ITEMS): BringIntoViewSpec {
    val density = LocalDensity.current
    return remember(gridState, density, headerItems) {
        val pivot = with(density) { ROW_PIVOT.dp.toPx() }
        val tolerance = with(density) { ROW_TOLERANCE.dp.toPx() }
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(
                offset: Float,
                size: Float,
                containerSize: Float,
            ): Float {
                if (gridState.firstVisibleItemIndex < headerItems && offset < pivot) return 0f
                val distance = offset - pivot
                return if (abs(distance) < tolerance) 0f else distance
            }
        }
    }
}

/**
 * The top of the first row of cards ([firstCard] the grid item it starts with) while the grid is scrolled all the way up, else null. The A–Z rail
 * stays there and does not scroll with the grid; [RAIL_TOP] until it is known.
 */
internal fun firstRowHome(gridState: LazyGridState, firstCard: Int = HEADER_ITEMS): Int? {
    if (gridState.firstVisibleItemIndex != 0 || gridState.firstVisibleItemScrollOffset != 0) return null
    val info = gridState.layoutInfo
    val firstRow = info.visibleItemsInfo.firstOrNull { it.index == firstCard } ?: return null
    return firstRow.offset.y - info.viewportStartOffset
}

/**
 * Filed as the library sorts it: by its artist or album when listed under them, else by its name.
 * A song's sort name starts with its disc and track numbers, so songs go by their title.
 */
private fun letterOf(item: MediaItem): Char? = when (val group = item.group) {
    is ListGroup.Name -> railLetter(group.name)
    null -> railLetter(if (item.kind == ItemKind.Song) item.title else NameOrder.title(item.title, item.sortName))
    else -> null
}

/** Nixie (TV 1.5.5): there are titles, and [id]'s is not one of them now. */
private fun LibraryState.lost(id: String?): Boolean = items.isNotEmpty() && items.none { it.id.toString() == id }

/** Whether the title at [index] is the first of its group, so its heading goes before it. */
private fun startsGroup(items: List<MediaItem>, index: Int): Boolean =
    items[index].group != null && items.getOrNull(index - 1)?.group != items[index].group

/** Each title's index in the grid: after the title and toolbar, and after the group headings up to it. */
private fun gridPositions(items: List<MediaItem>): IntArray {
    var headings = 0
    return IntArray(items.size) { index ->
        if (startsGroup(items, index)) headings++
        HEADER_ITEMS + headings + index
    }
}

/** The card's caption, plus the value the grid is sorted by when the caption does not show it yet. */
@Composable
private fun captionFor(item: MediaItem, sort: LibrarySort?): String? {
    val showsYear = item.kind in YearKinds // Nixie (TV-S2): made once
    val sorted = when (sort) {
        LibrarySort.Year -> item.year?.takeUnless { showsYear }?.toString()

        LibrarySort.Runtime ->
            if (item.kind == ItemKind.Song) {
                item.runtimeMs?.let(::formatTime)
            } else {
                item.runtimeMinutes?.takeIf { it > 0 }?.let { runtimeText(it) }
            }

        LibrarySort.Rating -> item.communityRating?.let { "★ ${ratingText(it)}" }

        else -> null
    }
    return listOfNotNull(baseCaption(item), sorted).joinToString(" · ").ifEmpty { null }
}

@Composable
private fun baseCaption(item: MediaItem): String? = when (item.kind) {
    ItemKind.Album, ItemKind.Song -> item.parentTitle

    ItemKind.MusicVideo -> item.parentTitle

    ItemKind.Collection, ItemKind.Genre, ItemKind.Playlist -> item.childCount?.let {
        pluralStringResource(R.plurals.count_titles, it, it)
    }

    ItemKind.Artist -> item.childCount?.let { pluralStringResource(R.plurals.count_albums, it, it) }

    else -> yearText(item)
}

@Composable
private fun countText(
    scope: LibraryScope,
    kind: LibraryKind,
    count: Int,
): String = when (scope) {
    // Nixie: the made ones are collections too
    LibraryScope.Collections, LibraryScope.NixieMade -> pluralStringResource(R.plurals.count_collections, count, count)

    LibraryScope.Genres -> pluralStringResource(R.plurals.count_genres, count, count)

    LibraryScope.Artists -> pluralStringResource(R.plurals.count_artists, count, count)

    LibraryScope.Playlists -> pluralStringResource(R.plurals.count_playlists, count, count)

    LibraryScope.Albums -> pluralStringResource(R.plurals.count_albums, count, count)

    LibraryScope.Songs -> pluralStringResource(R.plurals.count_songs, count, count)

    LibraryScope.MusicVideos -> pluralStringResource(R.plurals.count_videos, count, count)

    else -> if (kind == LibraryKind.Music) {
        pluralStringResource(R.plurals.count_albums, count, count)
    } else {
        pluralStringResource(R.plurals.count_titles, count, count)
    }
}

private val LibraryScope.label: Int
    get() = when (this) {
        LibraryScope.All -> R.string.scope_all
        LibraryScope.Collections -> R.string.scope_collections
        LibraryScope.Genres -> R.string.scope_genres
        LibraryScope.Albums -> R.string.scope_albums
        LibraryScope.Artists -> R.string.scope_artists
        LibraryScope.Songs -> R.string.scope_songs
        LibraryScope.MusicVideos -> R.string.scope_music_videos
        LibraryScope.Playlists -> R.string.scope_playlists
        LibraryScope.NixieMade -> R.string.nixie_made // Nixie
    }

private val MusicVideoView.label: Int
    get() = when (this) {
        MusicVideoView.All -> R.string.music_videos_view_all
        MusicVideoView.Folders -> R.string.music_videos_view_folders
    }

private val LibrarySort.label: Int
    get() = when (this) {
        LibrarySort.DateAdded -> R.string.sort_date_added
        LibrarySort.Title -> R.string.sort_title
        LibrarySort.Artist -> R.string.sort_artist
        LibrarySort.Album -> R.string.sort_album
        LibrarySort.Year -> R.string.sort_year
        LibrarySort.Rating -> R.string.sort_rating
        LibrarySort.Runtime -> R.string.sort_runtime
    }

/** The A–Z rail's width and gap right of it, plus the grid's own 22. */
private const val RAIL_SPACE = 92

/** The song list loads more this many songs before its end. */
private const val SONG_LOOKAHEAD = 20

/** How much lower a group heading over cards is drawn than its place in the grid. */
private const val GROUP_HEADING_DROP = 22

/** The grid's loader is at least this tall before the grid has measured where it sits. */
private const val LOADER_MIN_HEIGHT = 360

/** Nixie (TV-S2): titles that carry a watched check, a set made once instead of for every card composed. */
private val WatchedKinds = setOf(ItemKind.Movie, ItemKind.Series, ItemKind.Episode, ItemKind.Collection)

/** Nixie (TV-S2): titles whose caption already shows the year (made once). */
private val YearKinds = setOf(ItemKind.Movie, ItemKind.Series, ItemKind.Episode)
