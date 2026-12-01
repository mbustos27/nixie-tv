package io.github.glacier_jellyfin.androidtv.trailer

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LocalTrailer
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.SeerrDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.SeerrMediaType
import io.github.glacier_jellyfin.androidtv.core.data.media.SeerrRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailer
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.media.YouTubeTrailer
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.PlaybackSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.core.player.GlacierPlayer
import io.github.glacier_jellyfin.androidtv.core.player.StreamRequest
import io.github.glacier_jellyfin.androidtv.music.MusicController
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.navigation.TrailerRoute
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.play.StartTiming
import io.github.mbustos27.nixie.tv.timing.NixieKeyWait
import io.github.mbustos27.nixie.tv.trailer.ReturnFocus
import io.github.mbustos27.nixie.tv.trailer.TmdbLookup
import io.github.mbustos27.nixie.tv.trailer.TmdbTrailers
import io.github.mbustos27.nixie.tv.trailer.TrailerHandOver
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The big button next to the trailer controls and on the end screen. */
enum class TitleAction { PlayMovie, ResumeMovie, WatchShow, PlayEpisode }

data class TrailerUiState(
    val details: ItemDetails? = null,
    val trailers: List<Trailer> = emptyList(),
    val index: Int = 0,
    /** Bumped for every start, so "watch again" gets a fresh YouTube player. */
    val attempt: Int = 0,
    /** Until the trailer's first frame. */
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** The title has no trailer that can be played here. */
    val empty: Boolean = false,
    val ended: Boolean = false,
    /** Playing or about to; drives the play/pause button. */
    val playWhenReady: Boolean = true,
    /** Local trailers play in Media3; YouTube ones in [YouTubePlayer]. */
    val player: ExoPlayer? = null,
    /** Seconds until the next trailer starts, on the end screen. */
    val countdown: Int? = null,
    /** Lengths learned while playing (YouTube reports them only then), by trailer index. */
    val durations: Map<Int, Long> = emptyMap(),
    /** A Seerr title: not in the library, so nothing to play or mark as favourite. */
    val seerr: Boolean = false,
    /** Subtitle languages of the current trailer, known once it plays. */
    val subtitleTracks: List<TrailerSubtitle> = emptyList(),
    /** The language shown; null while subtitles are off. */
    val subtitle: String? = null,
    val subtitlesOpen: Boolean = false,
    // Nixie (TV-S3): Left and Right step as in the movie player, by the profile's seek steps (Settings › Playback).
    val seekBackMs: Long = 10_000,
    val seekForwardMs: Long = 30_000,
    // Nixie (tv103): what TMDB said when the server listed no trailer (null when TMDB wasn't asked): its trailers say
    // they were found on TMDB, and "none", "no answer" and "not available" have their own words (TrailerWords).
    val nixieTmdb: TmdbLookup? = null,
    // Nixie (tv103): the server listed trailer files, but they couldn't be loaded (never "the server lists none").
    val nixieServerFailed: Boolean = false,
) {
    val item: MediaItem? get() = details?.item
    val current: Trailer? get() = trailers.getOrNull(index)
    val next: Trailer? get() = trailers.getOrNull(index + 1)

    fun durationOf(index: Int): Long? = durations[index] ?: (trailers.getOrNull(index) as? LocalTrailer)?.durationMs

    val titleAction: TitleAction?
        get() = if (seerr) {
            null
        } else {
            when (item?.kind) {
                ItemKind.Movie -> if ((item?.resumePositionMs ?: 0) > 0) {
                    TitleAction.ResumeMovie
                } else {
                    TitleAction.PlayMovie
                }

                ItemKind.Series -> TitleAction.WatchShow

                ItemKind.Episode -> TitleAction.PlayEpisode

                else -> null
            }
        }
}

/** A subtitle language a trailer offers; [name] as the player reports it, if it does. */
data class TrailerSubtitle(val language: String, val name: String?)

data class TrailerProgress(val positionMs: Long = 0, val durationMs: Long = 0)

@HiltViewModel
class TrailerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
    private val repository: DetailRepository,
    private val playback: PlaybackRepository,
    private val settings: SettingsRepository,
    private val musicPlayback: MusicController,
    private val seerrRepository: SeerrRepository,
) : ViewModel(),
    YouTubeListener {

    private val route = savedStateHandle.toRoute<TrailerRoute>()
    private val itemId = route.itemId?.let(UUID::fromString)

    private val _state = MutableStateFlow(
        // Nixie (TV-S3): the movie player's seek steps.
        settings.settings.value.playback.let {
            TrailerUiState(seekBackMs = it.seekBack.ms, seekForwardMs = it.seekForward.ms)
        },
    )
    val state: StateFlow<TrailerUiState> = _state.asStateFlow()

    private val _progress = MutableStateFlow(TrailerProgress())
    val progress: StateFlow<TrailerProgress> = _progress.asStateFlow()

    private val _youTube = Channel<YouTubeCommand>(Channel.BUFFERED)
    val youTubeCommands = _youTube.receiveAsFlow()

    /** Fires when the screen should close. */
    private val _finished = Channel<Unit>(Channel.CONFLATED)
    val finished = _finished.receiveAsFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var opening: Job? = null
    private var ticker: Job? = null
    private var countdown: Job? = null
    private var loadTimeout: Job? = null

    /** Set once the title starts: a second OK must not navigate again. */
    private var leaving = false
    private var closed = false

    // Nixie (TV-S13): the first trailer's whole wait from the OK on Trailer, written with its start's line.
    private val nixieKeyWait = NixieKeyWait("Trailer", { Log.d(StartTiming.TAG, it) })

    // Nixie (tv-player-4k, TV-S9): each trailer's start, timed for the detailed log (durations only); the first from the
    // screen's opening, so the title's details count too.
    private var nixieTiming = StartTiming("Trailer start", log = {
        Log.d(StartTiming.TAG, it)
        nixieKeyWait.done() // Nixie (TV-S13)
    })

    // Nixie (tv-player-4k, design rule 5): where a server file stood when the app went to the background and its player
    // was released; null while the player is held.
    private var nixieRestoreAt: Long? = null

    /**
     * Where a YouTube seek is headed. The player keeps reporting the old
     * position for a moment; quick presses add up from here instead.
     */
    private var seekTarget: Long? = null
    private var seekStartedAt = 0L

    /** The profile's subtitle choice for trailers (see [PlaybackSettings.trailerSubtitles]). */
    var subtitlePreference: String = settings.settings.value.playback.trailerSubtitles
        private set

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> _state.update { it.copy(loading = false) }
                Player.STATE_ENDED -> onEnded()
                else -> Unit
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            _state.update { it.copy(playWhenReady = playWhenReady) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
            val options = text.flatMap { group -> (0 until group.length).map(group::getTrackFormat) }
                .mapNotNull { format -> format.language?.let { TrailerSubtitle(it, format.label) } }
                .distinctBy { it.language }
            val shown = text.firstNotNullOfOrNull { group ->
                (0 until group.length).firstOrNull(group::isTrackSelected)?.let { group.getTrackFormat(it).language }
            }
            _state.update { it.copy(subtitleTracks = options, subtitle = shown) }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "Trailer playback failed", error)
            fail()
        }

        // Nixie (TV-S9): a server file's first frame ends its start's timing.
        override fun onRenderedFirstFrame() = nixieTiming.firstFrame()
    }

    init {
        // A trailer ends the music; it does not come back on its own afterwards.
        musicPlayback.pause()
        load()
    }

    private fun load() {
        viewModelScope.launch {
            try {
                if (itemId == null) {
                    loadSeerr()
                    return@launch
                }
                // Nixie (TV-S13): the details the movie page showed, handed over: nothing asked of the server here.
                val handed = TrailerHandOver.take(itemId)
                val details = handed ?: repository.details(itemId)
                nixieTiming.mark(if (handed != null) "details from the page" else "details") // Nixie (TV-S9)
                val local = if (details.trailers.localCount > 0) {
                    runSuspendCatching { repository.localTrailers(itemId) }
                        .onFailure { Log.w(TAG, "Loading local trailers failed", it) }
                        .getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                // Files on the server first: they need no third party and play in the best quality.
                val server = local + details.trailers.youTube
                // Nixie (tv103): the server lists none, or its trailer files couldn't be loaded: Nixie's own lookup on
                // TMDB, only now that Trailer was pressed.
                val tmdb = if (server.isEmpty()) nixieLookUp(details) else null
                val trailers = server.ifEmpty { (tmdb as? TmdbLookup.Found)?.trailers.orEmpty() }
                _state.update {
                    it.copy(
                        details = details,
                        trailers = trailers,
                        empty = trailers.isEmpty(),
                        loading = trailers.isNotEmpty(),
                        nixieTmdb = tmdb, // Nixie (tv103)
                        nixieServerFailed = server.isEmpty() && details.trailers.localCount > 0, // Nixie (tv103)
                    )
                }
                if (trailers.isNotEmpty()) play(0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Loading the title failed", e)
                _state.update { it.copy(empty = true, loading = false) }
            }
        }
    }

    /**
     * Nixie (tv103): the title's trailers on TMDB, for a film or show with no trailer from the server, in builds with
     * Nixie's TMDB token; null when TMDB isn't asked. In the app's language, English and the title's own audio
     * languages. Back while it waits cancels it. Timed with the start (the step "TMDB").
     */
    private suspend fun nixieLookUp(details: ItemDetails): TmdbLookup? {
        val title = details.trailers.nixieTmdb ?: return null
        val lookup = TmdbTrailers.lookup
        // Settings › Playback › Look up trailers on TMDB, on by default.
        if (!lookup.enabled || !settings.settings.value.nixiePlay.tmdbTrailers) return null
        return lookup.find(title, TmdbTrailers.language(context), TmdbTrailers.ownLanguages(details))
            .also { nixieTiming.mark("TMDB") }
    }

    /** Trailers of a title that is not in the library: Seerr's YouTube links only. */
    private suspend fun loadSeerr() {
        val type = SeerrMediaType.valueOf(checkNotNull(route.seerrType) { "Trailer route without a title" })
        val seerr = seerrRepository.details(type, checkNotNull(route.tmdbId))
        nixieTiming.mark("details") // Nixie (TV-S9)
        val details = seerr.asItemDetails()
        _state.update {
            it.copy(
                details = details,
                trailers = seerr.trailers,
                seerr = true,
                empty = seerr.trailers.isEmpty(),
                loading = seerr.trailers.isNotEmpty(),
            )
        }
        if (seerr.trailers.isNotEmpty()) play(0)
    }

    /** Starts trailer [index] from the beginning. */
    fun play(index: Int) {
        val trailer = _state.value.trailers.getOrNull(index) ?: return
        // Nixie (TV-S9): a trailer after the first is timed from here.
        if (_state.value.attempt > 0) nixieTiming = StartTiming("Trailer start")
        nixieTiming.kind = if (trailer is YouTubeTrailer) "YouTube" else "server file"
        opening?.cancel()
        countdown?.cancel()
        releasePlayer()
        seekTarget = null
        _progress.value = TrailerProgress(durationMs = _state.value.durationOf(index) ?: 0)
        _state.update {
            it.copy(
                index = index, attempt = it.attempt + 1, loading = true, failed = false, ended = false,
                playWhenReady = true, countdown = null, subtitleTracks = emptyList(), subtitle = null, subtitlesOpen = false,
            )
        }
        startLoadTimeout()
        when (trailer) {
            is LocalTrailer -> openLocal(trailer)

            // The YouTube player starts itself once the screen shows it.
            is YouTubeTrailer -> Unit
        }
    }

    // Nixie (rule 5): [startMs] and [paused] bring a released server file back where it was.
    private fun openLocal(
        trailer: LocalTrailer,
        startMs: Long = 0,
        paused: Boolean = false,
    ) {
        opening = viewModelScope.launch {
            try {
                val source = playback.open(trailer.id, startMs = startMs, audioIndex = null, subtitleIndex = null)
                nixieTiming.mark("server answer") // Nixie (TV-S9)
                val player = GlacierPlayer.create(
                    context,
                    StreamRequest(
                        url = source.url,
                        isHls = source.isHls,
                        headers = source.headers,
                        startPositionMs = startMs,
                    ),
                ).player
                player.addListener(listener)
                applySubtitles(player, subtitlePreference)
                player.playWhenReady = !paused
                _state.update { it.copy(player = player) }
                startTicker(player)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Opening the trailer failed", e)
                fail()
            }
        }
    }

    private fun startTicker(player: ExoPlayer) {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (isActive) {
                onProgress(player.currentPosition, player.duration.coerceAtLeast(0))
                delay(TICK_MS)
            }
        }
    }

    private fun onProgress(positionMs: Long, durationMs: Long) {
        _progress.value = TrailerProgress(positionMs, durationMs)
        val index = _state.value.index
        if (durationMs > 0 && _state.value.durations[index] != durationMs) {
            _state.update { it.copy(durations = it.durations + (index to durationMs)) }
        }
    }

    /** A trailer that shows nothing for this long counts as failed (a stuck WebView, an unreachable server). */
    private fun startLoadTimeout() {
        loadTimeout?.cancel()
        loadTimeout = viewModelScope.launch {
            delay(LOAD_TIMEOUT_MS)
            if (_state.value.loading) {
                Log.w(TAG, "Trailer showed nothing for ${LOAD_TIMEOUT_MS / 1000} s, giving up")
                fail()
            }
        }
    }

    private fun fail() {
        releasePlayer()
        _state.update { it.copy(failed = true, loading = false, subtitlesOpen = false) }
    }

    private fun onEnded() {
        releasePlayer()
        _progress.update { it.copy(positionMs = it.durationMs) }
        _state.update { it.copy(ended = true, loading = false, playWhenReady = false, subtitlesOpen = false) }
        // Without "play trailers one after another" the end screen waits for a choice.
        if (_state.value.next != null && settings.settings.value.playback.trailerAutoNext) startCountdown()
    }

    /** The end screen starts the next trailer after [COUNTDOWN_SECONDS] (design default). */
    private fun startCountdown() {
        countdown?.cancel()
        countdown = viewModelScope.launch {
            for (seconds in COUNTDOWN_SECONDS downTo 1) {
                _state.update { it.copy(countdown = seconds) }
                delay(1_000)
            }
            playNext()
        }
    }

    fun playNext() = play(_state.value.index + 1)

    fun replay() = play(_state.value.index)

    fun togglePlay() {
        val state = _state.value
        if (state.ended || state.failed) return replay()
        if (state.loading) return
        val playing = !state.playWhenReady
        state.player?.let { if (playing) it.play() else it.pause() }
        if (state.current is YouTubeTrailer) {
            _youTube.trySend(if (playing) YouTubeCommand.Play else YouTubeCommand.Pause)
            _state.update { it.copy(playWhenReady = playing) }
        }
    }

    fun openSubtitles() {
        if (_state.value.subtitleTracks.isNotEmpty()) _state.update { it.copy(subtitlesOpen = true) }
    }

    fun closeSubtitles() = _state.update { it.copy(subtitlesOpen = false) }

    /** Shows [language], or turns subtitles off for null; kept for the next trailers too. */
    fun pickSubtitle(language: String?) {
        val choice = language.orEmpty()
        subtitlePreference = choice
        _state.update { it.copy(subtitle = language, subtitlesOpen = false) }
        _state.value.player?.let { applySubtitles(it, choice) }
        if (_state.value.current is YouTubeTrailer) _youTube.trySend(YouTubeCommand.Subtitles(choice))
        viewModelScope.launch { settings.updatePlayback { it.copy(trailerSubtitles = choice) } }
    }

    private fun applySubtitles(player: ExoPlayer, choice: String) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, choice == "")
            .setPreferredTextLanguage(choice.ifEmpty { null })
            .build()
    }

    fun pause() {
        val state = _state.value
        if (!state.playWhenReady || state.ended) return
        state.player?.pause()
        if (state.current is YouTubeTrailer) {
            _youTube.trySend(YouTubeCommand.Pause)
            _state.update { it.copy(playWhenReady = false) }
        }
    }

    /**
     * Nixie (tv-player-4k, design rule 5): the app went to the background. A server file's player is released, its
     * place kept; [nixieForeground] opens it there again, paused. A YouTube trailer's web view pauses on its own.
     */
    fun nixieBackground() {
        val state = _state.value
        if (state.current !is LocalTrailer || nixieRestoreAt != null) return
        val over = state.ended || state.failed
        if (over || closed || leaving) return
        val player = state.player
        if (player == null && opening?.isActive != true) return
        val at = player?.currentPosition ?: 0
        opening?.cancel()
        releasePlayer()
        nixieRestoreAt = at
        _state.update { it.copy(loading = true, playWhenReady = false) }
        Log.i(TAG, "In the background: the server file's player is released at ${at / 1000} s")
    }

    /** Nixie (rule 5): back in front after [nixieBackground]: the same file, where it stood, paused. */
    fun nixieForeground() {
        val at = nixieRestoreAt ?: return
        nixieRestoreAt = null
        val trailer = _state.value.current as? LocalTrailer ?: return
        Log.i(TAG, "Back in front: the server file opens again at ${at / 1000} s, paused")
        startLoadTimeout()
        openLocal(trailer, startMs = at, paused = true)
    }

    fun seekBy(deltaMs: Long) {
        val pending = seekTarget?.takeIf { System.currentTimeMillis() - seekStartedAt < SEEK_SETTLE_MS }
        seekTo((pending ?: _progress.value.positionMs) + deltaMs)
    }

    // Nixie (TV-S3): the seek bar's scrub jumps to where it stopped, as in the movie player.
    fun seekTo(positionMs: Long) {
        val state = _state.value
        if (state.loading || state.ended || state.failed) return
        val duration = _progress.value.durationMs
        val target = positionMs.coerceAtLeast(0)
        // Past the end ends the trailer (design).
        if (duration > 0 && target >= duration) return onEnded()
        state.player?.seekTo(target)
        if (state.current is YouTubeTrailer) {
            seekTarget = target
            seekStartedAt = System.currentTimeMillis()
            _youTube.trySend(YouTubeCommand.SeekTo(target))
        }
        _progress.update { it.copy(positionMs = target) }
    }

    /** Plays the title itself; the trailer screen is dropped from the back stack. */
    fun playTitle() {
        val state = _state.value
        val item = state.item ?: return
        if (leaving) return
        leaving = true
        countdown?.cancel()
        viewModelScope.launch {
            val target = when (item.kind) {
                ItemKind.Series -> runSuspendCatching { repository.nextEpisode(item.id) }.getOrNull()?.id
                else -> item.id
            }
            if (target == null) {
                // A show without an episode to play: its page lists what there is.
                close()
            } else {
                pause()
                // Nixie (review): the movie takes the trailer's place, so Back from it does not land on Trailer.
                ReturnFocus.handedOver()
                _events.send(UiEvent.Navigate(PlayerRoute(target.toString()), replace = true))
            }
        }
    }

    fun toggleFavorite() {
        if (_state.value.seerr) return
        val details = _state.value.details ?: return
        val favorite = !details.item.isFavorite
        setFavorite(favorite)
        viewModelScope.launch {
            runSuspendCatching { repository.setFavorite(details.item.id, favorite) }
                .onSuccess {
                    _events.send(
                        UiEvent.Toast(if (favorite) R.string.favorite_added else R.string.favorite_removed),
                    )
                }
                .onFailure { setFavorite(!favorite) }
        }
    }

    private fun setFavorite(favorite: Boolean) = _state.update { state ->
        state.copy(details = state.details?.let { it.copy(item = it.item.copy(isFavorite = favorite)) })
    }

    /** Once: Back can arrive twice, as a key and as the system's back callback. */
    fun close() {
        if (closed) return
        closed = true
        countdown?.cancel()
        _finished.trySend(Unit)
    }

    // YouTube player reports; ignored when they belong to a trailer the screen has left.

    private fun isCurrent(videoId: String): Boolean {
        val state = _state.value
        return (state.current as? YouTubeTrailer)?.videoId == videoId && !state.ended && !state.failed
    }

    override fun onYouTubeState(videoId: String, state: Int) {
        if (!isCurrent(videoId)) return
        when (state) {
            YT_PLAYING -> {
                nixieTiming.firstFrame() // Nixie (TV-S9): the IFrame API's first "playing" is its first frame
                _state.update { it.copy(loading = false, playWhenReady = true) }
            }

            YT_PAUSED -> _state.update { it.copy(playWhenReady = false) }

            YT_ENDED -> onEnded()
        }
    }

    override fun onYouTubeProgress(
        videoId: String,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (!isCurrent(videoId) || _state.value.loading) return
        seekTarget?.let { target ->
            val settled = kotlin.math.abs(positionMs - target) < SEEK_TOLERANCE_MS
            if (!settled && System.currentTimeMillis() - seekStartedAt < SEEK_SETTLE_MS) return
            seekTarget = null
        }
        onProgress(positionMs, durationMs)
    }

    override fun onYouTubeSubtitles(
        videoId: String,
        tracks: List<TrailerSubtitle>,
        shown: String?,
    ) {
        if (!isCurrent(videoId)) return
        _state.update { state ->
            // Unloading the captions module reports an empty list; the languages are still there.
            state.copy(subtitleTracks = tracks.ifEmpty { state.subtitleTracks }, subtitle = shown)
        }
    }

    // Nixie (TV-S9): the steps of a YouTube trailer's start, for its timing.
    override fun onYouTubeStep(videoId: String, step: String) {
        if (isCurrent(videoId)) nixieTiming.mark(step)
    }

    // Nixie (TV-S9): the movie page made the player ahead; the timing says so.
    override fun onYouTubeMadeAhead(videoId: String) {
        if (isCurrent(videoId)) nixieTiming.kind = "YouTube, made ahead"
    }

    override fun onYouTubeError(videoId: String, code: Int) {
        if (!isCurrent(videoId)) return
        Log.w(TAG, "YouTube player error $code") // Nixie (tv-1.0-privacy): not the video's id, it names the title
        fail()
    }

    private fun releasePlayer() {
        ticker?.cancel()
        loadTimeout?.cancel()
        _state.value.player?.let {
            it.removeListener(listener)
            it.release()
        }
        _state.update { it.copy(player = null) }
    }

    override fun onCleared() {
        releasePlayer()
    }

    private companion object {
        const val TAG = "Trailer"
        const val TICK_MS = 500L
        const val LOAD_TIMEOUT_MS = 20_000L
        const val COUNTDOWN_SECONDS = 8
        const val SEEK_SETTLE_MS = 2_000L
        const val SEEK_TOLERANCE_MS = 3_000L

        // YouTube IFrame API player states.
        const val YT_ENDED = 0
        const val YT_PLAYING = 1
        const val YT_PAUSED = 2
    }
}

/** The fields the trailer screen shows, for a title that only Seerr knows. */
private fun SeerrDetails.asItemDetails(): ItemDetails {
    val seerr = item
    return ItemDetails(
        item = MediaItem(
            // Never sent to Jellyfin: favourites and playback are off for Seerr titles.
            id = UUID(0L, seerr.tmdbId.toLong()),
            kind = if (seerr.type == SeerrMediaType.Movie) ItemKind.Movie else ItemKind.Series,
            title = seerr.title,
            sortName = null,
            year = seerr.year,
            communityRating = rating,
            officialRating = null,
            runtimeMinutes = runtimeMinutes.takeIf { seerr.type == SeerrMediaType.Movie },
            genres = genres,
            overview = seerr.overview,
            parentTitle = null,
            seasonNumber = null,
            episodeNumber = null,
            progress = null,
            remainingMinutes = null,
            unwatchedCount = null,
            isFavorite = false,
            played = false,
            childCount = null,
            quality = null,
            posterUrl = seerr.posterUrl,
            thumbUrl = seerr.backdropUrl,
            backdropUrl = seerr.backdropUrl,
        ),
        cast = emptyList(),
        tracks = null,
        trailers = Trailers(localCount = 0, youTube = trailers),
        seriesId = null,
        seasonId = null,
        premiereDate = null,
        seasonCount = seasons.size.takeIf { it > 0 },
        episodeCount = null,
    )
}
