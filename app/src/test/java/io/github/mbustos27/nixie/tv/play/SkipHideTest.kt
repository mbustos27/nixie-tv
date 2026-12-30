// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Application
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.media3.exoplayer.ExoPlayer
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.EpisodeNeighbours
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelections
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.playback.MediaSegment
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentKind
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayback
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayer
import io.github.glacier_jellyfin.androidtv.player.PlayerViewModel
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.mbustos27.nixie.tv.data.skips.LearnedSkipStore
import io.github.mbustos27.nixie.tv.data.skips.SkipChain
import io.github.mbustos27.nixie.tv.data.skips.SkipLearner
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (the owner, 2026-12-06: "skip intro button needs an x to get rid of it"): the Skip pill's X, and Back over the
 * pill, hide it for the rest of its segment without skipping. TV 1.2 (desktop 1.12.3's rule): a seek back into it keeps it
 * hidden, the next segment shows its own pill, and another title forgets what was hidden.
 * Glacier's real PlayerViewModel with the repositories and Media3's player faked, and the pill's row on its own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SkipHideTest {

    @get:Rule
    val compose = createComposeRule()

    private val scheduler = TestCoroutineScheduler()
    private val seriesId = UUID.nameUUIDFromBytes("show".toByteArray())
    private val episodeId = UUID.nameUUIDFromBytes("s1e4".toByteArray())
    private val durationMs = 2_832_000L
    private val intro = MediaSegment(SegmentKind.Intro, 60_000, 150_000)
    private val source = PlaybackSource(
        itemId = episodeId,
        mediaSourceId = "file",
        playSessionId = "session",
        url = "http://127.0.0.1:1/none",
        isHls = false,
        method = PlaybackMethod.DirectPlay,
        headers = emptyMap(),
        audioIndex = null,
        subtitleIndex = null,
        audioTracks = emptyList(),
        subtitles = emptyList(),
    )
    private var positionMs = 70_000L
    private lateinit var exo: ExoPlayer

    /** The server's segments of every title (TV 1.2: a test may add one). */
    private var segments = listOf(intro)

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        resetMainAfterWork(scheduler)
        unmockkAll()
    }

    private val episode = MediaItem(
        id = episodeId,
        kind = ItemKind.Episode,
        title = "Episode 4",
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = 47,
        runtimeMs = durationMs,
        genres = emptyList(),
        overview = null,
        parentTitle = "Show",
        seriesId = seriesId,
        seasonNumber = 1,
        episodeNumber = 4,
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
    )

    /** TV 1.2: the episode after it, with an intro at the same place. */
    private val nextEpisode = episode.copy(
        id = UUID.nameUUIDFromBytes("s1e5".toByteArray()),
        title = "Episode 5",
        episodeNumber = 5,
    )

    /** The player on episode 4 in its intro (60 to 150 s), the clock at [positionMs]. */
    private fun player(): PlayerViewModel {
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns MutableStateFlow(ProfileSettings())
        coEvery { settings.current() } returns ProfileSettings()
        val serverPreferences = mockk<ServerPreferencesRepository>(relaxed = true)
        every { serverPreferences.preferences } returns MutableStateFlow(ServerPreferences())
        val details = mockk<DetailRepository>(relaxed = true)
        coEvery { details.details(any()) } answers {
            ItemDetails(
                item = if (firstArg<UUID>() == nextEpisode.id) nextEpisode else episode,
                cast = emptyList(),
                tracks = null,
                trailers = Trailers(localCount = 0, youTube = emptyList()),
                seriesId = seriesId,
                seasonId = null,
                premiereDate = null,
                seasonCount = null,
                episodeCount = null,
            )
        }
        // TV 1.2: episode 4 and 5 are neighbours
        coEvery { details.neighbours(any(), any()) } answers {
            val first = secondArg<UUID>() == episodeId
            if (first) EpisodeNeighbours(null, nextEpisode) else EpisodeNeighbours(episode, null)
        }
        val playback = mockk<PlaybackRepository>(relaxed = true)
        coEvery { playback.open(any(), any(), any(), any(), any(), any(), any()) } returns source
        coEvery { playback.segments(any()) } answers { segments }
        every { playback.device } returns mockk(relaxed = true)
        every { playback.iec61937 } returns false
        val skips = mockk<SkipChain>(relaxed = true)
        every { skips.learner() } returns SkipLearner(LearnedSkipStore(null))
        coEvery { skips.withLocalSources(any(), any(), any()) } answers { secondArg() }
        coEvery { skips.lookupOnline(any(), any(), any()) } returns emptyList()
        every { skips.learnedKey(any()) } returns null
        exo = mockk(relaxed = true)
        every { exo.currentPosition } answers { positionMs }
        every { exo.duration } returns durationMs
        every { exo.addListener(any()) } just Runs
        val glacierPlayback = mockk<GlacierPlayback>(relaxed = true)
        every { glacierPlayback.player } returns exo
        mockkObject(GlacierPlayer)
        every { GlacierPlayer.create(any(), any()) } returns glacierPlayback
        val versions = mockk<VersionChooser>()
        coEvery { versions.choose(any()) } returns null
        val model = PlayerViewModel(
            SavedStateHandle(mapOf("itemId" to episodeId.toString(), "fromStart" to false)),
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
        ).endsWithTest()
        tick()
        return model
    }

    private fun tick() {
        scheduler.advanceTimeBy(TICKS_MS)
        scheduler.runCurrent()
    }

    @Test
    fun `the X hides the pill for the rest of its segment, and skips nothing`() {
        val model = player()
        assertEquals("the intro's pill shows", intro, model.progress.value.skip)
        model.nixieHideSkip()
        assertNull(model.progress.value.skip)
        positionMs = 100_000
        tick()
        positionMs = 149_000
        tick()
        assertNull("still in the intro, the pill stays hidden", model.progress.value.skip)
        verify(exactly = 0) { exo.seekTo(any<Long>()) }
    }

    // TV 1.2: desktop 1.12.3's rule (MpvControlsViewModel's hidden skips, MpvControlsSkipTests)
    @Test
    fun `a seek out of the segment and back into it keeps the hidden pill hidden`() {
        val model = player()
        model.nixieHideSkip()
        positionMs = 400_000
        tick()
        assertNull(model.progress.value.skip)
        positionMs = 80_000
        tick()
        assertNull("a seek back into the same intro keeps it hidden", model.progress.value.skip)
        verify(exactly = 0) { exo.seekTo(any<Long>()) }
    }

    @Test
    fun `the next part of the same title shows its own pill`() {
        // a double episode: the second half has its own intro
        val second = MediaSegment(SegmentKind.Intro, 1_500_000, 1_560_000)
        segments = listOf(intro, second)
        val model = player()
        model.nixieHideSkip()
        positionMs = 1_510_000
        tick()
        assertEquals("the second intro shows its pill", second, model.progress.value.skip)
        positionMs = 70_000
        tick()
        assertNull("the hidden one stays hidden", model.progress.value.skip)
    }

    @Test
    fun `another title shows its pills again, and so does this one when it plays again`() {
        val model = player()
        model.nixieHideSkip()
        assertNull(model.progress.value.skip)
        model.playNext()
        tick()
        assertEquals("episode 5's intro, at the same place, shows its pill", intro, model.progress.value.skip)
        model.playPrevious()
        tick()
        assertEquals("back on episode 4, its intro shows again", intro, model.progress.value.skip)
    }

    @Test
    fun `with no pill showing, hiding does nothing`() {
        positionMs = 400_000
        val model = player()
        assertNull(model.progress.value.skip)
        model.nixieHideSkip()
        positionMs = 70_000
        tick()
        assertEquals(intro, model.progress.value.skip)
    }

    @Test
    fun `SkipClosed keys the segment by title, kind and start, so a refined end keeps it closed`() {
        val closed = SkipClosed()
        assertFalse(closed.hides(episodeId, intro))
        closed.close(episodeId, intro)
        assertTrue(closed.hides(episodeId, intro))
        assertTrue(closed.hides(episodeId, intro.copy(endMs = 155_000)))
        assertFalse("another segment", closed.hides(episodeId, MediaSegment(SegmentKind.Recap, 0, 50_000)))
        assertFalse("no segment", closed.hides(episodeId, null))
        assertTrue("TV 1.2: still closed after another segment played", closed.hides(episodeId, intro))
        assertFalse("another title's intro at the same place", closed.hides(nextEpisode.id, intro))
        closed.clear()
        assertFalse("forgotten when another title plays", closed.hides(episodeId, intro))
    }

    @Test
    fun `Right on the pill reaches its X, Left comes back, and OK on the X hides`() {
        var hidden = 0
        val focus = SkipHideFocus()
        val pill = FocusRequester()
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    NixieSkipRow(focus, onHide = { hidden++ }) { watch ->
                        Box(Modifier.size(200.dp, 68.dp).testTag("pill").focusRequester(pill).then(watch).focusable())
                    }
                }
            }
        }
        compose.runOnIdle { pill.requestFocus() }
        compose.onNodeWithTag("pill").assertIsFocused()
        assertFalse("Left on the pill is the player's (it scrubs)", focus.move(Key.DirectionLeft, pill))
        compose.runOnIdle { assertTrue(focus.move(Key.DirectionRight, pill)) }
        compose.onNodeWithTag(NIXIE_SKIP_HIDE_TAG).assertIsFocused()
        assertFalse("Right on the X is the player's", focus.move(Key.DirectionRight, pill))
        compose.runOnIdle { assertTrue(focus.move(Key.DirectionLeft, pill)) }
        compose.onNodeWithTag("pill").assertIsFocused()
        compose.onNodeWithTag(NIXIE_SKIP_HIDE_TAG).performClick()
        compose.runOnIdle { assertEquals(1, hidden) }
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private companion object {
        /** Two ticks of the player's clock (500 ms each). */
        const val TICKS_MS = 1_000L
    }
}
