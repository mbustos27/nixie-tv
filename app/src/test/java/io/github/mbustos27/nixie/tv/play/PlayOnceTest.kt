// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
import android.view.KeyEvent.KEYCODE_MEDIA_PLAY
import android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.EpisodeNeighbours
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelections
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayback
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayer
import io.github.glacier_jellyfin.androidtv.navigation.HomeRoute
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.player.PlayerScreen
import io.github.glacier_jellyfin.androidtv.player.PlayerViewModel
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.mbustos27.nixie.tv.data.skips.LearnedSkipStore
import io.github.mbustos27.nixie.tv.data.skips.SkipChain
import io.github.mbustos27.nixie.tv.data.skips.SkipLearner
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Nixie (TV 1.2.0, parity with desktop 1.12.4's "one click is one pause or play"): the real player screen and view model,
 * driven by the remote's key events as Android sends them, over a fake Media3 player that records every play and pause.
 * A remote repeats a held key; each repeat used to reach the seek bar (focused after a pause) and flip the video again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PlayOnceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scheduler = TestCoroutineScheduler()
    private lateinit var nav: NavHostController
    private lateinit var screen: PlayerViewModel
    private lateinit var playback: PlaybackRepository

    private var exo: ExoPlayer? = null
    private val listeners = mutableListOf<Player.Listener>()
    private var playWhenReady = false

    /** Every play and pause Media3 was asked for, in order. */
    private val asked = mutableListOf<String>()

    private val filmId = UUID.nameUUIDFromBytes("film".toByteArray())

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        ShadowLog.clear()
        playback = mockk(relaxed = true)
        coEvery { playback.open(any(), any(), any(), any(), any(), any(), any()) } returns source
        coEvery { playback.segments(any()) } returns emptyList()
        every { playback.device } returns mockk(relaxed = true)
        every { playback.iec61937 } returns false
        mockkObject(GlacierPlayer)
        every { GlacierPlayer.create(any(), any()) } answers {
            val player = mockk<ExoPlayer>(relaxed = true)
            every { player.currentPosition } returns PLACE_MS
            every { player.duration } returns RUNTIME_MS
            every { player.playWhenReady } answers { playWhenReady }
            every { player.playWhenReady = any() } answers { set(firstArg()) }
            every { player.play() } answers {
                asked += "play"
                set(true)
            }
            every { player.pause() } answers {
                asked += "pause"
                set(false)
            }
            every { player.addListener(any()) } answers { listeners += firstArg<Player.Listener>() }
            exo = player
            mockk<GlacierPlayback>(relaxed = true).also { every { it.player } returns player }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent { App() }
        pump()
    }

    @After
    fun tearDown() {
        resetMainAfterWork(scheduler)
        unmockkAll()
    }

    /** Media3's answer to a play or pause: the listeners hear the new state, as from the real player. */
    private fun set(play: Boolean) {
        playWhenReady = play
        listeners.toList().forEach {
            it.onPlayWhenReadyChanged(play, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            it.onIsPlayingChanged(play)
        }
    }

    @Test
    fun `OK held with the controls hidden pauses once, and the seek bar takes none of its repeats`() {
        play()
        hideControls()
        hold(KEYCODE_DPAD_CENTER, repeats = 6)
        assertEquals(listOf("pause"), asked)
        // Held again on the seek bar, which the pause chose: it plays once.
        hold(KEYCODE_DPAD_CENTER, repeats = 6)
        assertEquals(listOf("pause", "play"), asked)
        assertEquals(listOf("Pause asked by OK on the picture", "Play asked by OK on the seek bar"), logged())
    }

    @Test
    fun `the Play key only plays and the Pause key only pauses, each once while held`() {
        play()
        hold(KEYCODE_MEDIA_PLAY, repeats = 4)
        assertEquals("Play while it plays", emptyList<String>(), asked)
        hold(KEYCODE_MEDIA_PAUSE, repeats = 4)
        hold(KEYCODE_MEDIA_PAUSE, repeats = 4)
        assertEquals(listOf("pause"), asked)
        hold(KEYCODE_MEDIA_PLAY, repeats = 4)
        assertEquals(listOf("pause", "play"), asked)
        assertEquals(listOf("Pause asked by the Pause key", "Play asked by the Play key"), logged())
    }

    @Test
    fun `Play-Pause held toggles once, and works with the info panel open`() {
        play()
        hold(KEYCODE_MEDIA_PLAY_PAUSE, repeats = 5)
        assertEquals(listOf("pause"), asked)
        screen.openInfo()
        pump()
        hold(KEYCODE_MEDIA_PLAY_PAUSE, repeats = 5)
        assertEquals(listOf("pause", "play"), asked)
        assertEquals(listOf("Pause asked by the Play/Pause key", "Play asked by the Play/Pause key"), logged())
    }

    @Test
    fun `an OK held from the page before presses nothing in the player until it is pressed anew`() {
        play()
        // The press went down on the title's page; its repeats and its release arrive here.
        for (repeat in 3..6) key(KEYCODE_DPAD_CENTER, ACTION_DOWN, repeat)
        key(KEYCODE_DPAD_CENTER, ACTION_UP)
        assertEquals(emptyList<String>(), asked)
        // A new press on the controls' Play/Pause pauses.
        hold(KEYCODE_DPAD_CENTER, repeats = 0)
        assertEquals(listOf("pause"), asked)
    }

    @Test
    fun `the log line names its source and way, never the title`() {
        assertEquals("Pause asked by the Play/Pause button", PlayKeys.asked(true, PlayKeys.Source.Button))
        assertEquals(true, PlayKeys.pauses(playing = true, play = null))
        assertEquals(false, PlayKeys.pauses(playing = false, play = null))
        assertNull(PlayKeys.pauses(playing = true, play = true))
        assertNull(PlayKeys.pauses(playing = false, play = false))
        assertEquals(PlayKeys.Source.PlayPauseKey, PlayKeys.mediaPress(Key.MediaPlayPause)?.source)
        assertNull(PlayKeys.mediaPress(Key.MediaFastForward))
    }

    private fun logged() = ShadowLog.getLogsForTag("Player").map { it.msg }.filter { " asked by " in it }

    /** The film plays: its first frame is shown, the controls up as at every start. */
    private fun play() {
        nav.navigate(PlayerRoute(filmId.toString()))
        pump()
        listeners.toList().forEach {
            it.onPlaybackStateChanged(Player.STATE_READY)
            it.onRenderedFirstFrame()
        }
        set(true)
        pump()
        asked.clear()
    }

    /** The controls go away by themselves while the film plays. */
    private fun hideControls() {
        repeat(HIDE_FRAMES) {
            scheduler.runCurrent()
            compose.mainClock.advanceTimeBy(FRAME_MS * 10)
        }
        pump()
    }

    /** A press held for [repeats] repeats, then let go, as a remote sends it. */
    private fun hold(code: Int, repeats: Int) {
        for (repeat in 0..repeats) key(code, ACTION_DOWN, repeat)
        key(code, ACTION_UP)
    }

    private fun key(
        code: Int,
        action: Int,
        repeat: Int = 0,
    ) {
        compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, code, repeat)))
        pump()
    }

    private fun pump() {
        repeat(PUMP_FRAMES) {
            scheduler.runCurrent()
            compose.mainClock.advanceTimeBy(FRAME_MS)
            compose.waitForIdle()
        }
        scheduler.runCurrent()
    }

    @Composable
    private fun App() {
        GlacierTheme {
            val controller = rememberNavController()
            nav = controller
            NavHost(navController = controller, startDestination = HomeRoute) {
                composable<HomeRoute> { Box(Modifier.fillMaxSize()) }
                composable<PlayerRoute> {
                    val model = viewModel { player(createSavedStateHandle()) }
                    PlayerScreen(onBack = { controller.popBackStack() }, viewModel = model)
                }
            }
        }
    }

    private fun player(handle: SavedStateHandle): PlayerViewModel {
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns MutableStateFlow(ProfileSettings())
        coEvery { settings.current() } returns ProfileSettings()
        val serverPreferences = mockk<ServerPreferencesRepository>(relaxed = true)
        every { serverPreferences.preferences } returns MutableStateFlow(ServerPreferences())
        val details = mockk<DetailRepository>(relaxed = true)
        coEvery { details.details(any()) } returns ItemDetails(
            item = film,
            cast = emptyList(),
            tracks = null,
            trailers = Trailers(localCount = 0, youTube = emptyList()),
            seriesId = null,
            seasonId = null,
            premiereDate = null,
            seasonCount = null,
            episodeCount = null,
        )
        coEvery { details.neighbours(any(), any()) } returns EpisodeNeighbours(null, null)
        val skips = mockk<SkipChain>(relaxed = true)
        every { skips.learner() } returns SkipLearner(LearnedSkipStore(null))
        coEvery { skips.withLocalSources(any(), any(), any()) } answers { secondArg() }
        coEvery { skips.lookupOnline(any(), any(), any()) } returns emptyList()
        every { skips.learnedKey(any()) } returns null
        val versions = mockk<VersionChooser>()
        coEvery { versions.choose(any()) } returns null
        return PlayerViewModel(
            handle,
            RuntimeEnvironment.getApplication(),
            details,
            playback,
            TrackSelections(),
            settings,
            serverPreferences,
            mockk(relaxed = true),
            versions,
            mockk(relaxed = true),
            skips,
        ).endsWithTest().also { screen = it }
    }

    private val source = PlaybackSource(
        itemId = filmId,
        mediaSourceId = "file",
        playSessionId = "session",
        url = "http://127.0.0.1:1/none",
        isHls = false,
        method = PlaybackMethod.DirectPlay,
        headers = emptyMap(),
        audioIndex = 1,
        subtitleIndex = null,
        audioTracks = emptyList(),
        subtitles = emptyList(),
    )

    private val film = MediaItem(
        id = filmId,
        kind = ItemKind.Movie,
        title = "Film",
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = 120,
        runtimeMs = RUNTIME_MS,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
        seriesId = null,
        seasonNumber = null,
        episodeNumber = null,
        progress = null,
        remainingMinutes = null,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
        resumePositionMs = 0,
    )

    private companion object {
        const val PLACE_MS = 600_000L
        const val RUNTIME_MS = 7_200_000L
        const val FRAME_MS = 16L

        /** About 1.3 s of frames: navigation's fades end well within it. */
        const val PUMP_FRAMES = 80

        /** About 4 s, past the controls' 3 s. */
        const val HIDE_FRAMES = 25
    }
}
