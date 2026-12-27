// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierCard
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierShapes
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.LocalAccent
import io.github.glacier_jellyfin.androidtv.core.designsystem.ModalSheet
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillButton
import io.github.glacier_jellyfin.androidtv.core.designsystem.focusFrame
import io.github.glacier_jellyfin.androidtv.core.designsystem.ignoreHeldOk
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.ui.LocalCardSizes
import io.github.glacier_jellyfin.androidtv.ui.ProgressBar
import io.github.glacier_jellyfin.androidtv.ui.yearText
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRemovals
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.play.PlayLabels
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.asAccentText
import io.github.mbustos27.nixie.tv.detail.EpisodeTrail
import io.github.mbustos27.nixie.tv.detail.goToSeasonLabel
import io.github.mbustos27.nixie.tv.play.episodeCodeText
import java.util.UUID

/*
 * Nixie: Home's Continue watching and Up next rows (desktop Nixie 1.2.0): the Undo card, the Remove sheet and the
 * focus kept in a row whose cards change. The page that draws the rows is NixieHomePage (tv-home-two-rows).
 */

/** An Up next card's second line: the episode and its title. */
@Composable
internal fun upNextSubtitle(item: MediaItem): String {
    val season = item.seasonNumber
    val episode = item.episodeNumber
    return if (item.kind == ItemKind.Episode && season != null && episode != null) {
        listOfNotNull(episodeCodeText(season, episode), item.title).joinToString(" · ")
    } else {
        yearText(item).orEmpty()
    }
}

/**
 * A card taken out of Continue watching, in its place for [ContinueWatchingRemovals.UNDO_MS]:
 * it says so, a bar runs down the time left, and OK puts the card back. TV 1.2 (B8): a hidden show's card too, in
 * either row ([said]: "Show hidden").
 */
@Composable
fun NixieUndoCard(
    title: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
    @StringRes said: Int = R.string.nixie_cw_removed,
) {
    val sizes = LocalCardSizes.current
    val shape = RoundedCornerShape(GlacierShapes.RadiusMd)
    val left = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        left.animateTo(0f, tween(ContinueWatchingRemovals.UNDO_MS.toInt(), easing = LinearEasing))
    }
    GlacierCard(onClick = onUndo, modifier = modifier.width(sizes.continueWidth.dp)) { focused ->
        Box(
            Modifier
                .size(sizes.continueWidth.dp, sizes.continueHeight.dp)
                .focusFrame(focused, shape)
                .clip(shape)
                .background(GlacierColors.GlassFill2),
        ) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(said),
                    style = GlacierText.body(22, FontWeight.SemiBold),
                    color = GlacierColors.Ice,
                )
                Text(
                    stringResource(R.string.nixie_cw_undo),
                    style = GlacierText.body(17),
                    color = if (focused) LocalAccent.current.main.asAccentText() else GlacierColors.Mist,
                )
            }
            ProgressBar(
                progress = left.value,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = 20.dp)
                    .height(5.dp),
            )
        }
        // tv-home-two-rows: as tall as the card it stands for, so the rows (at the foot of Home) never move when it
        // comes or goes: a theme that draws its still cards with the words on them has no caption under them.
        if (NixieTheme.slots.stillCard == null) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = GlacierText.body(19, FontWeight.SemiBold), color = GlacierColors.Mist, maxLines = 1)
                // ContinueCard's second line (its subtitle), left empty.
                Text("", style = GlacierText.body(16), maxLines = 1)
            }
        }
    }
}

/**
 * The card's menu for [item] (none while null): its page ([onDetails], TV 1.1.1: OK on the card plays it) and, for a
 * Continue watching card ([removable]), Remove. Once it closes with Remove or Cancel, the focus goes back to the card's
 * place ([returnTo]), where the Undo card now stands after a removal. Without [onDetails] it is the Remove sheet alone.
 * TV 1.2 (B8): an episode's card on Silo ([hideable]) also has Hide show ([onHide]), whose Undo card stands in the card's
 * place too. The episode trail: with [onGo], an episode's card has "Go to season" and "Go to show" (EpisodeTrail), each
 * only when the card says where that is; [onGo] closes the menu and opens the page.
 */
@Composable
fun NixieRemoveSheetHost(
    item: MediaItem?,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
    returnTo: (MediaItem) -> FocusRequester?,
    onDetails: (() -> Unit)? = null,
    removable: (MediaItem) -> Boolean = { true },
    hideable: (MediaItem) -> Boolean = { false },
    onHide: () -> Unit = {},
    onGo: ((DetailRoute) -> Unit)? = null,
) {
    var back by remember { mutableStateOf<MediaItem?>(null) }
    item?.let {
        val trail = remember(it, onGo != null) { if (onGo != null) EpisodeTrail.of(it) else EpisodeTrail.None }
        NixieRemoveSheet(
            it.parentTitle ?: it.title,
            onRemove = {
                back = it
                onRemove()
            },
            onCancel = {
                back = it
                onCancel()
            },
            onDetails = onDetails,
            removable = removable(it),
            // TV 1.2 (B8)
            hideable = hideable(it),
            onHide = {
                back = it
                onHide()
            },
            onGoSeason = trail.season?.let { crumb -> { onGo?.invoke(crumb.route) } },
            goSeasonNumber = trail.season?.number,
            onGoShow = trail.show?.let { crumb -> { onGo?.invoke(crumb.route) } },
            // TV 1.4.2: an episode's menu says which episode ("S8 E17"), as its card and its Play button do.
            episode = PlayLabels.code(it)?.let { code -> episodeCodeText(code) },
        )
    }
    LaunchedEffect(back) {
        val card = back ?: return@LaunchedEffect
        withFrameNanos { }
        returnTo(card)?.let { runCatching { it.requestFocus() } }
        back = null
    }
}

/** The test tag of the card's menu (TV 1.1.1). */
const val NIXIE_CARD_MENU_TAG = "nixie-card-menu"

/** The test tag of the card menu's heading. */
const val NIXIE_CARD_MENU_TITLE_TAG = "nixie-card-menu-title"

/** The test tag of the episode's code under the card menu's heading ("S8 E17"). */
const val NIXIE_CARD_MENU_EPISODE_TAG = "nixie-card-menu-episode"

/** The test tag of the card menu's line about the focused button. */
const val NIXIE_CARD_MENU_LINE_TAG = "nixie-card-menu-line"

/** What the card menu's line is about: the button the focus is on, when it takes something away. */
private enum class MenuLine { None, Remove, Hide }

/** On each menu button: the focus coming to it shows its [line] (none for a button that takes nothing away). */
private fun Modifier.says(line: MenuLine, show: (MenuLine) -> Unit): Modifier =
    onFocusChanged { if (it.isFocused) show(line) }

/** Room kept for the line: two lines (Remove's in the narrower menus, Hide show's in English and Spanish). */
private const val MENU_LINES = 2

/**
 * The card's menu's width: Glacier's sheet, and TV 1.2's with Hide show (up to four buttons: Cancel, Details, Remove,
 * Hide show; German's "Serie ausblenden" is the longest) and its two lines of words.
 */
private const val NARROW_SHEET = 560
private const val WIDE_SHEET = 920

/** The episode trail: room for "Go to season" beside "Go to show" (Spanish's "Ir a la temporada" is the longest). */
private const val GO_SHEET = 680

/** The test tags of the card menu's ways up (the episode trail). */
object NixieCardMenuTags {
    const val GO_SEASON = "nixie-card-menu-go-season"
    const val GO_SHOW = "nixie-card-menu-go-show"
}

/**
 * Holding OK on a Continue watching card: take it out of the row. Cancel has the focus. TV 1.1.1 (F1): with
 * [onDetails] it is the card's menu, titled with the card's [title]: Details (its page), and Remove when [removable]
 * (Up next's cards have none). TV 1.2 (B8): Hide show when [hideable] (an episode's card on Silo), in either row; the
 * menu says what it does before it is pressed (desktop 1.12's Major: the watch service's part was only in a tooltip).
 * The episode trail: [onGoSeason] and [onGoShow] (an episode's card) are a row of their own over the menu's buttons,
 * one Up from Cancel, so the buttons' order and the focus on Cancel stay as they were. The season's entry names it
 * as the page's crumb does ("Go to Season 2", [goSeasonNumber]) when the card says its number.
 */
@Composable
fun NixieRemoveSheet(
    title: String,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
    onDetails: (() -> Unit)? = null,
    removable: Boolean = true,
    hideable: Boolean = false,
    onHide: () -> Unit = {},
    onGoSeason: (() -> Unit)? = null,
    onGoShow: (() -> Unit)? = null,
    goSeasonNumber: Int? = null,
    episode: String? = null,
) {
    // TV 1.2 (B8): Hide show needs a wider sheet (Remove was cut short beside two buttons in 1.1.1).
    val wide = onDetails != null && hideable
    val goes = onDetails != null && (onGoSeason != null || onGoShow != null)
    val width = when {
        wide -> WIDE_SHEET
        goes -> GO_SHEET
        else -> NARROW_SHEET
    }
    var said by remember { mutableStateOf(MenuLine.None) }
    ModalSheet(onDismiss = onCancel, width = width) {
        Column(
            Modifier.testTag(NIXIE_CARD_MENU_TAG),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (onDetails != null) {
                Text(
                    title,
                    style = GlacierText.display(28),
                    color = GlacierColors.Ice,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag(NIXIE_CARD_MENU_TITLE_TAG),
                )
                // TV 1.4.2: the show's name alone did not say which episode the menu is about. The code has a line of
                // its own: after the name on one line, a name longer than two lines cut it off.
                if (episode != null) {
                    Text(
                        episode,
                        style = GlacierText.body(22, FontWeight.SemiBold),
                        color = GlacierColors.Ice,
                        maxLines = 1,
                        modifier = Modifier.testTag(NIXIE_CARD_MENU_EPISODE_TAG),
                    )
                }
            } else {
                Text(
                    stringResource(R.string.nixie_cw_remove_title),
                    style = GlacierText.display(28),
                    color = GlacierColors.Ice,
                )
                Text(
                    stringResource(R.string.nixie_cw_remove_body, title),
                    style = GlacierText.body(19),
                    color = GlacierColors.Mist,
                )
            }
        }
        val cancelFocus = remember { FocusRequester() }
        val goFocus = remember { FocusRequester() }
        // Holding OK opened the sheet: its repeats and its release must not press a button, and the
        // focus starts on Cancel, the harmless one.
        Column(
            Modifier.ignoreHeldOk(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (goes) {
                // The episode trail: the card's season and show, over the buttons; Down goes back to Cancel.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.focusProperties { down = cancelFocus },
                ) {
                    onGoSeason?.let {
                        PillButton(
                            goToSeasonLabel(goSeasonNumber),
                            onClick = it,
                            modifier = Modifier
                                .testTag(NixieCardMenuTags.GO_SEASON)
                                .focusRequester(goFocus)
                                .says(MenuLine.None) { said = it },
                        )
                    }
                    onGoShow?.let {
                        PillButton(
                            stringResource(R.string.nixie_go_to_show),
                            onClick = it,
                            modifier = Modifier
                                .testTag(NixieCardMenuTags.GO_SHOW)
                                .then(if (onGoSeason == null) Modifier.focusRequester(goFocus) else Modifier)
                                .says(MenuLine.None) { said = it },
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = if (goes) Modifier.focusProperties { up = goFocus } else Modifier,
            ) {
                PillButton(
                    stringResource(R.string.action_cancel),
                    onClick = onCancel,
                    modifier = Modifier.focusRequester(cancelFocus).says(MenuLine.None) { said = it },
                )
                // TV 1.4.2: no button of the menu is filled in the accent at rest. Remove was (and Details where there is
                // no Remove), so with the focus on Cancel two buttons were orange and the one that takes something
                // away looked like the one to press. The focus is the menu's only fill.
                if (onDetails != null) {
                    PillButton(
                        stringResource(R.string.nixie_card_details),
                        onClick = onDetails,
                        modifier = Modifier.says(MenuLine.None) { said = it },
                    )
                }
                if (removable) {
                    // "Remove", as the menu's line explains: "Remove from Continue watching" did not fit the sheet
                    // beside Cancel and Details and was cut to "Remov…" (emulator, 1.1.1).
                    PillButton(
                        stringResource(R.string.nixie_cw_remove),
                        onClick = onRemove,
                        modifier = Modifier.says(MenuLine.Remove) { said = it },
                    )
                }
                if (onDetails != null && hideable) {
                    // TV 1.2 (B8): "Hide show", as the menu's line explains.
                    PillButton(
                        stringResource(R.string.nixie_hide_show),
                        onClick = onHide,
                        modifier = Modifier.says(MenuLine.Hide) { said = it },
                    )
                }
            }
        }
        // TV 1.4.2: one line under the buttons, for the button the focus is on. Two paragraphs stood over the buttons at
        // all times; now Remove and Hide show each say what they do when the focus reaches them, before a press. The
        // line's room is kept, so the buttons do not move as the focus does.
        if (onDetails != null && (removable || hideable)) {
            Text(
                when (said) {
                    MenuLine.Remove -> stringResource(R.string.nixie_cw_menu_body)
                    MenuLine.Hide -> stringResource(R.string.nixie_hide_menu_body, title)
                    MenuLine.None -> ""
                },
                style = GlacierText.body(19),
                color = GlacierColors.Mist,
                textAlign = TextAlign.Center,
                minLines = MENU_LINES,
                modifier = Modifier.testTag(NIXIE_CARD_MENU_LINE_TAG),
            )
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { cancelFocus.requestFocus() }
        }
    }
}

/**
 * A row whose titles changed (an Undo card running out, a live update, back from the player) keeps the
 * focus on the same title while it is there, else on its neighbour, the next one or else the one before.
 * The row is never scrolled back: the focus, kept or moved, brings its card into view. [keys] are the
 * row's focus keys in order; [lastFocus] is the key the screen restores on its way back. TV 1.2 (rows): a row left with
 * no card hands the focus to [elsewhere]'s (another row's), not to the top bar.
 */
@Composable
fun NixieKeepRowFocus(
    keys: List<String>?,
    inRow: Boolean,
    lastFocus: () -> String?,
    setLastFocus: (String?) -> Unit,
    requester: (String) -> FocusRequester?,
    elsewhere: () -> String? = { null },
) {
    var before by rememberSaveable { mutableStateOf<String?>(null) }
    // Where the focus was as the titles changed: a card that goes takes the focus with it, somewhere.
    val hadFocus = remember(keys) { inRow }
    val focusedThen = remember(keys) { lastFocus() }
    LaunchedEffect(keys) {
        val after = keys ?: return@LaunchedEffect
        val was = before?.split(KEY_SEPARATOR)
        before = after.joinToString(KEY_SEPARATOR)
        val last = focusedThen?.takeIf { was != null && was != after && it in was } ?: return@LaunchedEffect
        val target = focusAfterChange(was.orEmpty(), after, last) ?: elsewhere()
        setLastFocus(target)
        val moved = target != null && target != last
        if (moved && (inRow || hadFocus)) {
            // tv-home-two-rows: the card that went took the focus along, and the rows' column may hand it to its first
            // card a frame later (its restorer finds the card gone); asked again until the neighbour has it.
            repeat(KEEP_FRAMES) {
                withFrameNanos { }
                if (lastFocus() == target && it > 0) return@LaunchedEffect
                target?.let(requester)?.let { runCatching { it.requestFocus() } }
            }
        }
    }
}

/** How many frames [NixieKeepRowFocus] asks for the neighbour's focus at most. */
internal const val KEEP_FRAMES = 4

/**
 * TV 1.1.1: a lazy row keeps its scroll by the first card it showed. When that card went while the next one had the
 * focus at the row's pivot (a show that moved on while the player was up), the focused card stayed where the scroll
 * left it, two thirds off the screen, as nothing moved the focus to bring it in. Once the row's [keys] changed and
 * [NixieKeepRowFocus] is done, a [focused] card of a row that [hasFocus] and is not wholly on the screen goes to the
 * row's start. Otherwise the row is not scrolled.
 */
@Composable
fun NixieFocusedCardInView(
    state: LazyListState,
    keys: List<Any>,
    focused: () -> String?,
    hasFocus: () -> Boolean,
) {
    val focusedNow by rememberUpdatedState(focused)
    val hasFocusNow by rememberUpdatedState(hasFocus)
    LaunchedEffect(keys) {
        repeat(KEEP_FRAMES + 2) { withFrameNanos { } }
        if (!hasFocusNow()) return@LaunchedEffect
        val id = focusedNow() ?: return@LaunchedEffect
        val index = keys.indexOfFirst { it.toString() == id }.takeIf { it >= 0 } ?: return@LaunchedEffect
        val info = state.layoutInfo
        val card = info.visibleItemsInfo.firstOrNull { it.key == keys[index] }
        val whole = card != null &&
            card.offset >= info.viewportStartOffset &&
            card.offset + card.size <= info.viewportEndOffset
        if (!whole) state.scrollToItem(index)
    }
}

/** Where the focus goes when a row's keys change from [before] to [after]: see [NixieKeepRowFocus]. */
fun focusAfterChange(
    before: List<String>,
    after: List<String>,
    focused: String,
): String? {
    if (focused in after) return focused
    val at = before.indexOf(focused)
    val next = before.drop(at + 1).firstOrNull { it in after }
    val previous = before.take(at.coerceAtLeast(0)).lastOrNull { it in after }
    return next ?: previous ?: after.firstOrNull()
}

internal const val KEY_SEPARATOR = "\n"

/** Home's own rows; each is kept by [NixieKeepRowFocus] through [NixieKeepRowsFocus]. */
enum class NixieRow { ContinueWatching, UpNext }

/** A card's focus key in [row]: what the screen remembers and restores. */
fun nixieRowKey(row: NixieRow, id: UUID): String = when (row) {
    NixieRow.ContinueWatching -> "continue-$id"
    NixieRow.UpNext -> "nixie-up-next-$id"
}

/**
 * Every Nixie row of [content] with its cards' focus keys, in order, and TV 1.2's See all card's last when the row
 * holds more; null before the content.
 */
fun nixieRows(content: HomeContent?): Map<NixieRow, List<String>?> = NixieRow.entries.associateWith { row ->
    val (items, id) = when (row) {
        NixieRow.ContinueWatching -> content?.continueWatching to NixieRowIds.CONTINUE
        NixieRow.UpNext -> content?.upNext to NixieRowIds.UP_NEXT
    }
    items?.map { nixieRowKey(row, it.id) }?.let { it + nixieSeeAllKeys(content, id) }
}

/** Which of Home's own rows has the focus, as the rows report it. */
class NixieRowsFocus {
    private val focused = mutableStateMapOf<NixieRow, Boolean>()
    private val extras = mutableStateMapOf<String, Boolean>()

    fun report(row: NixieRow, hasFocus: Boolean) {
        focused[row] = hasFocus
    }

    fun has(row: NixieRow): Boolean = focused[row] == true

    /** TV 1.2 (rows): the watchlist's row or a holiday's ([NixieRowIds]) has the focus, or not. */
    fun report(row: String, hasFocus: Boolean) {
        extras[row] = hasFocus
    }

    /** TV 1.2 (rows): whether the watchlist's row or a holiday's ([NixieRowIds]) has the focus. */
    fun hasRow(row: String): Boolean = extras[row] == true

    /** TV 1.5.0: whether any row past Up next has the focus. */
    fun inExtraRow(): Boolean = extras.values.any { it }
}

/**
 * [NixieKeepRowFocus] for every Nixie row of [content]: a card that goes, in any of them, hands the focus to its
 * neighbour, never to the top bar; a row left with no card hands it to the next row's first card, else the one
 * before's. [inRow] says whether a row has the focus; TV 1.2 (rows): the watchlist's and the holidays' rows are kept
 * too ([nixieExtraRows]), [inExtraRow] saying whether one has the focus.
 */
@Composable
fun NixieKeepRowsFocus(
    content: HomeContent?,
    inRow: (NixieRow) -> Boolean,
    lastFocus: () -> String?,
    setLastFocus: (String?) -> Unit,
    requester: (String) -> FocusRequester?,
    inExtraRow: (String) -> Boolean = { false },
) {
    val rows = nixieRows(content)
    // TV 1.5: the For you rows shown so far, also while another page is on top: one that goes hands its focus on
    var forYou by rememberSaveable { mutableStateOf("") }
    val before = forYou.split(KEY_SEPARATOR).filter { it.isNotEmpty() }
    val extras = nixieExtraRows(content, before)
    SideEffect { forYou = extras.keys.filter(NixieRowIds::isForYou).joinToString(KEY_SEPARATOR) }
    // every row's keys in the page's order: where the focus goes when its own row has no card left
    val order = rows.values.toList() + extras.values.toList()
    rows.entries.forEachIndexed { index, (row, keys) ->
        val elsewhere = { focusOnRowGone(order, index) }
        key(row) { NixieKeepRowFocus(keys, inRow(row), lastFocus, setLastFocus, requester, elsewhere) }
    }
    extras.entries.forEachIndexed { at, (row, keys) ->
        val elsewhere = { focusOnRowGone(order, rows.size + at) }
        key(row) { NixieKeepRowFocus(keys, inExtraRow(row), lastFocus, setLastFocus, requester, elsewhere) }
    }
}

/** Where the focus goes when Home's row [index] of [rows] (focus keys, the page's order) has no card left. */
fun focusOnRowGone(rows: List<List<String>?>, index: Int): String? =
    rows.drop(index + 1).firstNotNullOfOrNull { it?.firstOrNull() }
        ?: rows.take(index).asReversed().firstNotNullOfOrNull { it?.firstOrNull() }
