package io.github.glacier_jellyfin.androidtv.player

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.OverlayCard
import io.github.glacier_jellyfin.androidtv.core.designsystem.SpinningDiamond
import io.github.glacier_jellyfin.androidtv.core.designsystem.blockKeysWhile
import io.github.glacier_jellyfin.androidtv.core.designsystem.ignoreHeldOk
import io.github.glacier_jellyfin.androidtv.detail.TrackKind
import io.github.glacier_jellyfin.androidtv.ui.Artwork
import io.github.glacier_jellyfin.androidtv.ui.CollectEvents
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.play.BackOverPrompt
import io.github.mbustos27.nixie.tv.play.NixieSkipRow
import io.github.mbustos27.nixie.tv.play.PlayKeys
import io.github.mbustos27.nixie.tv.play.ScrubPromptLift
import io.github.mbustos27.nixie.tv.play.SkipHideFocus
import io.github.mbustos27.nixie.tv.play.StillWatchingCard
import io.github.mbustos27.nixie.tv.play.backOverPrompt
import kotlinx.coroutines.delay

/** OSD hides after this long without input while playing (agreed: 3 s). */
private const val OSD_TIMEOUT_MS = 3_000L

/** Scrubbing on the timeline only moves the preview; the jump happens after this pause (design: 1.2 s). */
private const val SCRUB_COMMIT_MS = 1_200L

/** How long the skip button takes to fade away over the bare picture. */
private const val SKIP_FADE_MS = 1_000

/** Room around the skip button inside its fading layer: the focus scale-up and ring at the sides, the drop shadow below. */
private val SKIP_LAYER_SIDE = 40.dp
private val SKIP_LAYER_BOTTOM = 64.dp

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(onBack: () -> Unit, viewModel: PlayerViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) { viewModel.finished.collect { onBack() } }
    CollectEvents(viewModel.events, onNavigate = {})
    BackHandler { viewModel.stop() }
    // Leaving the app (Home button) pauses; nobody is watching.
    // Nixie (TV-S8): and lets the player go (standby, the screensaver); it comes back paused where it was.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.pause()
        viewModel.nixieBackground()
    }
    MatchFrameRate(state.file?.video?.frameRate?.takeIf { it > 0 }, state.matchFrameRate)
    val view = LocalView.current
    // Only while playback is meant to run: a paused or failed screen lets the TV start its screensaver (OLED burn-in).
    val keepOn = state.playWhenReady && !state.failed
    DisposableEffect(view, keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    val rootFocus = remember { FocusRequester() }
    val seekFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val buttonFocus = remember { OsdButton.entries.associateWith { FocusRequester() } }
    val skipFocus = remember { FocusRequester() }
    val upNextFocus = remember { FocusRequester() }
    val overlayOpen = state.trackPanel != null || state.chaptersOpen || state.infoOpen || state.stillAsking
    // Back's release only counts when its press came here too, not to an overlay that closed on it.
    var backDown by remember { mutableStateOf(false) }
    val upNext = progress.upNext?.let { countdown -> state.next?.let { it to countdown } }

    /** Faded away over the bare picture; Up or the OSD brings it back. */
    var skipHidden by remember { mutableStateOf(false) }
    val skip = progress.skip?.takeUnless { skipHidden }

    // Nixie (TV 1.1.1): the Skip pill's X (NixieSkipRow); Back over the pill hides it like the X, the next Back leaves.
    val nixieSkip = remember { SkipHideFocus() }

    /** Shrunk to its countdown over the bare picture; Up or the OSD brings the card back. */
    var upNextCollapsed by remember { mutableStateOf(false) }
    var upNextWake by remember { mutableIntStateOf(0) }
    val promptsAllowed = !overlayOpen && !state.loading && !state.failed
    val countdownRunning = upNext?.second?.autoPlay == true && promptsAllowed && !state.stillAsking
    BackHandler(enabled = skip != null && promptsAllowed) { viewModel.nixieHideSkip() } // Nixie (TV 1.1.1)
    BackHandler(enabled = skip == null && countdownRunning) { viewModel.dismissUpNext() } // Nixie (TV 1.4)

    /** Skip button or "Up next" card on screen; with the OSD hidden, it holds the focus. The shrunk card does not. */
    val prompt = when {
        !promptsAllowed -> null
        upNext != null -> upNextFocus.takeUnless { upNextCollapsed }
        skip != null -> skipFocus
        else -> null
    }
    var promptFocused by remember { mutableStateOf(false) }
    var playFocused by remember { mutableStateOf(false) }
    val currentPrompt by rememberUpdatedState(prompt)
    var osdVisible by remember { mutableStateOf(true) }

    /** Which control gets focus when the OSD appears. */
    var osdTarget by remember { mutableStateOf(playFocus) }
    var interaction by remember { mutableIntStateOf(0) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    // Nixie (TV 1.4.1): the screen and the prompt in the app's own dp, for ScrubPromptLift.
    val density = LocalDensity.current
    var screenWidthDp by remember { mutableFloatStateOf(0f) }
    var promptWidthDp by remember { mutableFloatStateOf(0f) }
    val skipAlpha = remember { Animatable(1f) }
    var skipWake by remember { mutableIntStateOf(0) }

    fun showOsd(target: FocusRequester) {
        osdTarget = target
        osdVisible = true
        interaction++
    }

    /** Pausing focuses the timeline, ready to scrub; OK there plays on. */
    // Nixie (TV 1.2.0, desktop 1.12.4): the press's source for the log, and [play] for the Play and Pause keys (PlayKeys).
    fun togglePlay(source: PlayKeys.Source = PlayKeys.Source.Button, play: Boolean? = null) {
        val pausing = PlayKeys.pauses(state.playWhenReady, play) ?: return showOsd(
            if (state.playWhenReady) playFocus else seekFocus,
        )
        viewModel.nixiePlayPause(source, play)
        if (!pausing) return showOsd(playFocus)
        // Already showing, the OSD's focus effect does not run again.
        if (osdVisible) runCatching { seekFocus.requestFocus() }
        showOsd(seekFocus)
    }

    fun scrub(deltaMs: Long) {
        val duration = progress.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        scrubMs = ((scrubMs ?: progress.positionMs) + deltaMs).coerceIn(0, duration)
        interaction++
    }

    LaunchedEffect(scrubMs) {
        val target = scrubMs ?: return@LaunchedEffect
        delay(SCRUB_COMMIT_MS)
        viewModel.seekTo(target)
        scrubMs = null
    }
    // Nixie (TV-S8): back from the background the title waits paused, the controls up on the seek bar, as after a pause.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { if (viewModel.nixieForeground()) showOsd(seekFocus) }
    LaunchedEffect(osdVisible, interaction, state.playing, scrubMs, overlayOpen) {
        if (osdVisible && state.playing && scrubMs == null && !overlayOpen) {
            delay(OSD_TIMEOUT_MS)
            osdVisible = false
        }
    }
    // With the OSD hidden, the skip button fades away after the time set in Settings › Playback.
    // A new segment, the OSD or Up (skipWake) bring it back and start the wait again.
    LaunchedEffect(progress.skip, osdVisible, skipWake, state.skipHideMs) {
        skipHidden = false
        skipAlpha.animateTo(1f, tween(300))
        if (progress.skip == null || osdVisible || state.skipHideMs <= 0) return@LaunchedEffect
        delay(state.skipHideMs)
        skipAlpha.animateTo(0f, tween(SKIP_FADE_MS, easing = LinearEasing))
        skipHidden = true
    }
    // Likewise the "Up next" card shrinks to its countdown after its own time; the countdown keeps running.
    LaunchedEffect(upNext != null, osdVisible, upNextWake, state.upNextCollapseMs) {
        upNextCollapsed = false
        if (upNext == null || osdVisible || state.upNextCollapseMs <= 0) return@LaunchedEffect
        if (!upNext.second.autoPlay) return@LaunchedEffect // Nixie: a card without a countdown does not shrink to one
        delay(state.upNextCollapseMs)
        upNextCollapsed = true
    }
    // Closing an overlay returns focus to the button that opened it.
    var lastOverlay by remember { mutableStateOf<OsdButton?>(null) }
    LaunchedEffect(overlayOpen) {
        val button = lastOverlay ?: return@LaunchedEffect
        if (overlayOpen || !osdVisible) return@LaunchedEffect
        withFrameNanos { }
        runCatching { buttonFocus.getValue(button).requestFocus() }
        lastOverlay = null
    }
    // Showing the OSD focuses its target. Keyed here rather than inside the OSD: an OSD shown again while
    // still fading out keeps its composition, so an effect in there would not run and the root would keep focus.
    LaunchedEffect(osdVisible) {
        if (!osdVisible) return@LaunchedEffect
        withFrameNanos { }
        runCatching { osdTarget.requestFocus() }
    }
    // Hidden, a prompt or the root takes the keys.
    // Nixie (TV 1.4.1): not while "Still watching?" asks: its Continue holds the focus, and the root took it back a frame
    // later, so the first OK moved the focus onto Continue and answered nothing. The answer hands it back to the root.
    LaunchedEffect(osdVisible, prompt, state.stillAsking) {
        if (state.stillAsking) return@LaunchedEffect
        if (osdVisible) {
            // A prompt that went away while focused hands focus back to the OSD.
            if (prompt == null && promptFocused) {
                promptFocused = false
                withFrameNanos { }
                runCatching { playFocus.requestFocus() }
            }
            return@LaunchedEffect
        }
        if (prompt == null) promptFocused = false
        withFrameNanos { }
        runCatching { (prompt ?: rootFocus).requestFocus() }
    }
    // A prompt that appears while the OSD rests on the play button takes the focus, e.g. an intro at the start
    // or a recap right after skipping the intro. Runs after the effects above, which may focus the play button first.
    LaunchedEffect(prompt, skip) {
        if (prompt == null || !osdVisible) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        if (playFocused) runCatching { prompt.requestFocus() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { screenWidthDp = with(density) { it.width.toDp().value } }
            .background(Color.Black)
            .focusRequester(rootFocus)
            // Loading shows over a live OSD: nothing behind the loader may react to the remote.
            .blockKeysWhile(state.loading && !state.failed)
            // Nixie (TV 1.2.0, desktop 1.12.4): an OK still held from the page before (its Play) presses nothing here.
            .ignoreHeldOk()
            .onPreviewKeyEvent { event ->
                // Nixie (TV 1.2.0, desktop 1.12.4): one press is one pause or play (PlayKeys). A held key's repeats do
                // nothing anywhere in the player; the media keys work with a panel open too.
                val repeat = event.type == KeyEventType.KeyDown && PlayKeys.isRepeat(event.nativeKeyEvent.repeatCount)
                if (event.type == KeyEventType.KeyDown) viewModel.nixieStillInput() // Nixie (TV 1.4): "Still watching?"
                if (repeat && PlayKeys.isOk(event.key)) return@onPreviewKeyEvent true
                PlayKeys.mediaPress(event.key)?.let { press ->
                    if (event.type != KeyEventType.KeyDown || repeat) return@onPreviewKeyEvent true
                    interaction++
                    // With a panel open the controls stay as they are, so the panel keeps the focus.
                    if (overlayOpen) {
                        viewModel.nixiePlayPause(press.source, press.play)
                    } else {
                        togglePlay(press.source, press.play)
                    }
                    return@onPreviewKeyEvent true
                }
                // Nixie (TV 1.4.1): Back on "Still watching?" stops on the first press. With Continue focused (the card
                // keeps the focus now) an unhandled Back was spent on leaving the focus, and only the second one stopped.
                if (state.stillAsking && event.key == Key.Back) {
                    if (event.type == KeyEventType.KeyDown) {
                        backDown = true
                    } else if (event.type == KeyEventType.KeyUp && backDown) {
                        backDown = false
                        viewModel.stop()
                    }
                    return@onPreviewKeyEvent true
                }
                if (overlayOpen) return@onPreviewKeyEvent false
                // Compose turns an unhandled Back into "exit focus": with focus on an OSD control it would
                // first move focus to the root and only the second Back would stop. Stop on the first one.
                // Key up, like the system's back; newer Android also sends Back to the BackHandler.
                if (event.key == Key.Back) {
                    if (event.type == KeyEventType.KeyDown) {
                        backDown = true
                    } else if (event.type == KeyEventType.KeyUp && backDown) {
                        backDown = false
                        // Nixie (TV 1.1.1): over the Skip pill, Back hides it (as its X); the next Back leaves.
                        val skipShowing = skip != null && promptsAllowed
                        when (backOverPrompt(skipShowing, countdownRunning)) {
                            BackOverPrompt.HideSkip -> viewModel.nixieHideSkip()
                            BackOverPrompt.StopCountdown -> viewModel.dismissUpNext()
                            BackOverPrompt.Leave -> viewModel.stop()
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                interaction++
                when (event.key) {
                    Key.MediaRewind -> {
                        viewModel.seekBy(-state.seekBackMs)
                        true
                    }

                    Key.MediaFastForward -> {
                        viewModel.seekBy(state.seekForwardMs)
                        true
                    }

                    // With the OSD hidden, Left/Right scrub straight away by the seek steps, except between the card's buttons.
                    // Nixie (TV 1.1.1): between the Skip pill and its X first.
                    Key.DirectionLeft, Key.DirectionRight -> if (nixieSkip.move(event.key, skipFocus)) {
                        true
                    } else if (!osdVisible && !state.loading &&
                        prompt != upNextFocus
                    ) {
                        showOsd(seekFocus)
                        scrub(if (event.key == Key.DirectionLeft) -state.seekBackMs else state.seekForwardMs)
                        true
                    } else {
                        false
                    }

                    // OK presses a focused prompt; otherwise, with the OSD hidden, it pauses like a click on the picture.
                    Key.DirectionCenter, Key.Enter -> if (!osdVisible && prompt == null) {
                        togglePlay(PlayKeys.Source.Ok)
                        true
                    } else {
                        false
                    }

                    // Up first brings back a shrunk "Up next" card or a skip button that faded away; the OSD comes with the next press.
                    Key.DirectionUp, Key.DirectionDown -> if (!osdVisible) {
                        val up = event.key == Key.DirectionUp
                        when {
                            up && upNextCollapsed && upNext != null -> upNextWake++
                            up && skipHidden && progress.skip != null && prompt == null -> skipWake++
                            else -> showOsd(playFocus)
                        }
                        true
                    } else {
                        false
                    }

                    // Nixie (TV-S3): the menu key shows the controls (and keeps them up), as in the trailer player.
                    Key.Menu -> {
                        if (!osdVisible) showOsd(playFocus)
                        true
                    }

                    else -> false
                }
            }
            .focusable(),
    ) {
        state.playback?.let { playback ->
            val player = playback.player
            ContentFrame(player = player, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            val lift = when {
                state.chaptersOpen -> SubtitleLift.Chapters
                osdVisible -> SubtitleLift.Osd
                else -> SubtitleLift.None
            }
            PlayerSubtitles(playback, lift, state.subtitleStyle, modifier = Modifier.fillMaxSize())
        }

        if (state.loading || state.failed) {
            Artwork(state.details?.item?.backdropUrl, Modifier.fillMaxSize())
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.radialGradient(listOf(Color.Transparent, Color(0x99050910)), radius = 1400f)),
            )
        }

        // The chapter sheet takes the OSD's place at the bottom (design); it would show through otherwise.
        AnimatedVisibility(
            visible = osdVisible && !state.failed && !state.chaptersOpen,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            PlayerOsd(
                state = state,
                progress = progress,
                scrubMs = scrubMs,
                seekFocus = seekFocus,
                playFocus = playFocus,
                buttonFocus = buttonFocus,
                onPlayFocused = { playFocused = it },
                onOpen = { button ->
                    lastOverlay = button
                    when (button) {
                        OsdButton.Audio -> viewModel.openTracks(TrackKind.Audio)
                        OsdButton.Subtitles -> viewModel.openTracks(TrackKind.Subtitles)
                        OsdButton.Chapters -> viewModel.openChapters()
                        OsdButton.Info -> viewModel.openInfo()
                    }
                },
                onScrub = ::scrub,
                onCommitScrub = {
                    scrubMs?.let(viewModel::seekTo)
                    scrubMs = null
                },
                onTogglePlay = { togglePlay(PlayKeys.Source.Button) },
                onSeekBy = viewModel::seekBy,
                onPrevious = viewModel::playPrevious,
                onNext = viewModel::playNext,
                nixieOnSeekBarOk = { togglePlay(PlayKeys.Source.SeekBarOk) },
            )
        }

        // Above the OSD while it shows; lower down over the bare picture.
        // Nixie (TV 1.4.1): and above the frame preview while scrubbing would put it over the prompt (ScrubPromptLift).
        val previewCovers = scrubMs != null && state.details?.trickplay != null && progress.durationMs > 0 &&
            ScrubPromptLift.covers(
                (scrubMs ?: 0L).toFloat() / progress.durationMs,
                screenWidthDp,
                promptWidthDp,
            )
        val promptBottom by animateDpAsState(
            ScrubPromptLift.bottomDp(osdVisible, previewCovers).dp,
            label = "promptBottom",
        )
        if (prompt != null || (promptsAllowed && upNext != null)) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 80.dp, bottom = promptBottom)
                    .onSizeChanged { promptWidthDp = with(density) { it.width.toDp().value } }
                    // Losing focus because the prompt is going away must not clear the flag the refocus above relies on.
                    .onFocusChanged { if (currentPrompt != null || it.hasFocus) promptFocused = it.hasFocus },
            ) {
                if (upNext != null) {
                    AnimatedContent(
                        targetState = upNextCollapsed,
                        contentAlignment = Alignment.BottomEnd,
                        transitionSpec = {
                            (fadeIn(tween(300)) togetherWith fadeOut(tween(300))).using(SizeTransform(clip = false))
                        },
                        label = "upNext",
                    ) { collapsed ->
                        if (collapsed) {
                            UpNextRing(upNext.second, playing = state.playing)
                        } else {
                            UpNextCard(
                                next = upNext.first,
                                countdown = upNext.second,
                                playing = state.playing,
                                playFocus = upNextFocus,
                                onPlay = viewModel::playNext,
                                onDismiss = viewModel::dismissUpNext,
                            )
                        }
                    }
                } else if (skip != null) {
                    // The button fades as one picture: with the alpha on each draw, the border over the
                    // glass fill added up and stayed last. The offscreen layer gets room around the button
                    // for the focus scale-up, ring and shadow, and the offset puts the button back in place.
                    Box(
                        Modifier
                            .offset(x = SKIP_LAYER_SIDE, y = SKIP_LAYER_BOTTOM)
                            .graphicsLayer {
                                alpha = skipAlpha.value
                                compositingStrategy = CompositingStrategy.Offscreen
                            }
                            .padding(
                                start = SKIP_LAYER_SIDE,
                                top = SKIP_LAYER_SIDE,
                                end = SKIP_LAYER_SIDE,
                                bottom = SKIP_LAYER_BOTTOM,
                            ),
                    ) {
                        // Nixie (TV 1.1.1): the pill's X beside it hides the pill for the rest of its segment.
                        NixieSkipRow(nixieSkip, onHide = viewModel::nixieHideSkip) { pillFocus ->
                            SkipButton(
                                skip,
                                progress.positionMs,
                                playing = state.playing,
                                onClick = viewModel::skipSegment,
                                modifier = Modifier.focusRequester(skipFocus).then(pillFocus),
                            )
                        }
                    }
                }
            }
        }

        state.trackPanel?.let { PlayerTrackPanel(state, it, viewModel) }
        if (state.stillAsking) StillWatchingCard(onContinue = viewModel::stillContinue, onStop = viewModel::stop)
        if (state.infoOpen) {
            InfoPanel(
                state,
                progress,
                transcodeStatus = viewModel::transcodeStatus,
                onDismiss = viewModel::closeInfo,
            )
        }
        if (state.chaptersOpen) {
            ChapterSheet(
                chapters = state.chapters,
                positionMs = progress.positionMs,
                fallbackImage = state.details?.item?.backdropUrl,
                onPick = viewModel::playChapter,
                onDismiss = viewModel::closeChapters,
            )
        }

        if (state.loading && !state.failed) {
            OverlayCard {
                SpinningDiamond(110)
                Text(stringResource(R.string.player_loading), style = GlacierText.body(21), color = GlacierColors.Mist)
            }
        }

        if (state.failed) {
            // Nixie (integration 1): the log question's answer.
            PlaybackFailureCard(
                state,
                onRetry = viewModel::load,
                onBack = viewModel::stop,
                onLogAnswer = viewModel::answerLog,
            )
        }
    }
}

/**
 * The gradients keep the OSD legible on bright pictures. Taller and darker than
 * the design (420 high): its lighter version left the controls hard to see on snow or daylight.
 */
internal fun Modifier.osdScrim(top: Boolean): Modifier = fillMaxWidth()
    .height(if (top) 280.dp else 560.dp)
    // Nixie: a theme's shade (NixieSlots.player.osdScrim) in place of Glacier's gradient.
    .then(
        NixieTheme.slots.player.osdScrim
            ?.let { scrim -> Modifier.drawBehind { scrim(top) } }
            ?: Modifier.glacierScrim(top),
    )

private fun Modifier.glacierScrim(top: Boolean): Modifier = background(
    if (top) {
        Brush.verticalGradient(0f to Color(0xF0050910), 0.55f to Color(0x99050910), 1f to Color.Transparent)
    } else {
        Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color(0xA6050910), 1f to Color(0xF5050910))
    },
)
