// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import io.github.glacier_jellyfin.androidtv.R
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
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.toKey
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayback
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayer
import io.github.glacier_jellyfin.androidtv.player.PlayerViewModel
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.play.NixieFilePicture
import io.github.mbustos27.nixie.tv.data.play.PictureAsks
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
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * TV 1.5.2: a picture subtitle (PGS, VobSub, DVB) the server has only as a separate file. The TV can't read that file,
 * so it is listed as burned in: picking it opens the title again with it, where 1.5.0 selected a file that was never
 * loaded and showed nothing. When the server won't burn it in, the title plays without it and the player says so.
 * Text subtitles are picked as before. Glacier's real PlayerViewModel with the repositories faked.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PictureSubtitlePlayerTest {

    private val scheduler = TestCoroutineScheduler()
    private val seriesId = UUID.nameUUIDFromBytes("show".toByteArray())
    private val episodeId = UUID.nameUUIDFromBytes("s1e4".toByteArray())
    private val english = Track(index = 3, language = "eng", codec = "srt", channels = null)
    private val pictures = Track(index = 7, language = "spa", codec = "PGSSUB", channels = null)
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
            PlaybackSubtitle(pictures, SubtitleDelivery.BurnIn, null),
        ),
    )
    private lateinit var playback: PlaybackRepository
    private var profile = ProfileSettings()

    /** The profile's server preferences ("Remember subtitle choice" and the rest). */
    private var preferences = ServerPreferences()
    private val asked = mutableListOf<Int?>()

    /** What the server makes of an ask for the picture subtitle. */
    private var burned: PlaybackSource = source.copy(subtitleIndex = pictures.index)

    /** The answers of the next opens, before the rule above. */
    private val next = ArrayDeque<PlaybackSource>()
    private val selections = TrackSelections()
    private val listeners = mutableListOf<Player.Listener>()
    private val events = mutableListOf<UiEvent>()

    /** What the player lists of the file, how it stands, and what is selected in it. */
    private var tracks = Tracks.EMPTY
    private var playerState = Player.STATE_BUFFERING
    private var selected = TrackSelectionParameters.Builder().build()
    private val asks = PictureAsks { "profile" }

    /** Silo takes a burn-in ask (TV 1.5.3's burnPictures), each counted. */
    private var burnIns = 0
    private val listening = CoroutineScope(Dispatchers.Unconfined)

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        listening.cancel()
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

    /** Episode 4, with English text subtitles and Spanish picture subtitles. */
    private fun details(): DetailRepository {
        val details = mockk<DetailRepository>(relaxed = true)
        coEvery { details.details(any()) } returns ItemDetails(
            item = episode,
            cast = emptyList(),
            tracks = TrackChoices(
                audio = emptyList(),
                subtitles = listOf(english, pictures),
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

    private fun exo(): ExoPlayer {
        val exo = mockk<ExoPlayer>(relaxed = true)
        every { exo.currentPosition } returns 0
        every { exo.duration } returns 2_832_000L
        every { exo.bufferedPosition } returns BUFFERED_MS
        every { exo.playWhenReady } returns true
        every { exo.currentTracks } answers { tracks }
        every { exo.playbackState } answers { playerState }
        every { exo.trackSelectionParameters } answers { selected }
        every { exo.trackSelectionParameters = any() } answers { selected = firstArg() }
        every { exo.addListener(capture(listeners)) } just Runs
        return exo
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
            next.removeFirstOrNull() ?: if (arg<Int?>(3) == pictures.index) burned else source
        }
        every { playback.nixiePictures } returns asks
        every { playback.nixieSilo.burnPictures(any()) } answers {
            burnIns++
            true
        }
        coEvery { playback.segments(any()) } returns emptyList()
        every { playback.device } returns mockk(relaxed = true)
        every { playback.iec61937 } returns false
        val skips = mockk<SkipChain>(relaxed = true)
        every { skips.learner() } returns SkipLearner(LearnedSkipStore(null))
        coEvery { skips.withLocalSources(any(), any(), any()) } answers { secondArg() }
        coEvery { skips.lookupOnline(any(), any(), any()) } returns emptyList()
        every { skips.learnedKey(any()) } returns null
        val exo = exo()
        val glacierPlayback = mockk<GlacierPlayback>(relaxed = true)
        every { glacierPlayback.player } returns exo
        every { glacierPlayback.canHandOver } returns true
        every { glacierPlayback.handOver(any(), any()) } returns true
        every { glacierPlayback.handOverId } returns HANDED
        mockkObject(GlacierPlayer)
        every { GlacierPlayer.create(any(), any()) } returns glacierPlayback
        val versions = mockk<VersionChooser>()
        coEvery { versions.choose(any()) } returns null
        val model = PlayerViewModel(
            SavedStateHandle(mapOf("itemId" to episodeId.toString(), "fromStart" to false)),
            RuntimeEnvironment.getApplication(),
            details,
            playback,
            selections,
            settings,
            serverPreferences,
            mockk(relaxed = true),
            versions,
            mockk(relaxed = true),
            skips,
        ).endsWithTest()
        listening.launch { model.events.collect { events += it } }
        scheduler.advanceTimeBy(TICKS_MS)
        scheduler.runCurrent()
        return model
    }

    @Test
    fun `picking a picture subtitle opens the title again with it`() {
        val model = player()
        model.pickSubtitle(pictures.index, "Spanish")
        scheduler.runCurrent()

        assertEquals("the start, then the pick", listOf(null, pictures.index), asked)
        assertEquals(pictures.index, model.state.value.subtitleIndex)
        assertFalse("nothing to say: it shows", notice() in events)
        assertEquals("it shows: kept for the show's next episode", pictures.toKey(), kept()?.subtitle)
        assertEquals("and for this title", pictures.index, selections.get(episodeId)?.subtitle)
        assertEquals("and for the profile", pictures.toKey(), profile.nixieSubtitles?.track)
    }

    @Test
    fun `a server that won't burn it in - the title plays without it, the player says so, and asks no more`() {
        burned = source.copy(subtitleIndex = null, subtitleNotShown = true)
        val model = player()
        model.pickSubtitle(pictures.index, "Spanish")
        scheduler.runCurrent()
        scheduler.advanceTimeBy(TICKS_MS)
        scheduler.runCurrent()

        assertEquals("asked once, not again", listOf(null, pictures.index), asked)
        assertEquals("said once", 1, events.count { it == notice() })
        assertNull("subtitles show as off", model.state.value.subtitleIndex)
        // The review: a pick that can't be shown is not kept, or every next episode would ask twice and say it again.
        assertNull("the show keeps what it had, not a subtitle that can't be shown", kept()?.subtitle)
        assertNull("nor does this title", selections.get(episodeId))
        assertNull("nor the profile", profile.nixieSubtitles)
    }

    @Test
    fun `TV 1_5_5 - subtitles the server refused - the title plays without them, in the refusal's own words`() {
        burned = source.copy(subtitleIndex = null, subtitleNotShown = true, nixieSubtitleRefused = true)
        val model = player()
        model.pickSubtitle(pictures.index, "Spanish")
        scheduler.runCurrent()
        scheduler.advanceTimeBy(TICKS_MS)
        scheduler.runCurrent()

        assertEquals(1, events.count { it == UiEvent.Toast(R.string.nixie_subtitles_refused) })
        assertEquals(0, events.count { it == notice() })
        assertNull(model.state.value.subtitleIndex)
        assertNull(kept()?.subtitle)
    }

    @Test
    fun `a hand over whose stream comes without the subtitle - said, and the show's subtitles are not turned off`() {
        profile = ProfileSettings(showTracks = mapOf(seriesId.toString() to LastTracks(subtitle = pictures.toKey())))
        burned = source.copy(subtitleIndex = pictures.index, streamBitrate = 20_000_000)
        val model = player()
        assertEquals(pictures.index, model.state.value.subtitleIndex)
        // the smaller stream: the server's second ask (the burn-in) failed, so it comes without the subtitle
        next += source.copy(subtitleIndex = null, subtitleNotShown = true, streamBitrate = 6_000_000)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(30))
        listeners.forEach { it.onPlaybackStateChanged(Player.STATE_READY) }
        repeat(2) { listeners.forEach { it.onPlaybackStateChanged(Player.STATE_BUFFERING) } }
        scheduler.runCurrent()
        assertEquals("the start, then the smaller stream, both with the subtitle", listOf<Int?>(7, 7), asked)
        val handed = androidx.media3.common.MediaItem.Builder().setMediaId(HANDED).build()
        listeners.forEach { it.onMediaItemTransition(handed, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) }
        scheduler.runCurrent()

        assertNull(model.state.value.subtitleIndex)
        assertEquals("said", 1, events.count { it == notice() })
        assertEquals("the show's next episodes still ask for it", pictures.toKey(), kept()?.subtitle)
        assertEquals(false, kept()?.subtitlesOff)
    }

    @Test
    fun `the same at the start of a title whose own subtitle is such a file`() {
        profile = ProfileSettings(showTracks = mapOf(seriesId.toString() to LastTracks(subtitle = pictures.toKey())))
        burned = source.copy(subtitleIndex = null, subtitleNotShown = true)
        val model = player()

        assertEquals(listOf<Int?>(pictures.index), asked)
        assertEquals(1, events.count { it == notice() })
        assertNull(model.state.value.subtitleIndex)
    }

    @Test
    fun `a text subtitle is picked in the player as before - no new stream, nothing said`() {
        val model = player()
        model.pickSubtitle(english.index, "English")
        scheduler.runCurrent()

        assertEquals("only the start asked the server", listOf<Int?>(null), asked)
        assertEquals(english.index, model.state.value.subtitleIndex)
        assertFalse(notice() in events)
    }

    // TV 1.5.4 (the 1.5.3 review, S5): a picture subtitle looked for inside the played file (nixieFilePicture), in the
    // player itself. Media3 lists a subtitle it parses as its own cue format, with the file's format in the codecs.

    private val inFile = source.copy(
        subtitleIndex = pictures.index,
        subtitles = listOf(source.subtitles[0], PlaybackSubtitle(pictures, SubtitleDelivery.Embedded, null)),
        nixieFilePictures = listOf(NixieFilePicture(pictures.index, "spa", null, hinted = true)),
    )
    private val video = Format.Builder().setId("1").setSampleMimeType("video/hevc").build()
    private val pgs = Format.Builder().setId("4").setLanguage("es")
        .setSampleMimeType("application/x-media3-cues").setCodecs("application/pgs").build()

    private fun lists(vararg formats: Format) {
        tracks = Tracks(
            formats.map {
                Tracks.Group(TrackGroup(it), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false))
            },
        )
        listeners.toList().forEach { it.onTracksChanged(tracks) }
        scheduler.runCurrent()
    }

    private fun pass(ms: Long) {
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    private fun shownInPlayer() = selected.overrides.keys.map { it.getFormat(0).id }

    @Test
    fun `a picture subtitle of the file is selected in the player, and nothing more is asked`() {
        profile = ProfileSettings(showTracks = mapOf(seriesId.toString() to LastTracks(subtitle = pictures.toKey())))
        burned = inFile
        val model = player()
        lists(video, pgs)
        playerState = Player.STATE_READY
        pass(60_000)

        assertEquals(listOf("4"), shownInPlayer())
        assertEquals(0, burnIns)
        assertEquals(listOf<Int?>(pictures.index), asked)
        assertEquals(pictures.index, model.state.value.subtitleIndex)
        assertEquals(pictures.toKey(), kept()?.subtitle)
        assertFalse(notice() in events)
    }

    @Test
    fun `a first track list without the subtitle and one with it after - no burn-in is asked for in between`() {
        profile = ProfileSettings(showTracks = mapOf(seriesId.toString() to LastTracks(subtitle = pictures.toKey())))
        burned = inFile
        player()
        lists(video)
        pass(20_000) // a slow link: the player is still loading
        assertEquals("not while the player isn't ready", 0, burnIns)
        playerState = Player.STATE_READY
        pass(600)
        lists(video, pgs)
        pass(60_000)

        assertEquals(0, burnIns)
        assertEquals("the title was opened once", listOf<Int?>(pictures.index), asked)
        assertEquals(listOf("4"), shownInPlayer())
    }

    @Test
    fun `a file whose tracks never hold it - one burn-in ask, once the player is ready`() {
        profile = ProfileSettings(showTracks = mapOf(seriesId.toString() to LastTracks(subtitle = pictures.toKey())))
        next += inFile
        burned = source.copy(subtitleIndex = pictures.index)
        val model = player()
        lists(video)
        playerState = Player.STATE_READY
        pass(60_000)

        assertEquals(1, burnIns)
        assertEquals("opened again with it, once", listOf<Int?>(7, 7), asked)
        assertEquals(pictures.index, model.state.value.subtitleIndex)
        assertFalse(notice() in events)
    }

    @Test
    fun `one picked, not in the file, not burned in - said once, and not kept`() {
        val offered = inFile.copy(subtitleIndex = null)
        next += offered
        burned = source.copy(subtitleIndex = null, subtitleNotShown = true)
        val model = player()
        lists(video)
        playerState = Player.STATE_READY
        pass(2_000)
        model.pickSubtitle(pictures.index, "Spanish")
        pass(60_000)

        assertEquals(1, burnIns)
        assertEquals(1, events.count { it == notice() })
        assertNull("the next episode doesn't ask for it", kept()?.subtitle)
        assertNull(selections.get(episodeId))
        assertNull(profile.nixieSubtitles)
    }

    @Test
    fun `one picked and found in the file is kept`() {
        next += inFile.copy(subtitleIndex = null)
        val model = player()
        lists(video, pgs)
        playerState = Player.STATE_READY
        model.pickSubtitle(pictures.index, "Spanish")
        pass(2_000)

        assertEquals(listOf("4"), shownInPlayer())
        assertEquals(pictures.toKey(), kept()?.subtitle)
        assertEquals(pictures.index, selections.get(episodeId)?.subtitle)
        assertEquals(pictures.toKey(), profile.nixieSubtitles?.track)
    }

    @Test
    fun `found, turned off and picked again - it is selected again and kept again`() {
        next += inFile.copy(subtitleIndex = null)
        val model = player()
        lists(video, pgs)
        playerState = Player.STATE_READY
        model.pickSubtitle(pictures.index, "Spanish")
        pass(2_000)
        model.pickSubtitle(null, "Off")
        pass(2_000)
        assertNull(kept()?.subtitle)
        model.pickSubtitle(pictures.index, "Spanish")
        pass(2_000)

        assertEquals(listOf("4"), shownInPlayer())
        assertEquals(pictures.toKey(), kept()?.subtitle)
        assertEquals(pictures.index, selections.get(episodeId)?.subtitle)
    }

    @Test
    fun `the last episode's could not be burned in - this one is not asked for as a burn-in, and it is said`() {
        profile = ProfileSettings(showTracks = mapOf(seriesId.toString() to LastTracks(subtitle = pictures.toKey())))
        asks.opens(episodeId, seriesId.toString(), pictures, kept = true)
        asks.came(episodeId, PictureAsks.Way.NotShown)
        burned = inFile
        val model = player()
        lists(video)
        playerState = Player.STATE_READY
        pass(60_000)

        assertEquals(0, burnIns)
        assertEquals(listOf<Int?>(pictures.index), asked)
        assertEquals(1, events.count { it == notice() })
        assertNull("off from here", model.state.value.subtitleIndex)
    }

    private fun notice() = UiEvent.Toast(R.string.nixie_subtitles_not_shown)

    private fun kept(): LastTracks? = profile.showTracks[seriesId.toString()]

    private companion object {
        /** Two ticks of the player's clock (500 ms each). */
        const val TICKS_MS = 1_000L

        /** What the player has loaded ahead: enough for a hand over. */
        const val BUFFERED_MS = 60_000L
        const val HANDED = "handed-over"
    }
}
