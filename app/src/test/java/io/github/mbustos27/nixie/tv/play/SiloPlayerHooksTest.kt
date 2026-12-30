// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.glacier_jellyfin.androidtv.R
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
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayback
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayer
import io.github.glacier_jellyfin.androidtv.core.player.StreamRequest
import io.github.glacier_jellyfin.androidtv.player.PlayerViewModel
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.mbustos27.nixie.tv.data.skips.LearnedSkipStore
import io.github.mbustos27.nixie.tv.data.skips.SkipChain
import io.github.mbustos27.nixie.tv.data.skips.SkipLearner
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.github.mbustos27.nixie.tv.silo.SiloPlayAsk
import io.github.mbustos27.nixie.tv.silo.SiloPlayOffer
import io.github.mbustos27.nixie.tv.silo.SiloPlayRefused
import io.github.mbustos27.nixie.tv.silo.SiloPlayback
import io.github.mbustos27.nixie.tv.silo.SiloRefusal
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.1 (D): the play stream's Silo hooks in Glacier's PlayerViewModel, through the real view model with Silo's
 * playback faked: a seek outside the plan's window and a reopen carry the session over (no stop: the next open
 * replans), a stream that starts mid-title plays in its own time, Silo's asks open the title again where it stands (paused
 * when it was), a failed Silo stream is opened again once, and a refusal is said in words.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SiloPlayerHooksTest {
    private val scheduler = TestCoroutineScheduler()
    private val filmId = UUID.nameUUIDFromBytes("film".toByteArray())
    private val source = PlaybackSource(
        itemId = filmId,
        mediaSourceId = "file",
        playSessionId = "silo-session",
        url = "http://127.0.0.1:1/api/v2/stream/s?st=x",
        isHls = false,
        method = PlaybackMethod.DirectStream,
        headers = emptyMap(),
        audioIndex = 1,
        subtitleIndex = null,
        audioTracks = emptyList(),
        subtitles = emptyList(),
    )

    private lateinit var playback: PlaybackRepository
    private val silo = mockk<SiloPlayback>(relaxed = true)
    private val asks = MutableSharedFlow<SiloPlayAsk>(extraBufferCapacity = 4)
    private val listener = slot<Player.Listener>()
    private val requests = CopyOnWriteArrayList<StreamRequest>()
    private val opens = CopyOnWriteArrayList<Long>()
    private lateinit var exo: ExoPlayer
    private val glacierPlayback = mockk<GlacierPlayback>(relaxed = true)

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        resetMainAfterWork(scheduler)
        unmockkAll()
    }

    private fun film() = MediaItem(
        id = filmId,
        kind = ItemKind.Movie,
        title = "Film",
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = 100,
        runtimeMs = 6_000_000,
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
        resumePositionMs = 100_000,
    )

    @Suppress("LongMethod") // the view model's real collaborators, faked one by one
    private fun player(offsetMs: Long = 0, open: (Long) -> PlaybackSource = { source }): PlayerViewModel {
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns MutableStateFlow(ProfileSettings())
        coEvery { settings.current() } returns ProfileSettings()
        val serverPreferences = mockk<ServerPreferencesRepository>(relaxed = true)
        every { serverPreferences.preferences } returns MutableStateFlow(ServerPreferences())
        val details = mockk<DetailRepository>(relaxed = true)
        coEvery { details.details(any()) } returns ItemDetails(
            item = film(),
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
        playback = mockk(relaxed = true)
        every { playback.nixieSilo } returns silo
        every { silo.asks } returns asks
        every { silo.offsetMs(any()) } returns offsetMs
        every { silo.plays(any()) } returns true
        coEvery { playback.open(any(), any(), any(), any(), any(), any(), any()) } answers {
            opens += secondArg<Long>()
            open(secondArg())
        }
        coEvery { playback.segments(any()) } returns emptyList()
        every { playback.device } returns mockk(relaxed = true)
        every { playback.iec61937 } returns false
        val skips = mockk<SkipChain>(relaxed = true)
        every { skips.learner() } returns SkipLearner(LearnedSkipStore(null))
        coEvery { skips.withLocalSources(any(), any(), any()) } answers { secondArg() }
        coEvery { skips.lookupOnline(any(), any(), any()) } returns emptyList()
        every { skips.learnedKey(any()) } returns null
        exo = mockk(relaxed = true)
        every { exo.currentPosition } returns 20_000
        every { exo.duration } returns 6_000_000
        every { exo.playWhenReady } returns true
        every { exo.addListener(capture(listener)) } just Runs
        every { glacierPlayback.player } returns exo
        mockkObject(GlacierPlayer)
        every { GlacierPlayer.create(any(), any()) } answers {
            requests += secondArg<StreamRequest>()
            glacierPlayback
        }
        val versions = mockk<VersionChooser>()
        coEvery { versions.choose(any()) } returns null
        val model = PlayerViewModel(
            SavedStateHandle(mapOf("itemId" to filmId.toString(), "fromStart" to false)),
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
        settle()
        return model
    }

    private fun settle() {
        scheduler.advanceTimeBy(TICKS_MS)
        scheduler.runCurrent()
    }

    @Test
    fun `a seek outside the plan's window carries the session over to a replan, with no stop`() {
        val model = player()
        every { silo.reanchors(source, 3_000_000) } returns true
        every { silo.carryOver(source, 3_000_000) } returns true
        model.seekTo(3_000_000)
        settle()
        verify { silo.carryOver(source, 3_000_000) }
        verify(exactly = 0) { playback.reportStopped(source, any(), any(), any()) }
        assertEquals("opened again at the seek's spot", listOf(100_000L, 3_000_000L), opens.toList())
    }

    @Test
    fun `a Silo stream that starts mid-title plays in its own time`() {
        player(offsetMs = 98_000)
        assertEquals("the title's 100 s is the stream's 2 s", 2_000L, requests.single().startPositionMs)
    }

    @Test
    fun `Silo's ask opens the title again where it stands, paused when it was`() {
        player()
        every { exo.playWhenReady } returns false
        every { silo.carryOver(source, 20_000) } returns true
        asks.tryEmit(SiloPlayAsk.Reopen("silo-session", SiloPlayAsk.Why.Restart))
        settle()
        verify { silo.carryOver(source, 20_000) }
        assertEquals(listOf(100_000L, 20_000L), opens.toList())
        verify { exo.playWhenReady = false }
        asks.tryEmit(SiloPlayAsk.Reopen("another-session", SiloPlayAsk.Why.Link))
        settle()
        assertEquals("another play's ask is no one's", 2, opens.size)
    }

    @Test
    fun `Silo's fresh headers go to the player that plays`() {
        player()
        val headers = mapOf("X-Stream-Key" to "fresh")
        asks.tryEmit(SiloPlayAsk.Headers("silo-session", headers))
        settle()
        verify { glacierPlayback.nixieRefreshHeaders(headers) }
        assertEquals("no new stream for fresh headers", 1, opens.size)
    }

    @Test
    fun `a failed Silo stream is opened again once, then it is a failure`() {
        player()
        every { silo.recovers(source) } returnsMany listOf(true, false)
        every { silo.carryOver(source, any()) } returns true
        val bad = PlaybackException("410", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        listener.captured.onPlayerError(bad)
        settle()
        assertEquals(2, opens.size)
        listener.captured.onPlayerError(bad)
        settle()
        assertEquals("no second recovery", 2, opens.size)
        verify { playback.reportStopped(source, any(), true, any()) }
    }

    @Test
    fun `a paused Silo stream that fails (Silo ended the long pause) opens again paused, never playing by itself`() {
        player()
        every { exo.playWhenReady } returns false
        every { silo.recovers(source) } returns true
        every { silo.carryOver(source, any()) } returns true
        io.mockk.clearMocks(exo, answers = false, childMocks = false, exclusionRules = false)
        listener.captured.onPlayerError(
            PlaybackException("410", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS),
        )
        settle()
        assertEquals(2, opens.size)
        verify { exo.playWhenReady = false }
        verify(exactly = 0) { exo.playWhenReady = true }
    }

    /**
     * The review (1.1.1): "held down" was faked here, and the real rule took any named rung for a step down. Now it is
     * the real rule's answer ([SiloPlayback.steppedDownBy]) for a play capped by a stall's budget (or not), at the rung
     * Silo named.
     */
    private fun heldAt(capKbps: Long?, rung: String) {
        val offer = SiloPlayOffer(JsonObject(emptyMap()), JsonObject(emptyMap()), emptyList(), capKbps)
        every { silo.steppedDown(any()) } answers { SiloPlayback.steppedDownBy(offer, rung) }
    }

    // TV 1.1.1 (feature review): a quality that stepped down on Silo goes back up, also from the lowest rung.
    @Test
    fun `a Silo play held to a lower rung goes back up by a replan once the link has room, while it plays full`() {
        heldAt(capKbps = 500, rung = "360p")
        every { silo.stepUpTo(any(), any()) } returns null
        every { silo.carryOver(source, any()) } returns true
        val model = player()
        every { exo.isPlaying } returns true
        every { exo.bufferedPosition } returns 20_000 + 60_000
        scheduler.advanceTimeBy(RECOVERY_MS)
        scheduler.runCurrent()
        assertEquals("a link no better keeps the rung", 1, opens.size)
        every { silo.stepUpTo(any(), any()) } returns "720p"
        every { exo.bufferedPosition } returns 20_000 + 5_000
        scheduler.advanceTimeBy(RECOVERY_MS)
        scheduler.runCurrent()
        assertEquals("not on a thin buffer", 1, opens.size)
        every { exo.bufferedPosition } returns 20_000 + 60_000
        scheduler.advanceTimeBy(RECOVERY_MS)
        scheduler.runCurrent()
        settle()
        verify { playback.nixieKeepBudget(any()) }
        verify { silo.carryOver(source, 20_000) }
        assertEquals("opened again where it plays, to the higher rung", listOf(100_000L, 20_000L), opens.toList())
        assertEquals(1, model.state.value.audioIndex)
    }

    @Test
    fun `a play at Silo's own choice is not stepped up`() {
        heldAt(capKbps = null, rung = "auto")
        every { silo.stepUpTo(any(), any()) } returns "720p"
        player()
        every { exo.isPlaying } returns true
        every { exo.bufferedPosition } returns 20_000 + 60_000
        scheduler.advanceTimeBy(RECOVERY_MS * 2)
        scheduler.runCurrent()
        assertEquals(1, opens.size)
        verify(exactly = 0) { playback.nixieKeepBudget(any()) }
    }

    @Test
    fun `an uncapped play at a rung Silo named itself is not stepped up`() {
        // The review (1.1.1): Silo's own transcode names a rung; the watch took that for a step down.
        heldAt(capKbps = null, rung = "720p")
        every { silo.stepUpTo(any(), any()) } returns "720p"
        player()
        every { exo.isPlaying } returns true
        every { exo.bufferedPosition } returns 20_000 + 60_000
        scheduler.advanceTimeBy(RECOVERY_MS * 2)
        scheduler.runCurrent()
        assertEquals(1, opens.size)
        verify(exactly = 0) { playback.nixieKeepBudget(any()) }
    }

    @Test
    fun `a refusal is said in plain words`() {
        val model = player(open = { throw SiloPlayRefused(SiloRefusal.StreamLimit, "stream_limit_reached") })
        assertEquals(R.string.nixie_silo_play_stream_limit, model.state.value.failureNote?.first)
    }

    private companion object {
        const val TICKS_MS = 1_000L
        const val RECOVERY_MS = 120_000L
    }
}
