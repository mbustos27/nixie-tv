// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.media3.exoplayer.ExoPlayer
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.EpisodeNeighbours
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackChoices
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelections
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSubtitle
import io.github.glacier_jellyfin.androidtv.core.data.playback.SubtitleDelivery
import io.github.glacier_jellyfin.androidtv.core.data.settings.LastTracks
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.RememberedTracks
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.toKey
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayback
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayer
import io.github.glacier_jellyfin.androidtv.player.PlayerViewModel
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.mbustos27.nixie.tv.data.play.KeptSubtitles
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
import io.mockk.slot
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (the owner, 2026-12-07: "save subtitles on/off between program restarts"): a title whose show kept nothing
 * starts with the profile's subtitles on or off, in the last language turned on; a show's own kept choice comes first;
 * a pick in the player is kept for the profile. Glacier's real PlayerViewModel with the repositories faked.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeptSubtitlesPlayerTest {

    private val scheduler = TestCoroutineScheduler()
    private val seriesId = UUID.nameUUIDFromBytes("show".toByteArray())
    private val episodeId = UUID.nameUUIDFromBytes("s1e4".toByteArray())
    private val english = Track(index = 3, language = "eng", codec = "srt", channels = null)
    private val spanish = Track(index = 5, language = "spa", codec = "srt", channels = null)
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
        subtitles = listOf(
            PlaybackSubtitle(english, SubtitleDelivery.External, "http://127.0.0.1:1/eng.srt"),
            PlaybackSubtitle(spanish, SubtitleDelivery.External, "http://127.0.0.1:1/spa.srt"),
        ),
    )
    private lateinit var playback: PlaybackRepository
    private var profile = ProfileSettings()

    /** The profile's server preferences ("Remember subtitle choice" and the rest). */
    private var preferences = ServerPreferences()
    private val asked = mutableListOf<Int?>()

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
        runtimeMs = 2_832_000L,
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

    /** Episode 4, with English and Spanish subtitles. */
    private fun details(): DetailRepository {
        val details = mockk<DetailRepository>(relaxed = true)
        coEvery { details.details(any()) } returns ItemDetails(
            item = episode,
            cast = emptyList(),
            tracks = TrackChoices(
                audio = emptyList(),
                subtitles = listOf(english, spanish),
                defaultAudio = null,
                defaultSubtitle = null,
            ),
            trailers = Trailers(localCount = 0, youTube = emptyList()),
            seriesId = seriesId,
            seasonId = null,
            premiereDate = null,
            seasonCount = null,
            episodeCount = null,
        )
        coEvery { details.neighbours(any(), any()) } returns EpisodeNeighbours(null, null)
        return details
    }

    private fun player(): PlayerViewModel {
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } answers { MutableStateFlow(profile) }
        coEvery { settings.current() } answers { profile }
        val change = slot<(ProfileSettings) -> ProfileSettings>()
        coEvery { settings.update(capture(change)) } answers { profile = change.captured(profile) }
        val serverPreferences = mockk<ServerPreferencesRepository>(relaxed = true)
        every { serverPreferences.preferences } returns MutableStateFlow(preferences)
        val details = details()
        playback = mockk(relaxed = true)
        coEvery { playback.open(any(), any(), any(), any(), any(), any(), any()) } answers {
            asked += arg<Int?>(3)
            source
        }
        coEvery { playback.segments(any()) } returns emptyList()
        every { playback.device } returns mockk(relaxed = true)
        every { playback.iec61937 } returns false
        val skips = mockk<SkipChain>(relaxed = true)
        every { skips.learner() } returns SkipLearner(LearnedSkipStore(null))
        coEvery { skips.withLocalSources(any(), any(), any()) } answers { secondArg() }
        coEvery { skips.lookupOnline(any(), any(), any()) } returns emptyList()
        every { skips.learnedKey(any()) } returns null
        val exo = mockk<ExoPlayer>(relaxed = true)
        every { exo.currentPosition } returns 0
        every { exo.duration } returns 2_832_000L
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
        scheduler.advanceTimeBy(TICKS_MS)
        scheduler.runCurrent()
        return model
    }

    @Test
    fun `subtitles turned off stay off on a show that kept nothing`() {
        profile = ProfileSettings(nixieSubtitles = KeptSubtitles(on = false, track = spanish.toKey()))
        player()
        assertEquals(listOf<Int?>(RememberedTracks.SUBTITLES_OFF), asked)
    }

    @Test
    fun `subtitles turned on come back in the last language`() {
        profile = ProfileSettings(nixieSubtitles = KeptSubtitles(on = true, track = spanish.toKey()))
        player()
        assertEquals(listOf<Int?>(spanish.index), asked)
    }

    @Test
    fun `with nothing kept the server's Subtitles mode decides, as before`() {
        player()
        assertEquals(listOf<Int?>(null), asked)
    }

    @Test
    fun `a show's own kept choice comes first`() {
        profile = ProfileSettings(
            nixieSubtitles = KeptSubtitles(on = false),
            showTracks = mapOf(seriesId.toString() to LastTracks(subtitle = english.toKey())),
        )
        player()
        assertEquals(listOf<Int?>(english.index), asked)
    }

    @Test
    fun `a pick in the player is kept for the profile, and off keeps the language`() {
        val model = player()
        model.pickSubtitle(spanish.index, "Spanish")
        scheduler.runCurrent()
        assertEquals(KeptSubtitles(on = true, track = spanish.toKey()), profile.nixieSubtitles)
        model.pickSubtitle(null, "Off")
        scheduler.runCurrent()
        assertEquals(KeptSubtitles(on = false, track = spanish.toKey()), profile.nixieSubtitles)
    }

    @Test
    fun `with Remember subtitle choice off, the kept choice is not used`() {
        // The review (1.1.1, Major): kept subtitles started titles even with the setting off.
        preferences = ServerPreferences(rememberSubtitles = false)
        profile = ProfileSettings(nixieSubtitles = KeptSubtitles(on = false, track = spanish.toKey()))
        player()
        assertEquals("the Subtitles mode decides", listOf<Int?>(null), asked)
    }

    @Test
    fun `with Remember subtitle choice off, a pick in the player is not kept`() {
        preferences = ServerPreferences(rememberSubtitles = false)
        profile = ProfileSettings(nixieSubtitles = KeptSubtitles(on = false, track = english.toKey()))
        val model = player()
        model.pickSubtitle(spanish.index, "Spanish")
        scheduler.runCurrent()
        assertEquals(KeptSubtitles(on = false, track = english.toKey()), profile.nixieSubtitles)
    }

    private companion object {
        /** Two ticks of the player's clock (500 ms each). */
        const val TICKS_MS = 1_000L
    }
}
