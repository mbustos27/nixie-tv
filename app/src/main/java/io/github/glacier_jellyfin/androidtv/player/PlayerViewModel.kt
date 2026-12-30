package io.github.glacier_jellyfin.androidtv.player

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.CastMember
import io.github.glacier_jellyfin.androidtv.core.data.media.Chapter
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelection
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelections
import io.github.glacier_jellyfin.androidtv.core.data.media.forVersion
import io.github.glacier_jellyfin.androidtv.core.data.playback.MediaSegment
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackPosition
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSubtitle
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentAction
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentKind
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentPolicy
import io.github.glacier_jellyfin.androidtv.core.data.playback.SourceFile
import io.github.glacier_jellyfin.androidtv.core.data.playback.StreamBudget
import io.github.glacier_jellyfin.androidtv.core.data.playback.SubtitleDelivery
import io.github.glacier_jellyfin.androidtv.core.data.playback.TranscodeStatus
import io.github.glacier_jellyfin.androidtv.core.data.settings.LastTracks
import io.github.glacier_jellyfin.androidtv.core.data.settings.MaxBitrate
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SubtitleStyle
import io.github.glacier_jellyfin.androidtv.core.data.settings.TrackKey
import io.github.glacier_jellyfin.androidtv.core.data.settings.rememberedTracks
import io.github.glacier_jellyfin.androidtv.core.data.settings.showKey
import io.github.glacier_jellyfin.androidtv.core.data.settings.toKey
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.HlsSegments
import io.github.glacier_jellyfin.androidtv.core.log.DebugOptions
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayback
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayer
import io.github.glacier_jellyfin.androidtv.core.player.SideloadedSubtitle
import io.github.glacier_jellyfin.androidtv.core.player.StreamRequest
import io.github.glacier_jellyfin.androidtv.core.player.TitleAudio
import io.github.glacier_jellyfin.androidtv.core.player.TrackControl
import io.github.glacier_jellyfin.androidtv.detail.TrackKind
import io.github.glacier_jellyfin.androidtv.diagnostics.Diagnostics
import io.github.glacier_jellyfin.androidtv.diagnostics.LogServer
import io.github.glacier_jellyfin.androidtv.diagnostics.LogShare
import io.github.glacier_jellyfin.androidtv.music.MusicController
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.play.CreditsRule
import io.github.mbustos27.nixie.tv.data.play.NextEpisodeRule
import io.github.mbustos27.nixie.tv.data.play.PictureAsks
import io.github.mbustos27.nixie.tv.data.play.PlaybackUnavailableException
import io.github.mbustos27.nixie.tv.data.play.afterPick
import io.github.mbustos27.nixie.tv.data.play.ifKept
import io.github.mbustos27.nixie.tv.data.play.keepsSubtitles
import io.github.mbustos27.nixie.tv.data.play.subtitleIn
import io.github.mbustos27.nixie.tv.data.skips.SkipChain
import io.github.mbustos27.nixie.tv.data.skips.SkipSources
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException
import io.github.mbustos27.nixie.tv.play.EarlyEnd
import io.github.mbustos27.nixie.tv.play.FilePictureSubtitles
import io.github.mbustos27.nixie.tv.play.NEIGHBOUR_RETRY_MS
import io.github.mbustos27.nixie.tv.play.PlayKeys
import io.github.mbustos27.nixie.tv.play.PlayerReturn
import io.github.mbustos27.nixie.tv.play.SiloPlayNotes
import io.github.mbustos27.nixie.tv.play.SkipClosed
import io.github.mbustos27.nixie.tv.play.Standby
import io.github.mbustos27.nixie.tv.play.StandbyOpen
import io.github.mbustos27.nixie.tv.play.StartTiming
import io.github.mbustos27.nixie.tv.play.StillWatchingRule
import io.github.mbustos27.nixie.tv.play.loadWithRetries
import io.github.mbustos27.nixie.tv.silo.SiloPlay
import io.github.mbustos27.nixie.tv.silo.SiloPlayAsk
import io.github.mbustos27.nixie.tv.silo.SiloPlayRefused
import io.github.mbustos27.nixie.tv.start.NixieServerBusy
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlayerUiState(
    val details: ItemDetails? = null,
    val player: ExoPlayer? = null,
    /** The player with its ASS renderer, for the subtitle view. */
    val playback: GlacierPlayback? = null,
    /** Until the first frame can be shown. */
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** The device could not decode or output the stream: no point in checking the server. */
    val failedOnDevice: Boolean = false,
    /** What failed, for the issue: Media3's error name and code, or the exception's class. */
    val failureCode: String? = null,
    /** Nixie (TV 1.0.2, Silo): what the server said in words (busy, over the account's limit): string and arguments. */
    val failureNote: Pair<Int, List<Any>>? = null,
    /** The log offered on the local network while the failure is shown; null without a network. */
    val logShare: LogShare? = null,
    /** The log could not be offered: the device has no network. */
    val logOffline: Boolean = false,
    /** Nixie (integration 1): the failure card asks whether to offer the log on the network; nothing is served yet. */
    val logAsk: Boolean = false,
    val method: PlaybackMethod? = null,
    val playing: Boolean = false,
    /** Playing or about to (buffering after a seek); drives the play/pause button. */
    val playWhenReady: Boolean = true,
    val audioTracks: List<Track> = emptyList(),
    val subtitles: List<PlaybackSubtitle> = emptyList(),
    val audioIndex: Int? = null,
    /** Null: subtitles off. */
    val subtitleIndex: Int? = null,
    val trackPanel: TrackKind? = null,
    val chaptersOpen: Boolean = false,
    /** The info sheet: overview and what is playing. */
    val infoOpen: Boolean = false,
    /** Decoders Media3 picked, for the info sheet ("c2.android.hevc.decoder", "ffmpegLib"). */
    val videoDecoder: String? = null,
    val audioDecoder: String? = null,
    /** What reaches the audio output: PCM or a passthrough bitstream. */
    val audioOutput: AudioOutput? = null,
    /** The file on the server, for the info sheet. */
    val file: SourceFile? = null,
    /** Headers for authenticated images (trickplay tiles). */
    val imageHeaders: Map<String, String> = emptyMap(),
    val segments: List<MediaSegment> = emptyList(),
    /** Neighbouring episodes of the show; null for films and at either end. */
    val previous: MediaItem? = null,
    val next: MediaItem? = null,
    /** The show's main cast, loaded for an episode that lists no cast of its own. */
    val seriesCast: List<CastMember> = emptyList(),
    /** "Watch credits" hides the "Up next" card for the rest of this episode. */
    val upNextDismissed: Boolean = false,
    /** Remote Left/Right and the skip buttons (Settings › Playback). */
    val seekBackMs: Long = 10_000,
    val seekForwardMs: Long = 30_000,
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    /** Switch the TV to the video's frame rate (Settings › Playback). */
    val matchFrameRate: Boolean = true,
    /** The skip button fades away after this long with the OSD hidden, 0 for never (Settings › Playback). */
    val skipHideMs: Long = 10_000,
    /** The "Up next" card shrinks to its countdown after this long with the OSD hidden, 0 for never (Settings › Playback). */
    val upNextCollapseMs: Long = 0,
    /** "Still watching?" is on for this profile (Settings › Playback). */
    val askStill: Boolean = true,
    /** The prompt is up: the episode ended and nothing plays until Continue (or Stop, or 30 s). */
    val stillAsking: Boolean = false,
    /** The hand over to another stream that is under way, for the info sheet; null without one. */
    val switch: StreamSwitch? = null,
    /** The last completed changes of stream of this title (hand overs and moves between tiers), newest last. */
) {
    val chapters: List<Chapter> get() = details?.chapters.orEmpty()
    val isEpisode: Boolean get() = details?.item?.kind == ItemKind.Episode
}

/** Position data, kept apart from [PlayerUiState] so ticking only redraws the timeline. */
data class PlayerProgress(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedMs: Long = 0,
    /** The segment offered for skipping right now. */
    val skip: MediaSegment? = null,
    val upNext: UpNextCountdown? = null,
)

/** The "Up next" card: time until the next episode starts and how much of the lead time is left. */
data class UpNextCountdown(
    val remainingMs: Long,
    val leadMs: Long,
    // Nixie: false when the next episode will not start by itself (the user's Jellyfin setting): a card without a countdown.
    val autoPlay: Boolean = true,
)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
    private val details: DetailRepository,
    private val playback: PlaybackRepository,
    private val trackSelections: TrackSelections,
    private val settings: SettingsRepository,
    private val serverPreferences: ServerPreferencesRepository,
    private val musicPlayback: MusicController,
    private val versions: VersionChooser,
    private val diagnostics: Diagnostics,
    // Nixie: skips from the chapters, online lookups and learned skips beside the server's (core/data skips).
    private val skips: SkipChain,
) : ViewModel() {

    // Nixie: learns a season's intro from the viewer's own skips.
    private val learner = skips.learner()

    private val route = savedStateHandle.toRoute<PlayerRoute>()

    /** Changes when playback moves on to another episode. */
    private var itemId = UUID.fromString(route.itemId)
    private var fromStart = route.fromStart

    /** Where the first open starts, given by the caller; later opens use the resume point. */
    private var startOverride = route.startMs

    /** The file that plays of a title with several; null until known, and for a single file. */
    private var versionId: String? = null

    /** Playlist or artist whose videos play one after another; its list once loaded. */
    private val queueOf = route.queueOf?.let(UUID::fromString)
    private var queue: List<MediaItem>? = null
    private var policy = SegmentPolicy()

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _progress = MutableStateFlow(PlayerProgress())
    val progress: StateFlow<PlayerProgress> = _progress.asStateFlow()

    /** Fires when playback is over and the screen should close. */
    private val _finished = Channel<Unit>(Channel.CONFLATED)
    val finished = _finished.receiveAsFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var source: PlaybackSource? = null

    /** Whether the file's sound is decoded on this device, once known; kept across the players of one title, see [TitleAudio]. */
    private var fileAudioDecoded: Boolean? = null
    private var started = false
    private var closing = false
    private val still = StillWatchingRule()
    private var stillByItself = false
    private var stillJob: Job? = null
    private var ticker: Job? = null
    private var opening: Job? = null

    // Nixie (tv-player-4k, TV-S8): in the background the player lets go, and the screen comes back where it was, paused.
    private val nixieSaved = savedStateHandle

    /** The last open's arguments, repeated when the app went to the background before its first frame. */
    private var nixieLastOpen: StandbyOpen? = null

    /** The open that brings the title back when the app returns; null while the player is held. */
    private var nixieRestore: StandbyOpen? = null

    /** The next player starts paused. */
    private var nixieStartPaused = false

    // Nixie (tv-player-4k, design rule 10): each open's start, timed for the detailed log (durations only).
    private var nixieTiming: StartTiming? = null

    // Nixie (TV-S12): the launcher's card for the title held here brings it back here, opened once (PlayerReturn).
    private val nixieHolder = PlayerReturn.Holder { itemId.takeUnless { closing || _state.value.failed } }

    init {
        // Nixie (TV-S8): a screen restored after its process went away in the background: its title, where it stood, paused.
        Standby.take(savedStateHandle)?.let { (item, positionMs) ->
            itemId = item
            fromStart = false
            startOverride = positionMs
            nixieStartPaused = true
        }
        PlayerReturn.app.attach(nixieHolder) // Nixie (TV-S12)
    }

    /** Segments already skipped automatically; seeking back into one plays it. */
    private val autoSkipped = mutableSetOf<MediaSegment>()

    /** Tracks to apply once Media3 knows the file's tracks. */
    private var tracksPending = false

    /** Set once fMP4 segments failed for this title: it plays from MPEG-TS segments from then on. */
    private var segments: HlsSegments? = null

    /** Output failures already recovered from for this title. */
    private var outputRecoveries = 0
    private var earlyReopens = 0
    private val stalls = StallTracker()

    /** Times this title already moved to a smaller stream because playback ran dry. */
    private var qualitySteps = 0

    /** Times a ladder's segment failed in time and was tried again; counted from the start of the title. */
    private var linkRetries = 0

    /** Retries of an open after a step down. */
    private var openRetries = 0
    private var lastSeekMs = 0L

    /** Nixie (tv-1.0.1): this title already said that the server refused a smaller stream. */
    private var smallerRefusedShown = false

    /** Waits out a stall that does not end. */
    private var stallWatch: Job? = null

    /** How long the buffer has been nearly empty while playing; draining is a stall that has not happened yet. */
    private var lowBufferMs = 0L

    /** When the stream first played, so the filling of the buffer at the start is not mistaken for draining. */
    private var playingSinceMs = 0L

    /** Keeps a ladder's tier within what the link carries; null for a stream of one tier. */
    private var tiers: TierController? = null

    /**
     * Picture height (as delivered, which can differ from the size asked for) of each tier by its bitrate, as the player lists
     * them. The bitrate (BANDWIDTH of the master playlist) is the key of a tier everywhere: `PlaybackSource.tierDemand` and
     * `tierSessions` use it too.
     */
    private var tierHeights: Map<Int, Int> = emptyMap()

    /** Bitrate of the tier asked for last; its transcode is the one running now or about to. */
    private var pinnedBitrate: Int? = null

    /** Delivered height of the tier asked for last, for the info panel. */
    private val pinnedHeight: Int? get() = pinnedBitrate?.let { tierHeights[it] }

    /** Bitrates of tiers left behind whose server job still runs, until the current tier has loaded its first segment. */
    private val retired = mutableSetOf<Int>()
    private var slowLoads = SlowLoads()

    /** Waits for the link to recover while a reduced stream plays. */
    private var recovery: Job? = null

    /** Times this title went back to the file's quality. */
    private var returns = 0

    /** Title position and length from the player's: the one place that knows where the playing stream starts. */
    private val time = TitleTime()
    private val trend = BufferTrend()
    private val throughput = ThroughputWatch()

    /** A stream opened to take over from the playing one; see [beginHandover]. */
    private class Handover(
        val trigger: HandoverTrigger?,
        val atMs: Long,
        val source: PlaybackSource,
        val lowering: Boolean,
        val switch: StreamSwitch,
    )

    /** Opening the stream for a hand over. */
    private var handoverJob: Job? = null

    /** The stream queued in the player, until the player has moved on to it. */
    private var queued: Handover? = null

    /** The stream handed over to is not playing yet: no further step to another stream before it does. */
    private var awaitingStart = false

    private val handoverActive: Boolean get() = handoverJob?.isActive == true || queued != null || awaitingStart

    @OptIn(UnstableApi::class)
    private val decoders = object : AnalyticsListener {
        @OptIn(UnstableApi::class)
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            _state.update { it.copy(videoDecoder = decoderName) }
        }

        @OptIn(UnstableApi::class)
        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            _state.update { it.copy(audioDecoder = decoderName) }
        }

        @OptIn(UnstableApi::class)
        override fun onAudioTrackInitialized(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig,
        ) {
            _state.update { it.copy(audioOutput = audioOutput(audioTrackConfig)) }
        }
    }

    /** Media segments of a ladder: tells when a tier has taken over, and when loading falls behind playing. */
    @OptIn(UnstableApi::class)
    private val loads = object : AnalyticsListener {
        @OptIn(UnstableApi::class)
        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            val controller = tiers ?: return
            if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
            val loaded = mediaLoadData.trackFormat?.bitrate?.takeIf { it > 0 } ?: return
            // The first segment of the new tier is here: the old tier's transcode has nothing left to give.
            if (loaded == pinnedBitrate && retired.isNotEmpty()) endRetiredJobs(loaded)
            val playMs = mediaLoadData.mediaEndTimeMs - mediaLoadData.mediaStartTimeMs
            if (mediaLoadData.mediaStartTimeMs != C.TIME_UNSET && mediaLoadData.mediaEndTimeMs != C.TIME_UNSET &&
                playMs > 0 &&
                slowLoads.record(loadEventInfo.loadDurationMs, playMs, SystemClock.elapsedRealtime())
            ) {
                Log.w(
                    TAG,
                    "Two segments in a row loaded slower than they play (${loadEventInfo.loadDurationMs} ms for $playMs ms), measuring the link",
                )
                viewModelScope.launch { checkLink(controller) }
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> onBuffering()

                Player.STATE_READY -> {
                    stallWatch?.cancel()
                    if (awaitingStart) {
                        awaitingStart = false
                        Log.i(TAG, "The stream handed over to plays")
                    }
                    _state.update { it.copy(loading = false) }
                    if (!started) {
                        started = true
                        playingSinceMs = SystemClock.elapsedRealtime()
                        openRetries = 0
                        if (DebugOptions.segmentLog && DebugOptions.probe) {
                            viewModelScope.launch {
                                delay(PROBE_DELAY_MS)
                                probeSegments()
                            }
                        }
                        if (DebugOptions.pauseOnStart) _state.value.player?.playWhenReady = false
                        lowBufferMs = 0
                        source?.let { playback.reportStart(it, position()) }
                    }
                }

                Player.STATE_ENDED -> onEnded()

                else -> Unit
            }
        }

        // The player moved on to the stream queued by a hand over (by playing to its end or by a seek into it).
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            val handover = queued ?: return
            if (mediaItem?.mediaId != _state.value.playback?.handOverId) return
            completeHandover(handover)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            _state.update { it.copy(playWhenReady = playWhenReady) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(playing = isPlaying) }
            if (started) source?.let { playback.reportProgress(it, position()) }
        }

        // Report a seek at once: if the app is killed before the next periodic report,
        // the server would otherwise keep the position from before the jump.
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                lastSeekMs = SystemClock.elapsedRealtime()
            }
            if (reason == Player.DISCONTINUITY_REASON_SEEK && started) {
                source?.let {
                    playback.reportProgress(it, position())
                }
            }
        }

        // Nixie (rule 10): the first frame ends the open's timing.
        override fun onRenderedFirstFrame() {
            nixieTiming?.firstFrame()
            PlayerReturn.app.firstFrame() // Nixie (TV-S12): the way back's line
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (tiers == null) startTiers(tracks)
            if (tracksPending) tracksPending = !applyTracks()
        }

        @Suppress("ReturnCount") // Nixie (TV 1.1, D): a failed Silo stream's way out (nixieSiloRecovers)
        override fun onPlayerError(error: PlaybackException) {
            // A stream queued for a hand over that fails does not end the playing one: it goes on to its end, and an error of
            // its own shows again. Anything else of a hand over is given up, and the error is handled as before.
            if (queued != null && !awaitingStart) {
                Log.w(TAG, "The hand over failed, the playing stream goes on", error)
                dropHandover(restore = true)
                _state.value.player?.prepare()
                return
            }
            if (handoverActive) {
                Log.w(TAG, "Playback failed during a hand over, giving it up", error)
                dropHandover(restore = false)
            }
            val current = source
            // Some fMP4 segments from the server start at a negative time, which Media3 cannot read.
            if (current != null && current.fmp4Segments && segments == null && error.errorCode in FMP4_ERRORS) {
                Log.w(TAG, "Reading fMP4 segments failed, asking for MPEG-TS", error)
                segments = HlsSegments.Ts
                reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex)
                return
            }
            // While the TV changes picture mode it drops the audio link for a moment, which kills the AudioTrack,
            // and Fire TV's decoder can refuse the new video surface. A fresh player plays on once the switch is over.
            // Preparing the old one again can leave it stuck.
            val player = _state.value.player
            if (player != null && error.isOutputFailure() && outputRecoveries < MAX_OUTPUT_RECOVERIES) {
                outputRecoveries++
                Log.w(TAG, "Output failed, opening again ($outputRecoveries)", error)
                _state.update { it.copy(loading = true) }
                viewModelScope.launch {
                    delay(OUTPUT_RECOVERY_DELAY_MS)
                    if (_state.value.player === player) {
                        reopen(
                            audio = _state.value.audioIndex,
                            subtitle = _state.value.subtitleIndex,
                        )
                    }
                }
                return
            }
            // The tiers of a ladder: a segment that did not come in time is tried again, and the link is measured, before it
            // is an error. A move to another tier waits for that measurement.
            val controller = tiers
            if (controller != null && player != null && error.errorCode in LINK_ERRORS &&
                linkRetries < MAX_LINK_RETRIES
            ) {
                linkRetries++
                Log.w(TAG, "A segment did not come in time, trying again ($linkRetries)", error)
                viewModelScope.launch { checkLink(controller) }
                player.prepare()
                return
            }
            // A link too slow for the stream ends in a timeout or a closed connection: a smaller stream first.
            // Nixie (tv-1.0.1): the original, which plays because the server refused anything smaller, is tried again where
            // it was, a few times, before it is an error (retryOriginal).
            if (error.errorCode in LINK_ERRORS && (lowerQuality() || retryOriginal(current, error))) {
                Log.w(TAG, "The link failed the stream, trying a smaller one or the original again", error)
                return
            }
            if (nixieSiloRecovers(error)) return // Nixie (TV 1.1, D): a Silo stream's link, once per session
            Log.w(TAG, "Playback failed", error)
            source?.let { playback.reportStopped(it, currentPositionMs(), failed = true) }
            fail(error.failureCode(), onDevice = error.isDeviceFailure())
        }
    }

    init {
        // A video ends the music; it does not come back on its own afterwards.
        musicPlayback.pause()
        viewModelScope.launch {
            settings.settings.collect { profile ->
                policy = profile.playback.segmentPolicy
                _state.update {
                    it.copy(
                        seekBackMs = profile.playback.seekBack.ms,
                        seekForwardMs = profile.playback.seekForward.ms,
                        subtitleStyle = profile.subtitleStyle,
                        matchFrameRate = profile.playback.matchFrameRate,
                        skipHideMs = profile.playback.skipButtonHide.ms,
                        upNextCollapseMs = profile.playback.upNextCollapse.ms,
                        askStill = profile.playback.askStillWatching,
                    )
                }
            }
        }
        load()
        // Nixie: the user's autoplay setting, known before the title ends.
        if (serverPreferences.preferences.value == null) viewModelScope.launch { serverPreferences.refresh() }
    }

    fun load() {
        fileAudioDecoded = null
        outputRecoveries = 0
        qualitySteps = 0
        linkRetries = 0
        openRetries = 0
        returns = 0
        smallerRefusedShown = false
        stalls.clear()
        val selection = trackSelections.get(itemId)
        versionId = selection?.versionId
        // A choice made on the detail page wins; "off" there is sent as -1 so the server does not pick one.
        open(
            startMs = startOverride,
            audio = selection?.audio,
            subtitle = selection?.let { it.subtitle ?: NO_SUBTITLE },
            fromLastTitle = selection == null,
            snapStart = true,
        )
        startOverride = null
    }

    /**
     * [startMs] null: the saved resume point (or 0 for "from start"). [snapStart]: the start comes from outside the player, so it may begin at
     * the file's seek point before it (see [StreamRequest.snapStart]); not for a reopen or a retry.
     * [fromLastTitle]: no tracks were chosen for this title, so the last title's may be taken over.
     */
    private fun open(
        startMs: Long?,
        audio: Int?,
        subtitle: Int?,
        fromLastTitle: Boolean = false,
        retry: Boolean = false,
        snapStart: Boolean = false,
    ) {
        nixieLastOpen = StandbyOpen(startMs, audio, subtitle, fromLastTitle, snapStart) // Nixie (TV-S8)
        nixieTiming = StartTiming("Playback start") // Nixie (rule 10)
        opening?.cancel()
        opening = viewModelScope.launch {
            releasePlayer()
            closeLogShare()
            _state.update {
                it.copy(
                    loading = true,
                    failed = false,
                    failedOnDevice = false,
                    failureCode = null,
                    failureNote = null,
                    trackPanel = null,
                )
            }
            try {
                val item = _state.value.details ?: details.details(itemId).let { loaded ->
                    // The file the detail page showed, else the one picked for the title or show.
                    // Nixie (TV 1.0.2, Silo): a single file with an id of its own is asked for by it.
                    if (versionId == null) versionId = versions.choose(loaded)?.id ?: loaded.fileId
                    loaded.forVersion(versionId)
                }.also { d ->
                    _state.update { it.copy(details = d) }
                    loadExtras(d)
                }
                nixieTiming?.mark("details") // Nixie (rule 10)
                val start = startMs ?: if (fromStart) 0 else item.item.resumePositionMs
                val preferences = if (fromLastTitle) {
                    serverPreferences.preferences.value ?: serverPreferences.refresh()
                } else {
                    null
                }
                val remembered = preferences?.let {
                    rememberedTracks(
                        settings.current().showTracks[item.showKey()],
                        it,
                        item.tracks,
                    )
                }
                // Nixie (TV 1.1.1): nothing kept for the show: the profile's subtitles on or off (KeptSubtitles), only
                // while "Remember subtitle choice" is on (the review).
                val kept = settings.current().nixieSubtitles
                    .takeIf { fromLastTitle && remembered?.subtitle == null }
                    .ifKept(preferences)
                PlayerReturn.app.asked() // Nixie (TV-S12): counted on a way back
                val wanted = remembered?.subtitle ?: kept.subtitleIn(item.tracks) ?: subtitle
                // Nixie (TV 1.5.4): what a kept picture subtitle came to in the last episode is not asked twice (PictureAsks)
                val wantedTrack = item.tracks?.subtitles?.firstOrNull { it.index == wanted }
                playback.nixiePictures.opens(itemId, item.showKey(), wantedTrack, kept = fromLastTitle)
                val opened = playback.open(
                    itemId,
                    start,
                    remembered?.audio ?: audio,
                    wanted,
                    segments,
                    versionId,
                    reuse = retry,
                )
                source = opened
                nixieTiming?.mark("server answer") // Nixie (rule 10)
                // Nixie (tv-1.0.1): the link wanted a smaller stream and the server refused it: said once per title.
                if (opened.smallerRefused && !smallerRefusedShown) {
                    smallerRefusedShown = true
                    viewModelScope.launch { _events.send(UiEvent.Toast(R.string.nixie_smaller_refused)) }
                }
                nixieSubtitlesOf(opened)
                // Nixie (TV 1.1, D): a Silo stream may start mid-title (the player starts in its time); Silo's asks
                time.startAt(playback.nixieSilo.offsetMs(opened))
                nixieSiloListen(opened)
                val request = streamRequest(opened, start - time.offsetMs).copy(snapStart = snapStart)
                val playback = GlacierPlayer.create(context, request)
                PlayerReturn.app.prepared() // Nixie (TV-S12): counted on a way back
                val player = playback.player
                player.addListener(listener)
                addDecoderListener(player)
                // Nixie (TV-S8): back from the background, the title waits paused where it was.
                player.playWhenReady = !nixieStartPaused
                nixieStartPaused = false
                tracksPending = true
                _state.update {
                    it.copy(
                        player = player,
                        playback = playback,
                        method = opened.method,
                        audioTracks = opened.audioTracks,
                        subtitles = opened.subtitles,
                        audioIndex = opened.audioIndex,
                        subtitleIndex = opened.subtitleIndex,
                        imageHeaders = opened.headers,
                        file = opened.file,
                    )
                }
                startTicker()
                watchRecovery()
                if (!opened.live && opened.ladder == null) {
                    // A transcode takes its time to start: a 4K source needs well over 20 s before the first segment.
                    watchStartup(
                        player,
                        if (opened.method == PlaybackMethod.DirectPlay) STARTUP_MS else TRANSCODE_STARTUP_MS,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Right after a step down the link is still full of the old stream: the server's answer may be late.
                // Nixie (tv-1.0.1): also an open of the original again after the link failed it (retriesOpen).
                if (retriesOpen(e)) {
                    openRetries++
                    Log.w(TAG, "Opening the smaller stream failed, trying again ($openRetries)", e)
                    delay(OPEN_RETRY_DELAY_MS)
                    open(startMs, audio, subtitle, fromLastTitle, retry = true)
                    return@launch
                }
                Log.w(TAG, "Opening playback failed", e)
                fail(e.javaClass.simpleName, onDevice = false, note = serverNote(e))
            }
        }
    }

    /**
     * Nixie (TV 1.1, D): what Silo's playback asks of the player for the play that shows: open it again where it stands
     * (Silo ended its session, or its link runs out: the reopen carries the session over, a replan or a new start), paused
     * when it was; or the stream's fresh headers.
     */
    // Nixie (TV 1.1, D): the listener of Silo's asks, from the first Silo play on (a Jellyfin title never starts one)
    private var nixieSiloAsks: Job? = null

    private fun nixieSiloReanchors(target: Long): Boolean {
        if (!playback.nixieSilo.reanchors(source, target)) return false
        reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex, at = target)
        return true
    }

    private fun nixieSiloListen(opened: PlaybackSource) {
        if (nixieSiloAsks != null || !playback.nixieSilo.plays(opened)) return
        nixieSiloAsks = viewModelScope.launch { playback.nixieSilo.asks.collect(::nixieSiloAsk) }
    }

    private fun nixieSiloAsk(ask: SiloPlayAsk) {
        if (closing || source?.playSessionId != ask.sessionId) return
        when (ask) {
            is SiloPlayAsk.Headers -> _state.value.playback?.nixieRefreshHeaders(ask.headers)

            is SiloPlayAsk.Reopen -> {
                Log.i(TAG, "Silo's play asks to open the title again where it stands (${ask.why})")
                nixieStartPaused = _state.value.player?.playWhenReady == false
                reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex)
            }
        }
    }

    /**
     * Nixie (TV 1.1, D): a Silo stream that answers an HTTP error (its link ran out, Silo ended the session) is opened
     * again where it was, once per session: a failure replan, or a new start when Silo ended it. Never the error's
     * address in the log (it carries the stream's signed reference).
     */
    private fun nixieSiloRecovers(error: PlaybackException): Boolean {
        if (error.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) return false
        if (!playback.nixieSilo.recovers(source)) return false
        Log.w(TAG, "The Silo stream answered ${error.failureCode()}: opening it again where it was")
        _state.update { it.copy(loading = true) }
        // Nixie (TV 1.1.1): paused when it failed (Silo ended a long pause's session), it opens again paused: only the
        // viewer's Play plays it, as desktop 1.12.2's paused-show fix
        nixieStartPaused = _state.value.player?.playWhenReady == false
        reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex)
        return true
    }

    /** Nixie (TV 1.0.2, Silo; TV 1.1, D): what the server said, in words, for the failure card; null for any other. */
    private fun serverNote(e: Exception): Pair<Int, List<Any>>? = when {
        e is ServerBusyException -> NixieServerBusy.message(e)
        e is PlaybackUnavailableException -> R.string.nixie_server_over_limit to emptyList()
        e is SiloPlayRefused -> SiloPlayNotes.note(e)
        else -> null
    }

    /** The player's request for a stream of the title that [opened] describes, to play from [start]. */
    private suspend fun streamRequest(opened: PlaybackSource, start: Long) = StreamRequest(
        url = opened.url,
        isHls = opened.isHls,
        headers = opened.headers,
        startPositionMs = start,
        playlist = opened.ladder,
        patient = opened.isHls && !opened.live,
        title = true,
        // The tier the link carries; Media3 takes the one this estimate allows.
        startBitrate = opened.streamBitrate?.let { it * 110L / 100 }?.toInt(),
        subtitles = opened.subtitles
            .filter { it.delivery == SubtitleDelivery.External && it.url != null }
            .map { SideloadedSubtitle(it.track.index, it.url!!, it.track.codec, it.track.language) },
        setup = playback.device.playbackSetup(settings.current().playback, playback.iec61937),
        audio = titleAudio(opened),
    )

    /**
     * The audio of a title that may alternate between the file and a transcode (a transcode that only the link made, or the
     * file itself), so the player keeps one output path across its streams; null for Live TV and for a title that always plays
     * as a transcode.
     */
    private fun titleAudio(opened: PlaybackSource): TitleAudio? {
        if (opened.live || !(opened.fileFitsDevice || opened.method == PlaybackMethod.DirectPlay)) return null
        val track = opened.audioTracks.firstOrNull { it.index == opened.audioIndex }
        return TitleAudio(track?.codec, track?.profile, fileAudioDecoded, channels = track?.channels) // Nixie: channels
    }

    /** Nixie (TV 1.4, Silo): Silo's own seek previews, read behind the first frame (Jellyfin's come with the details). */
    private fun loadSiloPreviews(id: UUID) {
        viewModelScope.launch {
            val previews = playback.siloTrickplay(id, versionId) ?: return@launch
            _state.update { s ->
                val d = s.details?.takeIf { it.item.id == id } ?: return@update s
                s.copy(details = d.copy(trickplay = previews))
            }
        }
    }

    /** Segments and the neighbouring episodes; playback does without them when they fail. */
    private fun loadExtras(item: ItemDetails) {
        val id = item.item.id
        countForStill(item)
        if (item.trickplay == null) loadSiloPreviews(id) // Nixie (TV 1.4, Silo)
        viewModelScope.launch {
            val segments = playback.segments(id)
                // Nixie: the chapters' and a learned skip for what the server has none of; online ones arrive later.
                .let { skips.withLocalSources(item, it, policy) }
            if (id == itemId) _state.update { it.copy(segments = segments) }
            val online = skips.lookupOnline(item, segments, policy)
            if (online.isNotEmpty() && id == itemId) {
                _state.update {
                    it.copy(
                        segments = SkipSources.withOnline(it.segments, online, SkipChain.wanted(policy)),
                    )
                }
            }
        }
        val showId = item.seriesId
        if (item.item.kind == ItemKind.Episode && item.cast.isEmpty() && showId != null) {
            viewModelScope.launch {
                try {
                    val cast = details.details(showId).cast
                    if (id == itemId) _state.update { it.copy(seriesCast = cast) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Loading the show's cast failed", e)
                }
            }
        }
        val queueSource = queueOf
        if (queueSource != null) {
            viewModelScope.launch {
                try {
                    val list = queue ?: details.videoQueue(queueSource).also { queue = it }
                    val neighbours = details.neighboursIn(list, id)
                    if (id == itemId) _state.update { it.copy(previous = neighbours.previous, next = neighbours.next) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Loading the video queue failed", e)
                }
            }
            return
        }
        val seriesId = item.seriesId ?: return
        if (item.item.kind != ItemKind.Episode) return
        viewModelScope.launch {
            // Nixie (TV 1.4, desktop 1.14.0): a list that comes late still gives the episode its Next.
            val neighbours = loadWithRetries(
                NEIGHBOUR_RETRY_MS,
                onFailure = { Log.w(TAG, "Loading neighbouring episodes failed", it) },
            ) { details.neighbours(seriesId, id) } ?: return@launch
            if (id == itemId) _state.update { it.copy(previous = neighbours.previous, next = neighbours.next) }
        }
    }

    /** The skip button: jumps past the segment; skipping credits that run to the end starts the next episode. */
    fun skipSegment() {
        val segment = _progress.value.skip ?: return
        learner.appSkip(segment, SystemClock.elapsedRealtime()) // Nixie: the app's own skip teaches nothing
        val next = _state.value.next
        val duration = _progress.value.durationMs
        if (next != null && duration > 0 && segment.endMs >= duration - END_TOLERANCE_MS) {
            switchTo(next, watched = true)
        } else {
            seekTo(segment.endMs)
        }
        _progress.update { it.copy(skip = null) }
    }

    // Nixie (TV 1.1.1): the Skip pill's X, and Back over it: the pill goes for the rest of its segment (SkipClosed).
    private val nixieSkipClosed = SkipClosed()

    fun nixieHideSkip() {
        nixieSkipClosed.close(itemId, _progress.value.skip ?: return)
        _progress.update { it.copy(skip = null) }
    }

    /** Moving on to the next episode counts the current one as watched. */
    fun playNext() = _state.value.next?.let { switchTo(it, watched = true) }

    fun playPrevious() = _state.value.previous?.let(::switchTo)

    /** "Watch credits". */
    fun dismissUpNext() {
        _state.update { it.copy(upNextDismissed = true) }
        _progress.update { it.copy(upNext = null) }
    }

    private fun onEnded() {
        val state = _state.value
        if (reopenAfterEarlyEnd(state)) return
        val next = state.next?.takeIf { autoPlaysNext() } // Nixie: the server's autoplay setting
        if (next != null && !state.upNextDismissed && policy.upNextAtMs(
                state.segments,
                _progress.value.durationMs,
            ) != null
        ) {
            if (still.due(state.askStill, state.isEpisode, SystemClock.elapsedRealtime())) {
                askStillWatching(next)
            } else {
                stillByItself = true
                switchTo(next)
            }
        } else {
            finish()
        }
    }

    /** Nixie (TV 1.4): "Still watching?" counts the episode that plays now. */
    private fun countForStill(item: ItemDetails) {
        if (item.item.kind == ItemKind.Episode) {
            still.episodeStarted(stillByItself, SystemClock.elapsedRealtime())
        } else {
            still.reset()
        }
        stillByItself = false
    }

    /** Nixie (TV 1.4): a stream that ended far from the title's end stopped; it opens again at the same spot (EarlyEnd). */
    private fun reopenAfterEarlyEnd(state: PlayerUiState): Boolean {
        val at = currentPositionMs()
        if (!EarlyEnd.shouldReopen(at, state.details?.item?.runtimeMs, earlyReopens)) return false
        earlyReopens++
        Log.w(TAG, "The stream stopped early, opening it again ($earlyReopens)")
        _state.update { it.copy(loading = true) }
        reopen(audio = state.audioIndex, subtitle = state.subtitleIndex, at = at)
        return true
    }

    /** Nixie (TV 1.4): the episode ended and the rule says ask: nothing plays until Continue; nobody answers, it stops. */
    private fun askStillWatching(next: MediaItem) {
        _state.update { it.copy(stillAsking = true) }
        stillJob?.cancel()
        stillJob = viewModelScope.launch {
            delay(still.limits.promptMs)
            finish()
        }
        stillNext = next
    }

    private var stillNext: MediaItem? = null

    /** Any press in the player: the rule hears of it. */
    fun nixieStillInput() = still.input(SystemClock.elapsedRealtime())

    /** "Continue": the next episode plays now and the count starts again. */
    fun stillContinue() {
        val next = stillNext ?: return
        stillJob?.cancel()
        stillNext = null
        still.continued(SystemClock.elapsedRealtime())
        stillByItself = true
        switchTo(next)
    }

    /** Stops this title and plays [item] from its resume point, with the tracks chosen for it (or the server's). */
    private fun switchTo(item: MediaItem, watched: Boolean = false) {
        source?.let { playback.reportStopped(it, currentPositionMs(), watched = watched) }
        source = null
        itemId = item.id
        fromStart = false
        segments = null
        outputRecoveries = 0
        earlyReopens = 0
        autoSkipped.clear()
        nixieSkipClosed.clear() // Nixie (TV 1.2): the closed Skip pills were the last title's
        _state.update {
            it.copy(
                details = null,
                segments = emptyList(),
                previous = null,
                next = null,
                seriesCast = emptyList(),
                upNextDismissed = false,
                stillAsking = false,
                chaptersOpen = false,
                trackPanel = null,
                infoOpen = false,
            )
        }
        _progress.value = PlayerProgress()
        val selection = trackSelections.get(item.id)
        versionId = selection?.versionId
        open(
            startMs = item.resumePositionMs,
            audio = selection?.audio,
            subtitle = selection?.let { it.subtitle ?: NO_SUBTITLE },
            fromLastTitle = selection == null,
            snapStart = true,
        )
    }

    fun openTracks(kind: TrackKind) = _state.update { it.copy(trackPanel = kind, chaptersOpen = false) }

    fun closeTracks() = _state.update { it.copy(trackPanel = null) }

    fun openChapters() = _state.update { it.copy(chaptersOpen = true, trackPanel = null) }

    fun closeChapters() = _state.update { it.copy(chaptersOpen = false) }

    fun openInfo() = _state.update { it.copy(infoOpen = true, chaptersOpen = false, trackPanel = null) }

    fun closeInfo() = _state.update { it.copy(infoOpen = false) }

    /** The server's transcoder for what plays now; null for direct play or when the server does not say. */
    suspend fun transcodeStatus(): TranscodeStatus? =
        source?.takeIf { it.method != PlaybackMethod.DirectPlay }?.let { playback.transcodeStatus(it) }

    fun playChapter(chapter: Chapter) {
        seekTo(chapter.startMs)
        closeChapters()
    }

    /** Applies at once: switched in the player when the stream has the track, else the server sends a new stream. */
    fun pickAudio(index: Int, label: String) {
        val current = source ?: return
        _state.update { it.copy(trackPanel = null, audioIndex = index) }
        remember(audio = index, subtitle = _state.value.subtitleIndex)
        toast(R.string.track_audio_set, label)
        val ordinal = current.audioOrdinal(index)
        val player = _state.value.player
        if (current.allAudioInStream && ordinal != null && player != null) {
            TrackControl.selectAudio(player, ordinal)
            source = current.copy(audioIndex = index)
            playback.reportProgress(current.copy(audioIndex = index), position())
        } else {
            reopen(audio = index, subtitle = _state.value.subtitleIndex)
        }
    }

    fun pickSubtitle(index: Int?, label: String) {
        val current = source ?: return
        val from = current.subtitles.firstOrNull { it.track.index == _state.value.subtitleIndex }?.delivery
        val to = current.subtitles.firstOrNull { it.track.index == index }?.delivery
        _state.update { it.copy(trackPanel = null, subtitleIndex = index) }
        // Nixie (TV 1.5.2): a burned-in pick is kept (for the title, the show and the profile) once the new stream
        // shows it (nixieSubtitlesOf): one the server won't burn in is not asked for again on every next episode.
        // TV 1.5.4: so is one looked for inside the played file, once the player found it there (nixieFilePicture).
        if (to == SubtitleDelivery.BurnIn || current.nixieInFile(index)) {
            nixiePicked = index
        } else {
            nixiePicked = null
            remember(audio = _state.value.audioIndex, subtitle = index)
            // Nixie (TV 1.1.1): kept for the profile's next titles (KeptSubtitles).
            nixieKeepSubtitles(current.subtitles.firstOrNull { it.track.index == index }?.track?.toKey())
        }
        toast(R.string.track_subtitles_set, label)
        // Burned-in subtitles are part of the picture: adding, changing or removing them needs a new stream.
        if (from == SubtitleDelivery.BurnIn || to == SubtitleDelivery.BurnIn) {
            reopen(audio = _state.value.audioIndex, subtitle = index)
        } else {
            source = current.copy(subtitleIndex = index)
            if (!applyTracks()) tracksPending = true // Nixie (TV 1.5.4): the player's tracks may still be coming
            playback.reportProgress(current.copy(subtitleIndex = index), position())
        }
    }

    /**
     * Playback ran dry while playing (not at the start, not after a jump). Twice within a minute and a half,
     * or once for [LONG_STALL_MS], the stream is more than the link carries: the next one asks for less.
     */
    private fun onBuffering() {
        val player = _state.value.player ?: return
        if (!started || !player.playWhenReady) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastSeekMs < SEEK_BUFFERING_MS) return
        // A stream is on its way in: waiting for it at the point of the hand over is no stall of the link. It gets the time a
        // new stream gets at the start, then the title is opened again.
        queued?.takeIf { !awaitingStart }?.let { handover ->
            if (currentPositionMs() >= handover.atMs - HANDOVER_EDGE_MS && stallWatch?.isActive != true) {
                val timeout = if (handover.source.method == PlaybackMethod.DirectPlay) {
                    STARTUP_MS
                } else {
                    TRANSCODE_STARTUP_MS
                }
                Log.i(TAG, "Waiting for the stream handed over to, up to ${timeout / 1000} s")
                stallWatch = viewModelScope.launch {
                    delay(timeout)
                    if (queued === handover && _state.value.player === player) {
                        Log.w(TAG, "The stream handed over to did not start, opening the title again")
                        dropHandover(restore = false)
                        reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex)
                    }
                }
            }
            return
        }
        if (handoverActive) return
        // Tiers: a stall may be the link or the server. A move costs a new transcode (about 16 s), so only a measurement that
        // says the link does not carry the tier moves it; a new stream is for a title that has none.
        tiers?.let { controller ->
            Log.w(TAG, "Stalled at tier ${controller.bitrate / 1000} kbit/s, measuring the link")
            viewModelScope.launch { checkLink(controller) }
            return
        }
        noteStall(now, wait = true)
    }

    /** One stall, or a buffer that ran down to nothing; [wait]: one that does not end is acted on after [LONG_STALL_MS]. */
    private fun noteStall(now: Long, wait: Boolean) {
        if (stalls.record(now)) {
            lowerQuality()
            return
        }
        if (!wait) return
        stallWatch?.cancel()
        stallWatch = viewModelScope.launch {
            delay(LONG_STALL_MS)
            if (_state.value.player?.playbackState == Player.STATE_BUFFERING) lowerQuality()
        }
    }

    /**
     * The buffer tells before a stall does: a stream that takes more than the link carries drains it. Seconds
     * of nearly nothing ahead, after the buffer had its time to fill, count as a stall; a buffer that
     * holds up leaves the quality alone.
     */
    private fun watchBuffer(player: ExoPlayer) {
        val now = SystemClock.elapsedRealtime()
        val ahead = player.bufferedPosition - player.currentPosition
        // A ladder: the server hands out segments about as fast as they play, so the buffer is small by nature.
        if (tiers != null) return
        // Near the point of a hand over the playing stream's buffer ends there by design.
        if (handoverActive) {
            trend.clear()
            throughput.clear()
            lowBufferMs = 0
            return
        }
        // Faster than the trend: the bytes loaded per second against what the stream asks. A file played as it is has no
        // ladder to follow the link, and Media3's own estimate does not move during its one long transfer.
        val playback = _state.value.playback
        val streamBps = (source?.streamBitrate ?: source?.file?.bitrate)?.toLong() ?: 0L
        if (playback != null && started && player.isPlaying && now - playingSinceMs > THROUGHPUT_SETTLE_MS &&
            now - lastSeekMs > THROUGHPUT_SETTLE_MS
        ) {
            val rate = playback.downloadRate(ThroughputWatch.WINDOW_MS)
            val full = ahead >= playback.maxBufferMs - ThroughputWatch.FULL_MARGIN_MS
            if (throughput.check(now, player.isLoading, rate, streamBps, full)) {
                Log.w(
                    TAG,
                    "The link loads ${rate / 1000} kbit/s, the stream asks ${streamBps / 1000} kbit/s, ${ahead / 1000} s buffered",
                )
                lowerQuality(HandoverTrigger.Throughput, linkBps = rate.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                return
            }
        } else {
            throughput.clear()
        }
        val settled = started && now - playingSinceMs > BUFFER_SETTLE_MS && now - lastSeekMs > BUFFER_SETTLE_MS
        // Loading, and yet the buffer shrinks: the link is slower than the stream. Seen long before a stall, so the way to
        // the smaller stream can run from the buffer.
        if (settled && player.isPlaying) {
            if (trend.record(now, ahead, player.isLoading)) {
                Log.w(TAG, "The buffer fell while loading, ${ahead / 1000} s left")
                lowerQuality(HandoverTrigger.Draining)
                return
            }
        } else {
            trend.clear()
        }
        when {
            !settled || !player.isPlaying || ahead >= BUFFER_RECOVERED_MS -> lowBufferMs = 0

            ahead < BUFFER_LOW_MS -> {
                lowBufferMs += TICK_MS
                if (lowBufferMs >= BUFFER_DRAIN_MS) {
                    lowBufferMs = 0
                    Log.w(TAG, "Buffer is down to ${ahead / 1000} s")
                    noteStall(now, wait = false)
                }
            }
        }
    }

    /**
     * A reduced stream goes back to the file's quality when the link has recovered: measured again every
     * few minutes while the buffer is full, since the measurement then costs no picture.
     */
    private fun watchRecovery() {
        recovery?.cancel()
        val current = source ?: return
        if (nixieSiloWatchUp(current)) return // Nixie (TV 1.1.1): a Silo rung goes back up by a replan
        // A ladder: every test moves the window of tiers, no new stream.
        if (current.ladder != null && !current.live) {
            recovery = viewModelScope.launch {
                while (isActive) {
                    delay(RECOVERY_CHECK_MS)
                    val player = _state.value.player ?: return@launch
                    if (settings.settings.value.playback.maxBitrate != MaxBitrate.Auto) return@launch
                    if (!player.isPlaying) continue
                    tiers?.let { checkLink(it, current) }
                }
            }
            return
        }
        val wanted = current.file?.bitrate ?: return
        val streamBitrate = current.streamBitrate ?: return
        val reduced = streamBitrate < wanted
        if (current.live || current.ladder != null) return
        // Nixie (tv-1.0.1): the server refused anything smaller than the file: no step down to measure for.
        if (current.smallerRefused) return
        // The file as it is: only a step down is possible. A reduced stream: only the way back.
        if (if (reduced) {
                returns >= MAX_RETURNS
            } else {
                qualitySteps >= MAX_QUALITY_STEPS ||
                    streamBitrate <= StreamBudget.FLOOR
            }
        ) {
            return
        }
        recovery = viewModelScope.launch {
            while (isActive) {
                delay(RECOVERY_CHECK_MS)
                val player = _state.value.player ?: return@launch
                if (settings.settings.value.playback.maxBitrate != MaxBitrate.Auto) return@launch
                val ahead = player.bufferedPosition - player.currentPosition
                if (!player.isPlaying || handoverActive ||
                    ahead < if (reduced) HandoverPlanner.RETURN_MIN_BUFFER_MS else RECOVERY_BUFFER_MS
                ) {
                    continue
                }
                val budget = playback.probeBudget() ?: continue
                Log.i(
                    TAG,
                    "The link carries ${StreamBudget.describe(
                        budget,
                    )}, the stream asks ${StreamBudget.describe(streamBitrate)}",
                )
                if (!reduced) {
                    // The measurement before the start is old by now: a link that carries less than the file is no news at a stall.
                    if (StreamBudget.exceeds(streamBitrate, budget) &&
                        lowerQuality(HandoverTrigger.Link, linkBps = budget) &&
                        qualitySteps >= MAX_QUALITY_STEPS
                    ) {
                        return@launch
                    }
                } else if (StreamBudget.returnsTo(wanted, budget)) {
                    val plan = HandoverPlanner.back(ahead, currentPositionMs(), titleDuration())
                    if (plan is HandoverPlan.At) {
                        returns++
                        Log.i(
                            TAG,
                            "The link carries ${StreamBudget.describe(
                                budget,
                            )} again, back to the file's ${StreamBudget.describe(wanted)}",
                        )
                        beginHandover(
                            plan,
                            trigger = null,
                            lowering = false,
                            reason = switchReason(null, linkBps = budget),
                        )
                        return@launch
                    }
                    Log.i(TAG, "Back to the file would have to wait: ${ahead / 1000} s buffered")
                }
            }
        }
    }

    /**
     * Nixie (TV 1.1.1): a Silo play held to a lower rung goes back up when the link has room again. Measured every few
     * minutes while the buffer is full, from what the player's own segment downloads showed (no request of its own: a
     * lower rung is always segments), and moved by a quality replan to the highest rung the link carries, or Silo's own
     * choice when it carries the file. At most [MAX_RETURNS] times a title, like the way back to a file.
     */
    @OptIn(UnstableApi::class) // DefaultBandwidthMeter
    private fun nixieSiloWatchUp(current: PlaybackSource): Boolean {
        if (!playback.nixieSilo.steppedDown(current)) return false
        if (returns >= MAX_RETURNS) return true
        recovery = viewModelScope.launch {
            while (isActive) {
                delay(RECOVERY_CHECK_MS)
                val player = _state.value.player ?: return@launch
                if (settings.settings.value.playback.maxBitrate != MaxBitrate.Auto || source !== current) return@launch
                val ahead = player.bufferedPosition - player.currentPosition
                if (!player.isPlaying || ahead < HandoverPlanner.RETURN_MIN_BUFFER_MS) continue
                val measured = DefaultBandwidthMeter.getSingletonInstance(context).bitrateEstimate
                val budget = StreamBudget.of(measured)
                val rung = playback.nixieSilo.stepUpTo(current, budget) ?: continue
                returns++
                Log.i(TAG, "The link carries ${StreamBudget.describe(budget)} again, up to Silo's $rung")
                playback.nixieKeepBudget(budget)
                val words = if (rung == SiloPlay.AUTO) R.string.player_full_quality else R.string.nixie_player_higher
                _events.send(UiEvent.Toast(words))
                reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex)
                return@launch
            }
        }
        return true
    }

    /** The length of the title, whatever stream plays. */
    private fun titleDuration(): Long = time.duration(_state.value.player?.duration?.coerceAtLeast(0) ?: 0)

    // Nixie: whether the next episode starts by itself: the user's Jellyfin setting decides for a show's episodes (core/data
    // NextEpisodeRule); a playlist's videos keep Glacier's rule.
    private fun autoPlaysNext(): Boolean {
        val episodes = queueOf == null && _state.value.isEpisode
        val server = serverPreferences.preferences.value?.nextEpisodeAutoPlay.takeIf { episodes }
        return NextEpisodeRule.playsByItself(server, policy.upNext)
    }

    // Nixie: desktop Nixie's credits rule (core/data CreditsRule).
    private fun inClosingCredits(positionMs: Long): Boolean =
        CreditsRule.stoppedInClosingCredits(positionMs, titleDuration(), _state.value.segments)

    /**
     * Opens the stream that takes over from the playing one at [HandoverPlan.At.atMs] and queues it in the player, which
     * moves on there without a pause: the playing stream goes on from its buffer while the server starts the new one.
     * [lowering]: a smaller stream, else the file. Nothing is queued when the new stream is not ready in time; the stream
     * that plays then goes on, and after a stall ([trigger]) the title is opened again as it was before hand overs. [reason]
     * is what the info panel tells about it.
     */
    private fun beginHandover(
        plan: HandoverPlan.At,
        trigger: HandoverTrigger?,
        lowering: Boolean,
        reason: SwitchReason,
    ) {
        val player = _state.value.player ?: return
        val handOver = _state.value.playback ?: return
        val before = source ?: return
        val audio = _state.value.audioIndex
        val subtitle = _state.value.subtitleIndex ?: NO_SUBTITLE
        val seekMark = lastSeekMs
        Log.i(
            TAG,
            "Hand over (${trigger ?: "link recovered"}): from ${currentPositionMs() / 1000} s to ${plan.atMs / 1000} s, lead ${plan.leadMs / 1000} s, " +
                "${(player.bufferedPosition - player.currentPosition) / 1000} s buffered",
        )
        handoverJob?.cancel()
        handoverJob = viewModelScope.launch {
            var opened: PlaybackSource? = null
            try {
                opened = playback.open(itemId, plan.atMs, audio, subtitle, segments, versionId)
                val now = currentPositionMs()
                var atMs = plan.atMs
                if (!lowering) atMs = movedToSyncPoint(player, handOver, opened, atMs, now)
                val problem = when {
                    _state.value.player !== player || lastSeekMs != seekMark -> "playback moved on meanwhile"

                    lowering && (opened.streamBitrate ?: 0) >= (before.streamBitrate ?: Int.MAX_VALUE) -> "the server did not give a smaller stream"

                    !HandoverPlanner.stillWorks(
                        lowering,
                        atMs,
                        now,
                    ) -> "the stream took too long to open (${(atMs - now) / 1000} s of the lead left)"

                    else -> null
                }
                if (problem == null && handOver.handOver(atMs, streamRequest(opened, atMs))) {
                    val switch = StreamSwitch(labelOf(before, pinnedHeight), labelOf(opened), reason, atMs)
                    queued = Handover(trigger, atMs, opened, lowering, switch)
                    _state.update { it.copy(switch = switch) }
                    opened = null
                    return@launch
                }
                Log.w(TAG, "Hand over given up: ${problem ?: "the player could not take it"}")
            } catch (e: CancellationException) {
                opened?.let(playback::discard)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Opening the stream for a hand over failed", e)
            }
            opened?.let(playback::discard)
            // A stream that already ran dry has no time to lose: the way it was before hand overs.
            if (trigger == HandoverTrigger.Stalls && _state.value.player === player) {
                reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex)
            }
        }
    }

    /**
     * The way back to the file starts it at a point it can be entered without a pre-roll, if that is near enough: a file that
     * starts between two cue points first decodes and discards up to 40 s, and the switch stalls for seconds. The playing stream
     * must have the data to bridge the extra wait, else the point stays as planned.
     */
    private suspend fun movedToSyncPoint(
        player: ExoPlayer,
        handOver: GlacierPlayback,
        opened: PlaybackSource,
        atMs: Long,
        nowMs: Long,
    ): Long {
        if (opened.method != PlaybackMethod.DirectPlay) return atMs
        val bufferedToMs = nowMs + (player.bufferedPosition - player.currentPosition)
        val limit = HandoverPlanner.syncShiftLimit(bufferedToMs - atMs, handOver.handOverLoadAheadMs)
        if (limit < 0) {
            Log.i(
                TAG,
                "Hand over point stays at $atMs ms: the playing stream has too little buffered beyond it to wait for the file's sync point",
            )
            return atMs
        }
        val point = handOver.syncPointAtOrAfter(streamRequest(opened, atMs), atMs, limit)
        if (point == null) {
            Log.i(TAG, "Hand over point stays at $atMs ms: no sync point of the file within $limit ms is known")
            return atMs
        }
        Log.i(TAG, "Hand over point moved ${point - atMs} ms to the file's sync point at $point ms")
        return point
    }

    /** The player is on the stream handed over to: its positions count from the hand over, and the server hears of it. */
    private fun completeHandover(handover: Handover) {
        val handOver = _state.value.playback ?: return
        val player = handOver.player
        val old = source
        queued = null
        time.startAt(handover.atMs)
        handOver.finishHandOver()
        val opened = handover.source
        source = opened
        // Everything that belonged to the old stream: tiers and their server jobs, the stalls, the buffer's history.
        tiers = null
        tierHeights = emptyMap()
        pinnedBitrate = null
        retired.clear()
        slowLoads = SlowLoads()
        stalls.clear()
        trend.clear()
        lowBufferMs = 0
        playingSinceMs = SystemClock.elapsedRealtime()
        _state.update {
            it.copy(
                method = opened.method,
                audioTracks = opened.audioTracks,
                subtitles = opened.subtitles,
                audioIndex = opened.audioIndex,
                subtitleIndex = opened.subtitleIndex,
                imageHeaders = opened.headers,
                file = opened.file,
                switch = null,
            )
        }
        // Nixie (TV 1.5.2): as at an open: a stream without the subtitle it was asked for is said, and not kept as "off".
        nixieSubtitlesOf(opened)
        Log.i(
            TAG,
            "Handed over at ${handover.atMs / 1000} s to ${opened.method}, ${StreamBudget.describe(
                opened.streamBitrate ?: 0,
            )}",
        )
        if (old != null) playback.reportHandOver(old, opened, position()) else playback.reportStart(opened, position())
        viewModelScope.launch {
            _events.send(
                UiEvent.Toast(if (handover.lowering) R.string.player_lower_quality else R.string.player_full_quality),
            )
        }
        tracksPending = true
        awaitingStart = player.playbackState != Player.STATE_READY
        if (awaitingStart) {
            val timeout = if (opened.method == PlaybackMethod.DirectPlay) STARTUP_MS else TRANSCODE_STARTUP_MS
            stallWatch?.cancel()
            stallWatch = viewModelScope.launch {
                delay(timeout)
                if (awaitingStart && _state.value.player === player) {
                    Log.w(TAG, "The stream handed over to shows no picture after ${timeout / 1000} s")
                    awaitingStart = false
                    if (!lowerQuality()) reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex)
                }
            }
        }
        // The tracks the player knows now are those of the old stream, until the new one is prepared: onTracksChanged brings them.
        watchRecovery()
    }

    /** Gives up a hand over: what is being opened is dropped, and what is queued goes out of the player. */
    private fun dropHandover(restore: Boolean) {
        handoverJob?.cancel()
        handoverJob = null
        queued?.let {
            playback.discard(it.source)
            if (restore) _state.value.playback?.cancelHandOver()
        }
        queued = null
        awaitingStart = false
        _state.update { it.copy(switch = null) }
    }

    /** What the info panel calls [source]; [tierHeight] is the tier a ladder plays now, if it has left the tier it started with. */
    private fun labelOf(source: PlaybackSource, tierHeight: Int? = null): StreamLabel = streamLabel(
        source.method,
        if (source.ladder != null) tierHeight ?: source.pictureHeight else source.pictureHeight,
    )

    /**
     * Debug: asks the server for the next segments of the playing tier all at once and logs when each answers. If they answer
     * together, the wait is a fixed delay per request and loading ahead in parallel would fill the buffer; if one after the
     * other, the server hands them out at its own pace.
     */
    private suspend fun probeSegments() {
        val current = source ?: return
        val player = _state.value.player ?: return
        val variant = current.ladder?.lines()?.firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return
        // The player is read on the main thread, the requests run on another.
        val ahead = (time.position(player.bufferedPosition) / PROBE_SEGMENT_MS).toInt()
        // Old segments exist already: how fast they are handed out tells the server's own delay per request.
        val next = if (DebugOptions.probeOld) maxOf(0, ahead - PROBE_OLD_BEHIND) else ahead
        val buffered = player.bufferedPosition - player.currentPosition
        try {
            withContext(Dispatchers.IO) {
                fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
                    current.headers.forEach { (name, value) -> setRequestProperty(name, value) }
                    connectTimeout = 15_000
                    readTimeout = 60_000
                }
                val segments = open(variant).run { inputStream.bufferedReader().use { it.readLines() } }
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                val base = URI(variant)
                val t0 = SystemClock.elapsedRealtime()
                Log.i(
                    "Probe",
                    "asking for ${if (DebugOptions.probeOld) "old " else ""}segments $next to ${next + PROBE_COUNT - 1} at once, buffered $buffered ms",
                )
                coroutineScope {
                    (0 until PROBE_COUNT).map { k ->
                        async {
                            val connection = open(base.resolve(segments[next + k]).toString())
                            val code = connection.responseCode
                            val answered = SystemClock.elapsedRealtime() - t0
                            val bytes = connection.inputStream.use { it.readBytes().size }
                            Log.i(
                                "Probe",
                                "segment ${next + k}: answered after $answered ms, ${bytes / 1024} KiB, done after ${SystemClock.elapsedRealtime() - t0} ms (code $code)",
                            )
                        }
                    }.awaitAll()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A debug aid: whatever goes wrong with it must not end the playback.
            Log.w("Probe", "failed: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    /**
     * Measures the link once. A title that plays as a ladder only because the link was too slow for the file goes back to the
     * file when the link carries it again (the tier is not raised then: the hand over replaces the ladder). Otherwise the tier
     * moves down when the link does not carry it, or up when the buffer is full and the link has room: with up to two minutes
     * loaded, the run-up of the new transcode does not show.
     */
    private suspend fun checkLink(controller: TierController, current: PlaybackSource? = null) {
        val budget = playback.probeBudget() ?: return
        Log.i(TAG, "The link carries ${StreamBudget.describe(budget)}")
        // The measurement took a while: the stream may have been replaced meanwhile.
        if (tiers !== controller) return
        val now = SystemClock.elapsedRealtime()
        val player = _state.value.player ?: return
        val ahead = player.bufferedPosition - player.currentPosition
        // Only the periodic check goes back to the file ([current] given); a check after a stall or a slow load never does.
        val wanted = current?.file?.bitrate
        if (current != null && wanted != null && HandoverPlanner.backToFile(
                current.fileFitsDevice,
                wanted,
                budget,
                ahead,
                handoverActive,
                returns,
                MAX_RETURNS,
            )
        ) {
            val plan = HandoverPlanner.back(ahead, currentPositionMs(), titleDuration())
            if (plan is HandoverPlan.At) {
                returns++
                Log.i(
                    TAG,
                    "The link carries ${StreamBudget.describe(
                        budget,
                    )} again, back to the file's ${StreamBudget.describe(wanted)}",
                )
                beginHandover(plan, trigger = null, lowering = false, reason = switchReason(null, linkBps = budget))
                return
            }
            Log.i(TAG, "Back to the file would have to wait: ${ahead / 1000} s buffered")
        }
        controller.limitTo(budget, now)?.let {
            pinTier(it)
            return
        }
        controller.raiseTo(budget, player.totalBufferedDuration, now)?.let { pinTier(it) }
    }

    /** Ends the server's jobs of the tiers left behind; [current] is the tier that plays and is never touched. */
    private fun endRetiredJobs(current: Int) {
        val sessions = source?.tierSessions.orEmpty()
        val ended = retired.filter { it != current }
        retired.clear()
        for (bitrate in ended) {
            val id = sessions[bitrate] ?: continue
            Log.i(
                TAG,
                "${tierName(current)} has its first segment, ending the transcode of ${tierName(bitrate)}",
            )
            viewModelScope.launch { playback.stopTierJob(id) }
        }
    }

    /** A tier for the log: its delivered height and bitrate. */
    private fun tierName(bitrate: Int): String = "${tierHeights[bitrate] ?: "?"}p (${bitrate / 1000} kbit/s)"

    /** The tiers of a ladder, once Media3 lists them: the stream starts at the one that fits the budget. */
    @OptIn(UnstableApi::class)
    private fun startTiers(tracks: Tracks) {
        val current = source ?: return
        if (current.ladder == null || DebugOptions.fixedTier) return
        val formats = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { group -> (0 until group.length).map { group.getTrackFormat(it) } }
            .filter { it.bitrate > 0 }
            .distinctBy { it.bitrate }
            .sortedBy { it.bitrate }
        if (formats.size < 2) {
            // None at all: the tracks are still those of the stream just left; the new stream's come with onTracksChanged.
            if (formats.isNotEmpty()) {
                Log.i(
                    TAG,
                    "Video formats listed so far: ${formats.joinToString { "${it.height}p" }}",
                )
            }
            return
        }
        val bitrates = formats.map { it.bitrate }
        val start = bitrates.indexOfLast {
            it <= (current.streamBitrate ?: bitrates.last()) * 105L / 100
        }.coerceAtLeast(0)
        val controller = TierController(
            bitrates,
            formats.map { current.tierDemand[it.bitrate] ?: it.bitrate },
            start,
        )
        tiers = controller
        tierHeights = formats.associate { it.bitrate to it.height }
        slowLoads = SlowLoads()
        Log.i(
            TAG,
            "Tiers ${formats.joinToString {
                "${it.height}p (${it.bitrate / 1000} kbit/s)"
            }}, starting at ${controller.bitrate / 1000}",
        )
        pinTier(controller.bitrate)
    }

    /**
     * Asks the player for the tier of [bitrate]; it switches at the next segment, the buffer already loaded plays on.
     */
    private fun pinTier(bitrate: Int) {
        Log.i(
            TAG,
            "Tier ${bitrate / 1000} kbit/s" + tiers?.reason?.takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty(),
        )
        val before = pinnedBitrate
        // The tier left behind keeps its job until the new one has a segment; one that is asked for again stays.
        if (before != null && before != bitrate) retired += before
        retired -= bitrate
        pinnedBitrate = bitrate
        _state.value.playback?.steer(bitrate)
    }

    /**
     * An open that failed on the network ([e]) is tried again: right after a step down the link is still full of the old
     * stream, and the server's answer may be late. Nixie (tv-1.0.1): also an open of the original again after the link
     * failed it ([retryOriginal]); both within [MAX_OPEN_RETRIES].
     */
    private fun retriesOpen(e: Exception): Boolean =
        e is IOException && openRetries < MAX_OPEN_RETRIES && (qualitySteps > 0 || openRetries > 0)

    /**
     * Nixie (tv-1.0.1): [current] is the original because the server refused anything smaller, and the link failed it
     * ([error]): opened again at the current position after a moment, at most [MAX_OPEN_RETRIES] times for the title.
     * False when that is not the case or the retries are used up.
     */
    private fun retryOriginal(current: PlaybackSource?, error: PlaybackException): Boolean {
        if (current?.smallerRefused != true || openRetries >= MAX_OPEN_RETRIES) return false
        openRetries++
        Log.w(TAG, "The link failed the original, opening it again where it was ($openRetries)", error)
        val player = _state.value.player
        val position = currentPositionMs()
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            delay(OPEN_RETRY_DELAY_MS)
            if (_state.value.player === player) {
                reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex, at = position)
            }
        }
        return true
    }

    /**
     * Nothing smaller can take over from [current], which asks [streamBitrate] of the link. Tiers follow the link by
     * themselves; Live TV has no bitrate to lower. Only "Auto" decides by itself; a chosen cap stays.
     * Nixie (tv-1.0.1): nor a file whose server refused anything smaller (PlaybackSource.smallerRefused).
     */
    private fun nothingToLower(current: PlaybackSource, streamBitrate: Int): Boolean {
        if (current.ladder != null || current.live || current.smallerRefused) return true
        return qualitySteps >= MAX_QUALITY_STEPS || streamBitrate <= StreamBudget.FLOOR ||
            settings.settings.value.playback.maxBitrate != MaxBitrate.Auto
    }

    /**
     * A stream that asks less of the link takes over: handed over in the playing player when its buffer carries the new
     * stream's start (see [HandoverPlanner]), else the title is opened again at the current position. Not while a hand over
     * is on its way. False when there is nothing to lower; true when it is handled, also when it waits for a better moment.
     */
    private fun lowerQuality(trigger: HandoverTrigger = HandoverTrigger.Stalls, linkBps: Int? = null): Boolean {
        if (handoverActive) return true
        stallWatch?.cancel()
        val current = source ?: return false
        val streamBitrate = current.streamBitrate ?: return false
        if (nothingToLower(current, streamBitrate)) return false
        val player = _state.value.player
        val canHand = player != null && started && _state.value.playback?.canHandOver == true &&
            !playback.nixieSilo.plays(current) // Nixie (TV 1.1, D): Silo replans to a lower rung, no hand over
        val plan = if (canHand) {
            HandoverPlanner.lower(
                trigger,
                player.bufferedPosition - player.currentPosition,
                currentPositionMs(),
                titleDuration(),
            )
        } else {
            HandoverPlan.Reopen
        }
        if (plan == HandoverPlan.Wait) {
            Log.i(TAG, "The stream is too much for the link ($trigger), but the title ends soon: leaving it")
            return true
        }
        qualitySteps++
        stalls.clear()
        trend.clear()
        playback.lowerBudget(streamBitrate)
        if (plan is HandoverPlan.At) {
            beginHandover(plan, trigger, lowering = true, reason = switchReason(trigger, linkBps, streamBitrate))
            return true
        }
        Log.i(TAG, "Opening the title again with a smaller stream ($trigger)")
        viewModelScope.launch { _events.send(UiEvent.Toast(R.string.player_lower_quality)) }
        reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex)
        return true
    }

    /** A stream that shows no picture within [timeoutMs] is more than the link carries, too. */
    private fun watchStartup(player: Player, timeoutMs: Long) {
        stallWatch?.cancel()
        stallWatch = viewModelScope.launch {
            delay(timeoutMs)
            if (_state.value.player === player && !started) {
                Log.w(TAG, "No picture after ${timeoutMs / 1000} s")
                lowerQuality()
            }
        }
    }

    /** Opens the title again, at [at] (a position of the title) or where it plays now. */
    private fun reopen(
        audio: Int?,
        subtitle: Int?,
        at: Long? = null,
    ) {
        val position = at ?: currentPositionMs()
        // Nixie (TV 1.1, D): a Silo session is carried over to the next open (a replan), not stopped
        source?.let { if (!playback.nixieSilo.carryOver(it, position)) playback.reportStopped(it, position) }
        source = null
        open(startMs = position, audio = audio, subtitle = subtitle ?: NO_SUBTITLE)
    }

    /** Selects the chosen tracks in Media3; false while its track list is not known yet. */
    private fun applyTracks(): Boolean {
        val player = _state.value.player ?: return false
        val current = source ?: return false
        if (player.currentTracks.isEmpty) return false
        val audio = _state.value.audioIndex
        if (audio != null && current.allAudioInStream) {
            current.audioOrdinal(audio)?.let { TrackControl.selectAudio(player, it) }
        }
        val subtitle = current.subtitles.firstOrNull { it.track.index == _state.value.subtitleIndex }
        when (subtitle?.delivery) {
            // Nixie (TV 1.5.3): a picture subtitle of the played file is found among the player's picture tracks
            SubtitleDelivery.Embedded -> if (current.nixieInFile(subtitle.track.index)) {
                return nixieFilePicture(player, current, subtitle.track.index)
            } else {
                current.subtitleOrdinal(subtitle.track.index)?.let { TrackControl.selectEmbeddedText(player, it) }
            }

            SubtitleDelivery.External -> TrackControl.selectExternalText(player, subtitle.track.index)

            // Off, or burned into the picture: no text track.
            SubtitleDelivery.BurnIn, null -> TrackControl.disableText(player)
        }
        return true
    }

    /**
     * Nixie (TV 1.5.3): the subtitle [index] is a picture one (PGS, VobSub, DVB) of a title whose original file plays
     * ([PlaybackSource.nixieFilePictures]): matched to the picture tracks the player found in the file and selected
     * there ([FilePictureSubtitles]). When the player lists no fitting track, the title opens again with the subtitle
     * asked for as a burn-in (Silo, once per play); when that can't be asked, the title plays without it and the
     * player says so. TV 1.5.4: not on the first track list without it: a list with it may still follow. False until
     * then, so each new list is looked at ([nixieFileWait]).
     */
    private fun nixieFilePicture(
        player: Player,
        current: PlaybackSource,
        index: Int,
    ): Boolean {
        val key = current.playSessionId to index
        val match = FilePictureSubtitles.select(player, current.nixieFilePictures.orEmpty(), index)
        if (match != null) {
            nixieFileWait?.cancel()
            if (nixieFilePictureSaid != key) {
                Log.i(
                    TAG,
                    "Subtitles: read from the file, found by ${match.rule} (${FilePictureSubtitles.counts(player)})",
                )
                playback.nixiePictures.came(itemId, null)
            }
            if (nixieFilePictureSaid != key || nixiePicked == index) nixieKeepShown(_state.value.audioIndex, index)
            nixieFilePictureSaid = key
            return true
        }
        if (nixieFileWait?.isActive == true && nixieFileWaitFor == key) return false
        nixieFileWait?.cancel()
        nixieFileWaitFor = key
        nixieFileWait = viewModelScope.launch {
            // Ready: the file's start is read, so its tracks are known; then a moment for a list on its way.
            while (player.playbackState != Player.STATE_READY) delay(TICK_MS)
            delay(FilePictureSubtitles.LIST_WAIT_MS)
            val now = source ?: return@launch
            val same = now.playSessionId to _state.value.subtitleIndex == key && _state.value.player === player
            if (same) nixieNotInFile(player, now, index)
        }
        return false
    }

    /** Nixie (TV 1.5.4): the player's track lists hold no [index]: a burn-in is asked for, or it is said. */
    private fun nixieNotInFile(
        player: Player,
        current: PlaybackSource,
        index: Int,
    ) {
        tracksPending = false
        Log.w(TAG, "Subtitles: no rule found it in the file (${FilePictureSubtitles.counts(player)})")
        // the last episode's answer: the server can't burn it in, so it isn't asked again (PictureAsks)
        val asks = playback.nixiePictures.way(itemId) != PictureAsks.Way.NotShown
        if (asks && playback.nixieSilo.burnPictures(current)) {
            reopen(audio = _state.value.audioIndex, subtitle = index)
            return
        }
        nixiePicked = null
        source = current.copy(subtitleIndex = null, subtitleNotShown = true)
        _state.update { it.copy(subtitleIndex = null) }
        TrackControl.disableText(player)
        viewModelScope.launch { _events.send(UiEvent.Toast(R.string.nixie_subtitles_not_shown)) }
    }

    /** Nixie (TV 1.5.3): the play and subtitle [nixieFilePicture] last found and logged, once per open. */
    private var nixieFilePictureSaid: Pair<String?, Int>? = null

    /** Nixie (TV 1.5.4): waits for a track list with the subtitle [nixieFileWaitFor] before it counts as not there. */
    private var nixieFileWait: Job? = null
    private var nixieFileWaitFor: Pair<String?, Int>? = null

    /** Nixie (TV 1.5.4): the subtitle [index] is one the player looks for inside the played file. */
    private fun PlaybackSource.nixieInFile(index: Int?): Boolean = nixieFilePictures.orEmpty().any { it.index == index }

    private fun remember(audio: Int?, subtitle: Int?) {
        trackSelections.set(itemId, TrackSelection(audio, subtitle, versionId))
        recordTracks(audio, subtitle)
    }

    /** Nixie (TV 1.1.1): the viewer's pick of subtitles [picked] (null: off), kept for the profile (KeptSubtitles). */
    private fun nixieKeepSubtitles(picked: TrackKey?) {
        // The review (1.1.1): "Remember subtitle choice" off keeps no pick.
        if (!serverPreferences.preferences.value.keepsSubtitles()) return
        viewModelScope.launch { settings.update { it.copy(nixieSubtitles = it.nixieSubtitles.afterPick(picked)) } }
    }

    /**
     * Nixie (TV 1.5.2): what [opened] (the new [source]) shows is kept for the show's next episode, and a burned-in pick
     * of the viewer ([nixiePicked]) for the title and the profile too, now that its stream shows it. When the subtitle
     * asked for is pictures the TV can't read as a file and the server did not burn it in ([PlaybackSource.subtitleNotShown]),
     * the title plays without it and that is said, each time it is asked for; nothing is asked again by itself (the
     * title's subtitles are off from here), and nothing is kept: "off" was not the viewer's choice, and neither is
     * a subtitle that can't be shown one to ask for again at every next episode.
     */
    private fun nixieSubtitlesOf(opened: PlaybackSource) {
        if (opened.subtitleNotShown) {
            nixiePicked = null
            // TV 1.5.5: Silo refused the subtitle itself
            val words = if (opened.nixieSubtitleRefused) {
                R.string.nixie_subtitles_refused
            } else {
                R.string.nixie_subtitles_not_shown
            }
            viewModelScope.launch { _events.send(UiEvent.Toast(words)) }
            return
        }
        // TV 1.5.4: one looked for inside the file is not shown yet: kept once the player found it (nixieFilePicture)
        nixieFilePictureSaid = null
        if (!opened.nixieInFile(opened.subtitleIndex)) nixieKeepShown(opened.audioIndex, opened.subtitleIndex)
    }

    /** Nixie (TV 1.5.2): [subtitle] shows (null: none does): kept for the show, and the viewer's pick for the title too. */
    private fun nixieKeepShown(audio: Int?, subtitle: Int?) {
        val picked = nixiePicked
        nixiePicked = null
        recordTracks(audio, subtitle)
        if (picked != null && picked == subtitle) {
            trackSelections.set(itemId, TrackSelection(audio, picked, versionId))
            nixieKeepSubtitles(source?.subtitles?.firstOrNull { it.track.index == picked }?.track?.toKey())
        }
    }

    /** Nixie (TV 1.5.2): the burned-in subtitle the viewer picked, until the stream opened for it tells whether it shows. */
    private var nixiePicked: Int? = null

    /** What plays now, for the show's next episode ("use the tracks of the last title"). */
    private fun recordTracks(audio: Int?, subtitle: Int?) {
        val current = source ?: return
        val key = _state.value.details?.showKey() ?: return
        val last = LastTracks(
            audio = current.audioTracks.firstOrNull { it.index == audio }?.toKey(),
            subtitle = current.subtitles.firstOrNull { it.track.index == subtitle }?.track?.toKey(),
            subtitlesOff = subtitle == null,
        )
        viewModelScope.launch { settings.update { it.copy(showTracks = it.showTracks + (key to last)) } }
    }

    private fun toast(message: Int, arg: String) {
        viewModelScope.launch { _events.send(UiEvent.Toast(message, listOf(arg))) }
    }

    fun togglePlay() {
        val player = _state.value.player ?: return
        if (player.playWhenReady) player.pause() else player.play()
    }

    /**
     * Nixie (TV 1.2.0, desktop 1.12.4): a pause or play the user asked for from [source]: [play] true plays, false pauses,
     * null toggles; one log line says which and where from (PlayKeys.asked), never the title. False when it changed nothing.
     */
    fun nixiePlayPause(source: PlayKeys.Source, play: Boolean? = null): Boolean {
        val player = _state.value.player ?: return false
        val pause = PlayKeys.pauses(player.playWhenReady, play) ?: return false
        Log.i(TAG, PlayKeys.asked(pause, source))
        if (pause) player.pause() else player.play()
        return true
    }

    fun pause() {
        _state.value.player?.pause()
    }

    /**
     * Nixie (tv-player-4k, TV-S8): the app went to the background (Home, standby, the screensaver). The server learns
     * where the title stands (its transcode ends) and the player is released; [nixieForeground] opens it again. Nothing
     * happens on a screen that is closing or shows a failure.
     */
    fun nixieBackground() {
        if (closing || nixieRestore != null || _state.value.failed) return
        if (_state.value.player == null && opening?.isActive != true) return
        val restore = if (started) {
            StandbyOpen(
                startMs = currentPositionMs(),
                audio = _state.value.audioIndex,
                subtitle = _state.value.subtitleIndex ?: NO_SUBTITLE,
                fromLastTitle = false,
                snapStart = false,
            )
        } else {
            // Not playing yet: the open under way is made again as it was asked for.
            nixieLastOpen ?: return
        }
        opening?.cancel()
        source?.let { playback.reportStopped(it, restore.startMs ?: currentPositionMs()) }
        source = null
        releasePlayer()
        _state.update { it.copy(loading = true, playing = false) }
        nixieRestore = restore
        restore.startMs?.let { Standby.save(nixieSaved, itemId, it) }
        Log.i(
            TAG,
            "In the background: the player is released" + restore.startMs?.let { " at ${it / 1000} s" }.orEmpty(),
        )
    }

    /** Nixie (TV-S8): back in front after [nixieBackground]: the same title, where it stood, paused. False when nothing was released. */
    fun nixieForeground(): Boolean {
        val restore = nixieRestore ?: return false
        nixieRestore = null
        Standby.take(nixieSaved)
        nixieStartPaused = true
        PlayerReturn.app.back() // Nixie (TV-S12): the way back is timed to its first frame
        Log.i(
            TAG,
            "Back in front: opening the title again" + restore.startMs?.let { " at ${it / 1000} s" }.orEmpty() +
                ", paused",
        )
        open(restore.startMs, restore.audio, restore.subtitle, restore.fromLastTitle, snapStart = restore.snapStart)
        return true
    }

    fun seekTo(positionMs: Long) {
        val player = _state.value.player ?: return
        val target = positionMs.coerceIn(0, titleDuration().takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (nixieSiloReanchors(target)) return // Nixie (TV 1.1, D): outside a Silo plan's window: a replan
        when (val to = time.seek(target, queued?.atMs)) {
            // Before where the playing stream begins (after a hand over): it has nothing of that.
            is SeekTarget.Reopen -> {
                reopen(audio = _state.value.audioIndex, subtitle = _state.value.subtitleIndex, at = to.atMs)
                return
            }

            is SeekTarget.Here -> {
                // A stream still being opened for a hand over was planned from where the title played.
                if (handoverJob?.isActive == true) handoverJob?.cancel()
                player.seekTo(to.positionMs)
            }

            // Into the stream waiting to take over: the playback goes there at its start first, which is how it takes over what that
            // has loaded (see GlacierPlayback.enterNext).
            is SeekTarget.Next -> _state.value.playback?.enterNext(to.positionMs) ?: player.seekTo(1, to.positionMs)
        }
        _progress.update { it.copy(positionMs = target) }
    }

    fun seekBy(deltaMs: Long) = seekTo(currentPositionMs() + deltaMs)

    /** "Stop" and Back: report where playback ended, then close. */
    fun stop() = finish()

    /** Once: Back can arrive twice, as a key and as the system's back callback; each would close a screen. */
    private fun finish() {
        if (closing) return
        closing = true
        PlayerReturn.app.dropped() // Nixie (TV-S12)
        // Nixie: stopping inside closing credits that run to the end counts as watched.
        source?.let { currentPositionMs().let { at -> playback.reportStopped(it, at, watched = inClosingCredits(at)) } }
        source = null
        _finished.trySend(Unit)
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            var sinceReport = 0L
            while (isActive) {
                val player = _state.value.player ?: break
                val position = time.position(player.currentPosition)
                val duration = titleDuration()
                // Nixie: the viewer's own skips teach the season's intro.
                _state.value.details?.let { d ->
                    val key = skips.learnedKey(d)
                    learner.sample(
                        itemId,
                        key,
                        position,
                        _state.value.segments,
                        skips.learnSkips,
                        SystemClock.elapsedRealtime(),
                    )
                }
                val segment = policy.active(_state.value.segments, position)
                if (segment != null && policy.action(segment.kind) == SegmentAction.Skip && player.isPlaying) {
                    autoSkip(segment)
                }
                watchBuffer(player)
                val upNext = upNext(position, duration)
                val skipClosed = nixieSkipClosed.hides(itemId, segment) // Nixie (TV 1.1.1)
                _progress.value = PlayerProgress(
                    positionMs = position,
                    durationMs = duration,
                    bufferedMs = time.position(player.bufferedPosition),
                    // The card takes over the credits button.
                    skip = segment?.takeIf {
                        policy.action(it.kind) == SegmentAction.Ask && !(it.kind == SegmentKind.Outro && upNext != null)
                    }?.takeUnless { skipClosed }, // Nixie (TV 1.1.1): closed by the viewer
                    upNext = upNext,
                )
                sinceReport += TICK_MS
                if (sinceReport >= REPORT_INTERVAL_MS && player.isPlaying) {
                    sinceReport = 0
                    source?.let { playback.reportProgress(it, position()) }
                }
                delay(TICK_MS)
            }
        }
    }

    private fun upNext(positionMs: Long, durationMs: Long): UpNextCountdown? {
        val state = _state.value
        if (state.next == null || state.upNextDismissed || state.loading) return null
        val at = policy.upNextAtMs(state.segments, durationMs) ?: return null
        if (positionMs < at) return null
        val remaining = (durationMs - positionMs).coerceAtLeast(0)
        // Nixie: without autoplay the card has no countdown.
        return UpNextCountdown(remaining, (durationMs - at).coerceAtLeast(1), autoPlay = autoPlaysNext())
    }

    /** Once per segment; seeking back into it later plays it. */
    private fun autoSkip(segment: MediaSegment) {
        if (!autoSkipped.add(segment)) return
        learner.appSkip(segment, SystemClock.elapsedRealtime()) // Nixie: the app's own skip teaches nothing
        seekTo(segment.endMs)
        viewModelScope.launch { _events.send(UiEvent.Toast(segment.kind.skippedMessage(), emptyList())) }
    }

    private fun currentPositionMs(): Long = _state.value.player?.let {
        time.position(it.currentPosition)
    } ?: _progress.value.positionMs

    private fun position() = PlaybackPosition(currentPositionMs(), paused = _state.value.player?.isPlaying != true)

    @OptIn(UnstableApi::class)
    private fun addDecoderListener(player: ExoPlayer) {
        player.addAnalyticsListener(decoders)
        player.addAnalyticsListener(loads)
    }

    private fun releasePlayer() {
        ticker?.cancel()
        nixieFileWait?.cancel() // Nixie (TV 1.5.4)
        stallWatch?.cancel()
        recovery?.cancel()
        handoverJob?.cancel()
        handoverJob = null
        queued?.let { playback.discard(it.source) }
        queued = null
        awaitingStart = false
        time.reset()
        trend.clear()
        tiers = null
        pinnedBitrate = null
        retired.clear()
        _state.value.playback?.fileAudioDecoded?.let { fileAudioDecoded = it }
        _state.value.player?.let {
            it.removeListener(listener)
            it.release()
        }
        _state.update {
            it.copy(
                player = null,
                playback = null,
                videoDecoder = null,
                audioDecoder = null,
                audioOutput = null,
                switch = null,
            )
        }
        started = false
    }

    override fun onCleared() {
        PlayerReturn.app.detach(nixieHolder) // Nixie (TV-S12)
        // Leaving without Stop (Home button, process going away) still records the resume point.
        // Nixie: inside closing credits that run to the end it counts as watched.
        source?.let { currentPositionMs().let { at -> playback.reportStopped(it, at, watched = inClosingCredits(at)) } }
        releasePlayer()
        closeLogShare()
    }

    private var logServer: LogServer? = null
    private var sharing: Job? = null

    // Nixie (integration 1): the question was answered for this failure (until the next open or retry).
    private var logAnswered = false

    /**
     * Shows the failure. Nixie (integration 1): the card asks whether to offer the log on the local network, so a
     * phone can fetch it for a report straight from the dialog; nothing is served until Yes ([answerLog]). The log
     * already holds the failure, written just before.
     */
    private fun fail(
        code: String,
        onDevice: Boolean,
        note: Pair<Int, List<Any>>? = null,
    ) {
        _state.update {
            it.copy(
                failed = true,
                failedOnDevice = onDevice,
                failureCode = code,
                failureNote = note,
                loading = false,
                logAsk = !logAnswered && it.logShare == null && !it.logOffline,
            )
        }
    }

    /** Nixie (integration 1): the failure card's answer; Yes offers the log on the local network, No nothing. */
    fun answerLog(yes: Boolean) {
        if (!_state.value.logAsk) return
        logAnswered = true
        _state.update { it.copy(logAsk = false) }
        if (yes && _state.value.failed) shareLog()
    }

    /** The log on the local network while the failure is shown; without a network, where to find it later. */
    private fun shareLog() {
        if (logServer != null || sharing?.isActive == true) return
        sharing = viewModelScope.launch {
            val server = try {
                diagnostics.shareOnNetwork()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Offering the log after a playback failure failed", e)
                null
            }
            if (server == null) {
                _state.update { it.copy(logOffline = it.failed) }
                return@launch
            }
            if (!_state.value.failed) {
                server.close()
                return@launch
            }
            logServer = server
            _state.update { it.copy(logShare = LogShare(server.url, server.fileName, server.sizeBytes)) }
        }
    }

    private fun closeLogShare() {
        sharing?.cancel()
        sharing = null
        logServer?.close()
        logServer = null
        logAnswered = false // Nixie (integration 1)
        _state.update { it.copy(logShare = null, logOffline = false, logAsk = false) }
    }

    private companion object {
        const val TAG = "Player"
        const val TICK_MS = 500L
        const val REPORT_INTERVAL_MS = 10_000L

        /** Credits ending this close to the end count as running to the end. */
        const val END_TOLERANCE_MS = 2_000L

        /** The server's "no subtitles". */
        const val NO_SUBTITLE = -1

        /** How Media3 reports a segment it cannot parse; the negative start time arrives as an unexpected loader failure. */
        const val MAX_OUTPUT_RECOVERIES = 3

        /** Long enough for the TV to finish switching its picture mode. */
        const val OUTPUT_RECOVERY_DELAY_MS = 1_500L

        /** A stall this long moves to a smaller stream at once. */
        const val LONG_STALL_MS = 8_000L

        /** Buffering this soon after a jump is the jump, not the link. */
        const val SEEK_BUFFERING_MS = 3_000L
        const val MAX_OPEN_RETRIES = 3

        /** Playing this close to the point of a hand over, the wait for the new stream is the hand over, not a stall. */
        const val HANDOVER_EDGE_MS = 2_000L

        /** Media3 tries a segment several times itself before an error reaches here, each with the long timeout. */
        const val MAX_LINK_RETRIES = 3

        /** The segment probe (debug): when it runs after the first picture, how long a segment is, how many it asks for. */
        const val PROBE_DELAY_MS = 25_000L
        const val PROBE_SEGMENT_MS = 10_000L
        const val PROBE_COUNT = 6
        const val PROBE_OLD_BEHIND = 6
        const val OPEN_RETRY_DELAY_MS = 3_000L
        /** A ladder's buffer is judged from this long after the start. */

        /** A new stream must show a picture within this time. */
        const val STARTUP_MS = 20_000L
        const val TRANSCODE_STARTUP_MS = 75_000L

        /** Errors of a connection that cannot keep up. */
        val LINK_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )

        /** Seconds ahead below which the buffer counts as nearly empty, and above which as recovered. */
        const val BUFFER_LOW_MS = 4_000L
        const val BUFFER_RECOVERED_MS = 10_000L

        /** Nearly empty for this long while playing: the stream drains the buffer. */
        const val BUFFER_DRAIN_MS = 5_000L

        /** The buffer of a stream that just started, or just jumped, fills first. */
        const val BUFFER_SETTLE_MS = 30_000L

        /** After a start or a seek the throughput is left alone this long: the player loads its first seconds in a burst. */
        const val THROUGHPUT_SETTLE_MS = 10_000L

        /** A reduced stream checks the link this often, and only with this much buffer ahead. */
        const val RECOVERY_CHECK_MS = 120_000L
        const val RECOVERY_BUFFER_MS = 20_000L
        const val MAX_RETURNS = 2

        /** Smaller streams one title may move to: 70 %, 49 %, 34 % of the first. */
        const val MAX_QUALITY_STEPS = 3

        /** A dead AudioTrack, or a runtime error such as a decoder refusing its new surface or a player stuck after either. */
        @OptIn(UnstableApi::class)
        fun PlaybackException.isOutputFailure() = errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
            (this is ExoPlaybackException && type == ExoPlaybackException.TYPE_UNEXPECTED)

        /** E.g. "DECODER_INIT_FAILED (4001)". */
        fun PlaybackException.failureCode() = "${errorCodeName.removePrefix("ERROR_CODE_")} ($errorCode)"

        /** A decoder or the audio output failed (Media3's 4xxx and 5xxx codes), not the network or the server. */
        fun PlaybackException.isDeviceFailure() = errorCode in
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED until PlaybackException.ERROR_CODE_DRM_UNSPECIFIED
        val FMP4_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        )
    }
}

internal fun SegmentKind.skipLabel(): Int = when (this) {
    SegmentKind.Intro -> R.string.skip_intro
    SegmentKind.Recap -> R.string.skip_recap
    SegmentKind.Preview -> R.string.skip_preview
    SegmentKind.Commercial -> R.string.skip_commercial
    SegmentKind.Outro -> R.string.skip_outro
}

private fun SegmentKind.skippedMessage(): Int = when (this) {
    SegmentKind.Intro -> R.string.skipped_intro
    SegmentKind.Recap -> R.string.skipped_recap
    SegmentKind.Preview -> R.string.skipped_preview
    SegmentKind.Commercial -> R.string.skipped_commercial
    SegmentKind.Outro -> R.string.skipped_outro
}
