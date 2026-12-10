package io.github.glacier_jellyfin.androidtv.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.settings.NavigationSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.arranged
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.LocalAccent
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillShape
import io.github.glacier_jellyfin.androidtv.core.designsystem.focusScale
import io.github.glacier_jellyfin.androidtv.core.designsystem.rememberEdgeSpec
import io.github.glacier_jellyfin.androidtv.library.navTitle
import io.github.glacier_jellyfin.androidtv.music.LocalNowPlaying
import io.github.glacier_jellyfin.androidtv.music.MINI_PLAYER_TOP
import io.github.glacier_jellyfin.androidtv.music.MiniPlayer
import io.github.glacier_jellyfin.androidtv.ui.PageEdge
import io.github.glacier_jellyfin.androidtv.ui.TOAST_WIDTH
import io.github.mbustos27.nixie.tv.designsystem.NavEntryLook
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.nixieShadow
import io.github.mbustos27.nixie.tv.home.isOwnStarredPage
import io.github.mbustos27.nixie.tv.home.nixieTopBar

/** The library kinds the server has (HomeRepository.kinds): one navigation entry each. */
val LocalLibraryKinds = staticCompositionLocalOf { listOf(LibraryKind.Movies, LibraryKind.Shows, LibraryKind.Music) }

/** The server offers Live TV (HomeRepository.liveTv): the navigation gets its entry. */
val LocalLiveTv = staticCompositionLocalOf { false }

/** The entries between search and settings as Settings › Appearance arranges them; null before they are known. */
val LocalNavTargets = staticCompositionLocalOf<List<NavTarget>?> { null }

/** A newer app version is known (UpdateManager): the settings gear carries a dot. */
val LocalUpdatePending = staticCompositionLocalOf { false }

/** The signed-in profile's picture; the avatar shows the initial without one. */
val LocalProfileImage = staticCompositionLocalOf<String?> { null }

sealed interface NavTarget {
    data object Search : NavTarget
    data object Home : NavTarget

    // Nixie: [libraryId] and [name] for a starred library's own entry (NixieTopBar); null for a kind's entry.
    data class Library(
        val kind: LibraryKind,
        val libraryId: String? = null,
        val name: String? = null,
    ) : NavTarget

    /** The channels of the server's Live TV. */
    data object LiveTv : NavTarget

    /** Everything marked with the heart. */
    data object Favorites : NavTarget

    // Nixie (tv-home-two-rows): every collection on the server (box sets), after the libraries.
    data object Collections : NavTarget

    // Nixie (tv-home-two-rows): every library's card, after Home.
    data object Libraries : NavTarget
    data object Settings : NavTarget
    data object Profile : NavTarget

    /** The full music player, opened from the [MiniPlayer]. */
    data object NowPlaying : NavTarget
}

/**
 * The floating navigation pill (design: "TOP NAV PILL"): search, home, one
 * entry per library kind the server has, favorites, settings and the profile avatar.
 * While music is loaded the [MiniPlayer] sits at the right edge of the same
 * row; Right from the avatar goes there.
 *
 * The pill leaves the top right corner free for a toast. When the entries need
 * more room, the ones between search and settings scroll; search, settings and
 * the avatar always stay in view.
 */
@OptIn(ExperimentalFoundationApi::class) // LocalBringIntoViewSpec
@Composable
fun TopNav(
    active: NavTarget,
    kinds: List<LibraryKind>,
    userName: String,
    onSelect: (NavTarget) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Where Down goes. The page scrolls underneath the pill, so its list starts
     * above it and focus search never finds it below; the page names its list.
     */
    down: FocusRequester? = null,
    /**
     * Back on the bar goes to the home screen. Off on the home screen itself and on a page
     * opened from another page, where Back goes back to that page.
     */
    backHome: Boolean = active != NavTarget.Home,
    /**
     * The page's handle on the bar: requestFocus() lands on the page's entry. Not on [modifier]: a request
     * on the outer node takes the first child (search) when nothing on the page had focus, as after a dialog.
     */
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    BackHandler(enabled = focused && backHome) { onSelect(NavTarget.Home) }
    val activeFocus = focusRequester ?: remember { FocusRequester() }
    val profileFocus = remember { FocusRequester() }
    val miniFocus = remember { FocusRequester() }
    val nowPlaying = LocalNowPlaying.current
    // Nixie: the starred libraries in place of the Movies and Shows entries (NixieTopBar).
    val middle = nixieTopBar(LocalNavTargets.current) ?: (
        // Nixie (tv-home-two-rows): Libraries after Home, Collections after the libraries.
        listOf(NavTarget.Home, NavTarget.Libraries) + kinds.map(NavTarget::Library) + NavTarget.Collections +
            NavTarget.Favorites
        )
    // The page's own entry may be switched off: entering from below lands on search then.
    val focusTarget = active.takeIf { it in middle || it == NavTarget.Settings } ?: NavTarget.Search
    val scroll = rememberScrollState()
    var activeBounds by remember { mutableStateOf<IntRange?>(null) }
    val inset = with(LocalDensity.current) { NAV_SCROLL_INSET.dp.roundToPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // Show the page's entry on arrival, even when it sits beyond the scrolled part.
    LaunchedEffect(activeBounds, scroll.viewportSize) {
        val bounds = activeBounds ?: return@LaunchedEffect
        val viewport = scroll.viewportSize.takeIf { it > 0 } ?: return@LaunchedEffect
        if (bounds.first < scroll.value || bounds.last > scroll.value + viewport) {
            scroll.scrollTo((bounds.first + bounds.last) / 2 - viewport / 2)
        }
    }

    @Composable
    fun Entry(target: NavTarget, modifier: Modifier = Modifier) = NavItem(
        target = target,
        active = target == active,
        userName = userName,
        // Nixie: a starred library's entry on its own page does nothing, as Glacier's current tab (NixieTopBar).
        onClick = { if (!isOwnStarredPage(target, active)) onSelect(target) },
        down = down,
        // Right from the avatar goes to the mini player, or nowhere: not down to the page (the A–Z rail).
        end = if (target == NavTarget.Profile) (if (nowPlaying != null) miniFocus else FocusRequester.Cancel) else null,
        modifier = modifier.then(
            when (target) {
                focusTarget -> Modifier.focusRequester(activeFocus)
                NavTarget.Profile -> Modifier.focusRequester(profileFocus)
                else -> Modifier
            },
        ),
    )

    // The pill sits in the middle while there is room. With many entries it moves towards the start, away
    // from the toast corner and the mini player, but not past the page edge; beyond that its middle scrolls.
    Layout(
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus },
        content = {
            Row(
                modifier = Modifier
                    // Entering from below lands on the active entry, not the geometrically nearest one.
                    .focusProperties { onEnter = { activeFocus.requestFocus() } }
                    .focusGroup()
                    // Nixie: a theme's own bar (Drive-in: a marquee) in place of Glacier's floating pill.
                    .then(
                        NixieTheme.slots.topBarChrome?.let { Modifier.it() } ?: Modifier
                            .nixieShadow {
                                dropShadow(
                                    PillShape,
                                    Shadow(
                                        radius = 40.dp,
                                        spread = (-14).dp,
                                        color = Color.Black.copy(alpha = 0.55f),
                                        offset = DpOffset(0.dp, 18.dp),
                                    ),
                                )
                            }
                            .clip(PillShape)
                            .background(GlacierColors.Deep.copy(alpha = 0.72f))
                            .background(GlacierColors.GlassFill2)
                            .border(1.dp, GlacierColors.GlassBorder2, PillShape),
                    )
                    // The middle adds the rest vertically, so its fade leaves room for the focus scale.
                    .padding(horizontal = 7.dp, vertical = (7 - NAV_SCROLL_INSET).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Entry(NavTarget.Search)
                CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(NAV_FADE)) {
                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .edgeFade(scroll, NAV_FADE.dp)
                            .padding(vertical = NAV_SCROLL_INSET.dp)
                            .horizontalScroll(scroll)
                            // Also the spacing to search and settings, which the pill row leaves out.
                            .padding(horizontal = NAV_SCROLL_INSET.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        middle.forEach { target ->
                            Entry(
                                target,
                                if (target == active) {
                                    // Relative to the row's padded content; add the padding for scroll offsets. The scroll
                                    // counts from the start edge, the right one in a right-to-left layout.
                                    Modifier.onPlaced {
                                        val left = it.positionInParent().x.toInt()
                                        val start = if (rtl) {
                                            (it.parentLayoutCoordinates?.size?.width ?: 0) - left -
                                                it.size.width
                                        } else {
                                            left
                                        }
                                        activeBounds = (start + inset).let { x -> x..x + it.size.width }
                                    }
                                } else {
                                    Modifier
                                },
                            )
                        }
                    }
                }
                Entry(NavTarget.Settings)
                Spacer(Modifier.width(6.dp))
                Entry(NavTarget.Profile)
            }
            if (nowPlaying != null) {
                MiniPlayer(
                    nowPlaying = nowPlaying,
                    onClick = { onSelect(NavTarget.NowPlaying) },
                    modifier = Modifier
                        .focusRequester(miniFocus)
                        .focusProperties {
                            start = profileFocus
                            if (down != null) this.down = down
                        },
                )
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val edge = PageEdge.dp.roundToPx()
        val gap = NAV_MINI_GAP.dp.roundToPx()
        // Where the toast shows, which moves below the mini player meanwhile.
        val miniEnd = width - MINI_PLAYER_END.dp.roundToPx()
        val toast = TOAST_WIDTH.dp.roundToPx()
        val pill = measurables[0].measure(loose.copy(maxWidth = (miniEnd - toast - gap - edge).coerceAtLeast(0)))
        val mini = measurables.getOrNull(1)
            ?.measure(loose.copy(maxWidth = (miniEnd - edge - pill.width - gap).coerceAtLeast(0)))
        val centred = (width - pill.width) / 2
        val corner = maxOf(toast, mini?.width ?: 0)
        val pillX = minOf(centred, miniEnd - corner - gap - pill.width).coerceAtLeast(edge)
        layout(width, maxOf(pill.height, mini?.height ?: 0)) {
            // Relative, so in a right-to-left layout the toast corner and the mini player are on the left.
            pill.placeRelative(pillX, 0)
            mini?.placeRelative(miniEnd - mini.width, 0)
        }
    }
}

/**
 * Back on the views of a page (a library's tabs, Live TV's chips, the folder toolbar): straight home, like
 * Back on the bar itself. Pages without views (search, favorites, settings) go up to the bar first. [backHome] is off on a page opened from another page; Back goes up to the bar there, and
 * from the bar back to that page. [handled] first lets the page take Back for itself, such as a folder up.
 */
@Composable
fun BackFromTop(
    enabled: Boolean,
    backHome: Boolean,
    navFocus: FocusRequester,
    onSelect: (NavTarget) -> Unit,
    handled: () -> Boolean = { false },
) {
    BackHandler(enabled = enabled) {
        if (handled()) return@BackHandler
        if (backHome) onSelect(NavTarget.Home) else runCatching { navFocus.requestFocus() }
    }
}

/** Space between the navigation pill and the mini player or toast when they come close. */
private const val NAV_MINI_GAP = 24

/** Room around the scrolling entries for their focus scale; also their spacing to search and settings. */
private const val NAV_SCROLL_INSET = 6

/** How far the scrolling entries fade out at an edge with more behind it; a focused entry stays clear of it. */
private const val NAV_FADE = 40

/** Fades the content out at the start and end edge while [scroll] has more to show there. */
private fun Modifier.edgeFade(scroll: ScrollState, width: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = width.toPx().coerceAtMost(size.width / 2)
        // The scroll counts from the start edge, which is the right one in a right-to-left layout.
        val ltr = layoutDirection == LayoutDirection.Ltr
        if (scroll.value > 0) fadeEdge(fade, left = ltr)
        if (scroll.value < scroll.maxValue) fadeEdge(fade, left = !ltr)
    }

private fun DrawScope.fadeEdge(fade: Float, left: Boolean) {
    if (left) {
        drawRect(
            Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = fade),
            size = Size(fade, size.height),
            blendMode = BlendMode.DstIn,
        )
    } else {
        drawRect(
            Brush.horizontalGradient(
                0f to Color.Black,
                1f to Color.Transparent,
                startX = size.width - fade,
                endX = size.width,
            ),
            topLeft = Offset(size.width - fade, 0f),
            size = Size(fade, size.height),
            blendMode = BlendMode.DstIn,
        )
    }
}

/** The mini player's distance from the right edge of the screen: the same as from the top. */
const val MINI_PLAYER_END = MINI_PLAYER_TOP

@Composable
private fun NavItem(
    target: NavTarget,
    active: Boolean,
    userName: String,
    onClick: () -> Unit,
    down: FocusRequester?,
    end: FocusRequester?,
    modifier: Modifier,
) {
    val accent = LocalAccent.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val profileLabel = stringResource(R.string.nav_profile)
    val iconOnly = target is NavTarget.Search || target is NavTarget.Settings || target is NavTarget.Profile
    val background = when {
        focused -> accent.main
        active -> accent.main.copy(alpha = 0.18f)
        else -> Color.Transparent
    }
    // Nixie: black or white on an accent picked in Settings (GlacierColors.OnAccent).
    val foreground = when {
        focused -> GlacierColors.OnAccent
        active -> GlacierColors.Ice
        else -> GlacierColors.Mist
    }
    val border = when {
        focused -> accent.main
        active -> accent.main.copy(alpha = 0.45f)
        else -> Color.Transparent
    }
    // Nixie: a theme's own entry colours, and an underline for the page you are on instead of a tinted pill.
    val look = NixieTheme.slots.topBarEntry?.invoke(focused, active)
        ?: NavEntryLook(background, foreground, border)
    Box(
        modifier = modifier
            .focusScale(focused)
            .height(54.dp)
            .defaultMinSize(minWidth = 54.dp)
            .clip(PillShape)
            .background(look.background)
            .border(2.dp, look.border, PillShape)
            .drawBehind {
                if (look.underline.isSpecified) {
                    val h = 3.dp.toPx()
                    val inset = 14.dp.toPx()
                    drawRect(
                        look.underline,
                        Offset(inset, size.height - h - 5.dp.toPx()),
                        Size(size.width - 2 * inset, h),
                    )
                }
            }
            .focusProperties {
                if (down != null) this.down = down
                if (end != null) this.end = end
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = if (iconOnly) 15.dp else 26.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (target) {
            NavTarget.Search -> Icon(
                GlacierIcons.Search,
                stringResource(R.string.nav_search),
                tint = look.foreground,
                modifier = Modifier.size(22.dp),
            )

            NavTarget.Settings -> Box {
                Icon(
                    GlacierIcons.Settings,
                    stringResource(R.string.nav_settings),
                    tint = look.foreground,
                    modifier = Modifier.size(22.dp),
                )
                if (LocalUpdatePending.current) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-5).dp)
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(accent.main)
                            .border(2.dp, GlacierColors.Void, CircleShape),
                    )
                }
            }

            NavTarget.Profile -> Box(
                Modifier
                    .semantics { contentDescription = profileLabel }
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(accent.main, accent.deep))),
                contentAlignment = Alignment.Center,
            ) {
                val image = LocalProfileImage.current
                var imageLoaded by remember(image) { mutableStateOf(false) }
                if (!imageLoaded) {
                    Text(
                        userName.take(1).uppercase(),
                        style = GlacierText.display(16),
                        // Nixie: black or white on an accent picked in Settings (GlacierColors.OnAccent).
                        color = GlacierColors.OnAccent,
                    )
                }
                if (image != null) {
                    AsyncImage(
                        model = image,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        onSuccess = { imageLoaded = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            NavTarget.Home -> NavLabel(stringResource(R.string.nav_home), look.foreground)

            NavTarget.Favorites -> NavLabel(stringResource(R.string.nav_favorites), look.foreground)

            NavTarget.LiveTv -> NavLabel(stringResource(R.string.nav_live_tv), look.foreground)

            // Nixie (tv-home-two-rows)
            NavTarget.Collections -> NavLabel(stringResource(R.string.scope_collections), look.foreground)

            NavTarget.Libraries -> NavLabel(stringResource(R.string.nixie_nav_libraries), look.foreground)

            // Nixie: a starred library goes by its name.
            is NavTarget.Library -> NavLabel(target.name ?: stringResource(target.kind.navTitle), look.foreground)

            NavTarget.NowPlaying -> Unit
        }
    }
}

@Composable
private fun NavLabel(text: String, color: Color) {
    Text(text, style = GlacierText.body(19, FontWeight.SemiBold), color = color)
}

/** Ids of the entries Settings › Appearance arranges, in their default order; Live TV only when the server has it. */

/** Music videos are a tab of music; they have their own entry only on a server without music. */
fun navEntryIds(kinds: List<LibraryKind>, liveTv: Boolean): List<String> = listOf(
    NAV_HOME,
    NAV_LIBRARIES, // Nixie (tv-home-two-rows): after Home
) + kinds.filterNot { it == LibraryKind.MusicVideos && LibraryKind.Music in kinds }.map { it.name } + listOfNotNull(
    NAV_COLLECTIONS, // Nixie (tv-home-two-rows): after the libraries
    NAV_LIVE_TV.takeIf { liveTv },
) + NAV_FAVORITES

// Nixie (tv-home-two-rows): NAV_COLLECTIONS and NAV_LIBRARIES, the Collections and Libraries entries.
fun navTargetOf(id: String): NavTarget? = when (id) {
    NAV_HOME -> NavTarget.Home
    NAV_FAVORITES -> NavTarget.Favorites
    NAV_LIVE_TV -> NavTarget.LiveTv
    NAV_COLLECTIONS -> NavTarget.Collections
    NAV_LIBRARIES -> NavTarget.Libraries
    else -> LibraryKind.entries.firstOrNull { it.name == id }?.let(NavTarget::Library)
}

/** The entries between search and settings, as [navigation] arranges them. */
fun navTargets(
    navigation: NavigationSettings,
    kinds: List<LibraryKind>,
    liveTv: Boolean,
): List<NavTarget> =
    navigation.entries.arranged(navEntryIds(kinds, liveTv)).filter { it.shown }.mapNotNull { navTargetOf(it.id) }

const val NAV_HOME = "Home"
const val NAV_FAVORITES = "Favorites"
const val NAV_LIVE_TV = "LiveTv"

// Nixie (tv-home-two-rows): never a library kind's name.
const val NAV_COLLECTIONS = "Collections"
const val NAV_LIBRARIES = "Libraries"
