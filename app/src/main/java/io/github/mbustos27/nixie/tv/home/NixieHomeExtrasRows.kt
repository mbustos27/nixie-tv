// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierCard
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierShapes
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.LocalAccent
import io.github.glacier_jellyfin.androidtv.core.designsystem.MarqueeText
import io.github.glacier_jellyfin.androidtv.core.designsystem.focusFrame
import io.github.glacier_jellyfin.androidtv.parental.LockBadge
import io.github.glacier_jellyfin.androidtv.parental.showsLock
import io.github.glacier_jellyfin.androidtv.ui.Artwork
import io.github.glacier_jellyfin.androidtv.ui.LocalCardSizes
import io.github.glacier_jellyfin.androidtv.ui.MediaRow
import io.github.glacier_jellyfin.androidtv.ui.yearText
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import io.github.mbustos27.nixie.tv.data.NixieHomeExtras
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.asAccentText

/*
 * TV 1.2 (rows): Home past Continue watching and Up next on a Silo profile (desktop 1.12's B6 and B7, desktop 1.13's
 * F5): the watchlist row, Nixie's holiday rows from Silo's Seasonal Picks, and See all at the end of every row that
 * holds more than Home shows. Home keeps its look: the rows' place at the foot of the page is as tall as Continue
 * watching and Up next, and the rows below them come up into it a row at a time as the focus goes down to them.
 */

/** A card's focus key in the watchlist row. */
private fun nixieWatchlistKey(item: MediaItem): String = "nixie-watchlist-${item.id}"

/** A card's focus key in For you row [row] (its id). */
private fun nixieForYouKey(row: String, item: MediaItem): String = "nixie-$row-${item.id}"

/** A card's focus key in [holiday]'s row (a title may be in two holidays' rows). */
private fun nixieSeasonalKey(holiday: NixieHoliday, item: MediaItem): String =
    "nixie-seasonal-${holiday.key}-${item.id}"

/** The focus key of row [row]'s See all card ([NixieRowIds]). */
fun nixieSeeAllKey(row: String): String = NixieExtrasTags.SEE_ALL + row

/** Row [row]'s See all card's focus key when [content] says it holds more (none otherwise), for NixieKeepRowsFocus. */
internal fun nixieSeeAllKeys(content: HomeContent?, row: String): List<String> =
    listOfNotNull(nixieSeeAllKey(row).takeIf { content != null && row in content.nixieExtras.more })

/**
 * TV 1.2 (rows): every row Home can show past Up next (the watchlist's, then each holiday's in Nixie's order), by
 * NixieRowIds, with its cards' focus keys in order and See all's last; none for a row not shown, null before the
 * content. Every holiday has its entry the whole year, so a row that goes is still there to hand its focus on; TV 1.5:
 * so do the For you rows Home showed before ([forYouBefore], their ids in order), each in its old place.
 */
fun nixieExtraRows(content: HomeContent?, forYouBefore: List<String> = emptyList()): Map<String, List<String>?> {
    val extras = content?.nixieExtras

    // a row with no card is not shown, nor is its See all
    fun keys(row: String, cards: List<String>): List<String> =
        if (cards.isEmpty()) emptyList() else cards + nixieSeeAllKeys(content, row)

    val rows = LinkedHashMap<String, List<String>?>()
    rows[NixieRowIds.WATCHLIST] = extras?.let { keys(NixieRowIds.WATCHLIST, it.watchlist.map(::nixieWatchlistKey)) }
    val forYou = extras?.forYouRows().orEmpty().toMap()
    NixieRowIds.withGone(forYouBefore, forYou.keys.toList()).forEach { id ->
        rows[id] = extras?.let { keys(id, forYou[id]?.items.orEmpty().map { nixieForYouKey(id, it) }) }
    }
    NixieHoliday.entries.forEach { holiday ->
        val id = NixieRowIds.seasonal(holiday)
        rows[id] = extras?.let { e ->
            val row = e.seasonal.firstOrNull { it.holiday == holiday }
            keys(id, row?.items.orEmpty().map { nixieSeasonalKey(holiday, it) })
        }
    }
    return rows
}

/** The test tags of the rows past the first two. */
object NixieExtrasTags {
    const val WATCHLIST = "nixie-home-watchlist"
    const val SEE_ALL = "nixie-see-all-"

    fun forYou(slot: Int) = "nixie-home-foryou-$slot"

    fun seasonal(holiday: NixieHoliday) = "nixie-home-seasonal-${holiday.key}"
}

/** Whether Home has a card to focus: in Continue watching, Up next, the watchlist or a seasonal row. */
fun nixieHasCards(content: HomeContent?): Boolean = content != null && (
    content.continueWatching.isNotEmpty() || content.upNext.isNotEmpty() || content.nixieExtras.hasCards()
    )

/** The extras' titles, in their rows' order. */
fun NixieHomeExtras.items(): List<MediaItem> = watchlist + forYou.flatMap { it.items } + seasonal.flatMap { it.items }

private fun NixieHomeExtras.hasCards() =
    watchlist.isNotEmpty() || forYou.any { it.items.isNotEmpty() } || seasonal.any { it.items.isNotEmpty() }

/** A holiday row's title. */
@StringRes
fun NixieHoliday.title(): Int = when (this) {
    NixieHoliday.Thanksgiving -> R.string.nixie_home_thanksgiving
    NixieHoliday.Christmas -> R.string.nixie_home_christmas
    NixieHoliday.Halloween -> R.string.nixie_home_halloween
}

/** The title of Home's row [row] ([NixieRowIds]), as Home and See all name it; null for no such row. */
@StringRes
fun nixieRowTitle(row: String): Int? = when (row) {
    NixieRowIds.CONTINUE -> R.string.home_continue_watching
    NixieRowIds.UP_NEXT -> R.string.nixie_home_up_next
    NixieRowIds.WATCHLIST -> R.string.nixie_home_watchlist
    else -> NixieRowIds.holidayOf(row)?.title()
}

/**
 * The watchlist row, then each seasonal row, after Up next (from [firstIndex] on the page, for a theme's numbered
 * headers and [view]'s place). OK on a card opens its page ([onOpen]); a row holding more ends with See all
 * ([onSeeAll]). Each row tells [rowsFocus] whether it has the focus (NixieKeepRowsFocus).
 */
@Composable
fun NixieExtraRows(
    extras: NixieHomeExtras,
    view: NixieRowsView,
    onOpen: (MediaItem) -> Unit,
    onSeeAll: (String) -> Unit,
    cardModifier: (MediaItem, String) -> Modifier,
    seeAllModifier: (String) -> Modifier,
    firstIndex: Int = 2,
    rowsFocus: NixieRowsFocus? = null,
) {
    var index = firstIndex
    if (extras.watchlist.isNotEmpty()) {
        val at = index++
        key(NixieRowIds.WATCHLIST) {
            NixieExtraRow(
                title = stringResource(R.string.nixie_home_watchlist),
                row = NixieRowIds.WATCHLIST,
                items = extras.watchlist,
                extras = extras,
                index = at,
                modifier = Modifier
                    .testTag(NixieExtrasTags.WATCHLIST)
                    .nixieRowAt(view, at)
                    .onFocusChanged { rowsFocus?.report(NixieRowIds.WATCHLIST, it.hasFocus) },
                view = view,
                onOpen = onOpen,
                onSeeAll = onSeeAll,
                cardModifier = { cardModifier(it, nixieWatchlistKey(it)) },
                seeAllModifier = seeAllModifier,
            )
        }
    }
    // TV 1.5 (For you): Silo's taste rows, each with Silo's own words as its title
    extras.forYouRows().forEachIndexed { slot, (id, row) ->
        val at = index++
        key(id) {
            NixieExtraRow(
                title = row.label,
                row = id,
                items = row.items,
                extras = extras,
                index = at,
                modifier = Modifier
                    .testTag(NixieExtrasTags.forYou(slot))
                    .nixieRowAt(view, at)
                    .onFocusChanged { rowsFocus?.report(id, it.hasFocus) },
                view = view,
                onOpen = onOpen,
                onSeeAll = onSeeAll,
                cardModifier = { cardModifier(it, nixieForYouKey(id, it)) },
                seeAllModifier = seeAllModifier,
            )
        }
    }
    extras.seasonal.filter { it.items.isNotEmpty() }.forEach { row ->
        val at = index++
        val id = NixieRowIds.seasonal(row.holiday)
        key(id) {
            NixieExtraRow(
                title = stringResource(row.holiday.title()),
                row = id,
                items = row.items,
                extras = extras,
                index = at,
                modifier = Modifier
                    .testTag(NixieExtrasTags.seasonal(row.holiday))
                    .nixieRowAt(view, at)
                    .onFocusChanged { rowsFocus?.report(id, it.hasFocus) },
                view = view,
                onOpen = onOpen,
                onSeeAll = onSeeAll,
                cardModifier = { cardModifier(it, nixieSeasonalKey(row.holiday, it)) },
                seeAllModifier = seeAllModifier,
            )
        }
    }
}

@Composable
private fun NixieExtraRow(
    title: String,
    row: String,
    items: List<MediaItem>,
    extras: NixieHomeExtras,
    index: Int,
    modifier: Modifier,
    view: NixieRowsView,
    onOpen: (MediaItem) -> Unit,
    onSeeAll: (String) -> Unit,
    cardModifier: (MediaItem) -> Modifier,
    seeAllModifier: (String) -> Modifier,
) {
    // Back and the top bar's Home bring the row back to its first card, as Continue watching's and Up next's
    val state = rememberLazyListState()
    DisposableEffect(row, state) {
        view.register(row, state)
        onDispose { view.register(row, null) }
    }
    // TV 1.5: a focused card that a change in the row left partly off the screen comes back in, as in the first two rows
    var focused by remember { mutableStateOf<String?>(null) }
    var hasFocus by remember { mutableStateOf(false) }
    NixieFocusedCardInView(state, items.map { it.id }, { focused }, { hasFocus })
    val focusable = { card: Modifier, id: String -> card.onFocusChanged { if (it.isFocused) focused = id } }
    MediaRow(
        title = title,
        index = index,
        state = state,
        modifier = modifier.onFocusChanged { hasFocus = it.hasFocus },
    ) {
        items(items, key = { it.id }) { item ->
            val card = focusable(cardModifier(item), item.id.toString())
            NixieTitleCard(item, onClick = { onOpen(item) }, modifier = card)
        }
        seeAll(row, extras.more) {
            NixieSeeAllCard(onClick = { onSeeAll(it) }, modifier = focusable(seeAllModifier(it), it))
        }
    }
}

/** Row [row]'s See all card ([card], given the row), last in it, when [more] names it (it holds more than shown). */
fun LazyListScope.seeAll(
    row: String,
    more: Set<String>,
    card: @Composable (String) -> Unit,
) {
    if (row in more) item(key = NixieExtrasTags.SEE_ALL) { card(row) }
}

/**
 * A title in the watchlist or a seasonal row: its 16:9 picture as Home's cards have it (a theme's still card where it
 * draws one), its name and year. OK opens its page, so there is no Play mark.
 */
@Composable
fun NixieTitleCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = LocalAccent.current.main
    val shape = RoundedCornerShape(GlacierShapes.RadiusMd)
    val sizes = LocalCardSizes.current
    val title = if (item.kind == ItemKind.Episode) item.parentTitle ?: item.title else item.title
    val line = yearText(item).orEmpty()
    val picture = item.thumbUrl ?: item.backdropUrl ?: item.posterUrl
    val still = NixieTheme.slots.stillCard
    GlacierCard(onClick = onClick, modifier = modifier.width(sizes.continueWidth.dp)) { focused ->
        Box(
            Modifier
                .size(sizes.continueWidth.dp, sizes.continueHeight.dp)
                .focusFrame(focused, shape)
                .clip(shape),
        ) {
            if (still != null) {
                still(picture, title, line, null, focused) { url, artModifier -> Artwork(url, artModifier) }
            } else {
                Artwork(picture, Modifier.fillMaxSize())
            }
            if (item.showsLock()) LockBadge(Modifier.align(Alignment.TopStart))
        }
        // A theme that draws the words on the still has no caption under it (as ContinueCard).
        if (still == null) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MarqueeText(
                    title,
                    style = GlacierText.body(19, FontWeight.SemiBold),
                    color = if (focused) accent.asAccentText() else GlacierColors.Ice,
                    active = focused,
                )
                Text(
                    line,
                    style = GlacierText.body(16),
                    color = GlacierColors.Mist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The card at the end of a row that holds more than Home shows: "See all" opens the row's own page. */
@Composable
fun NixieSeeAllCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val sizes = LocalCardSizes.current
    val shape = RoundedCornerShape(GlacierShapes.RadiusMd)
    val accent = LocalAccent.current.main
    GlacierCard(onClick = onClick, modifier = modifier.width(sizes.continueWidth.dp)) { focused ->
        Box(
            Modifier
                .size(sizes.continueWidth.dp, sizes.continueHeight.dp)
                .focusFrame(focused, shape)
                .clip(shape)
                .background(if (focused) accent else GlacierColors.GlassFill2),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.nixie_home_see_all),
                    style = GlacierText.body(22, FontWeight.SemiBold),
                    color = if (focused) GlacierColors.OnAccent else GlacierColors.Ice,
                )
                Icon(
                    GlacierIcons.ChevronRight,
                    contentDescription = null,
                    tint = if (focused) GlacierColors.OnAccent else GlacierColors.Ice,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        // As tall as the cards beside it (their caption's two lines), so the row keeps its line.
        if (NixieTheme.slots.stillCard == null) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("", style = GlacierText.body(19, FontWeight.SemiBold), maxLines = 1)
                Text("", style = GlacierText.body(16), maxLines = 1)
            }
        }
    }
}
