package io.github.glacier_jellyfin.androidtv.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.CastMember
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.MusicRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.MusicTrack
import io.github.glacier_jellyfin.androidtv.core.data.media.Season
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelection
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelections
import io.github.glacier_jellyfin.androidtv.core.data.media.forVersion
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.settings.RememberedTracks
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.closestTrack
import io.github.glacier_jellyfin.androidtv.core.data.settings.lastTracksOf
import io.github.glacier_jellyfin.androidtv.core.data.settings.rememberedTracks
import io.github.glacier_jellyfin.androidtv.core.data.settings.showKey
import io.github.glacier_jellyfin.androidtv.core.data.settings.toKey
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.music.MusicActions
import io.github.glacier_jellyfin.androidtv.music.MusicController
import io.github.glacier_jellyfin.androidtv.music.MusicTarget
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.navigation.MusicRoute
import io.github.glacier_jellyfin.androidtv.navigation.PersonRoute
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.navigation.TrailerRoute
import io.github.glacier_jellyfin.androidtv.navigation.routeFor
import io.github.glacier_jellyfin.androidtv.parental.PinGate
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.ResumeSnapshot
import io.github.mbustos27.nixie.tv.data.WatchedServer
import io.github.mbustos27.nixie.tv.data.WatchedUndo
import io.github.mbustos27.nixie.tv.data.WatchedUndoResult
import io.github.mbustos27.nixie.tv.data.play.afterPick
import io.github.mbustos27.nixie.tv.data.play.ifKept
import io.github.mbustos27.nixie.tv.data.play.keepsSubtitles
import io.github.mbustos27.nixie.tv.data.play.subtitleIn
import io.github.mbustos27.nixie.tv.detail.EpisodeTrail
import io.github.mbustos27.nixie.tv.detail.MarkFailed
import io.github.mbustos27.nixie.tv.detail.NIXIE_LAND_ON_SEASON
import io.github.mbustos27.nixie.tv.detail.TrailLanding
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

enum class TrackKind { Audio, Subtitles, Version }

data class DetailState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val details: ItemDetails? = null,
    /** Shows: all seasons and the one whose episodes are listed. */
    val seasons: List<Season> = emptyList(),
    val season: Season? = null,
    /** Episodes of [season] for shows; of the same season for an episode page. */
    val episodes: List<MediaItem> = emptyList(),
    /** Episode to focus in the episode row: the first unwatched one. */
    val focusEpisode: Int = 0,
    /** The season whose options sheet is open (holding OK on its chip). */
    val seasonSheet: Season? = null,
    val similar: List<MediaItem> = emptyList(),
    /** Movies of a collection, in release order. */
    val collectionItems: List<MediaItem> = emptyList(),
    /** Next episode to play for a show. */
    val nextEpisode: MediaItem? = null,
    val selection: TrackSelection? = null,
    val trackPanel: TrackKind? = null,
    /** Songs of an album or playlist. */
    val musicTracks: List<MusicTrack> = emptyList(),
    /** Theme song to play behind a movie or show; cleared once it has played, so coming back stays quiet. */
    val themeSong: PlaybackSource? = null,
    /** Albums of an artist, newest first. */
    val artistAlbums: List<MediaItem> = emptyList(),
    /** Music videos of an artist. */
    val artistVideos: List<MediaItem> = emptyList(),
    /** Videos of a playlist (its songs are in [musicTracks]). */
    val playlistVideos: List<MediaItem> = emptyList(),
    /** The title stays locked (PIN dialog dismissed, or hidden for this profile): leave the page. */
    val leave: Boolean = false,
    /** Nixie (TV 1.5.5): the show's seasons couldn't be read; its page says so and offers Try again. */
    val nixieSeasonsUnread: Boolean = false,
    /** Nixie (TV 1.5.5): [season]'s episodes couldn't be read, and none of them are listed. */
    val nixieEpisodesUnread: Boolean = false,
    /** Nixie (TV 1.5.5): the season [episodes] are of; [season] is the one picked, before its episodes are in. */
    val nixieEpisodesOf: UUID? = null,
    /** Nixie (TV 1.5.5): the episode the page moved to by itself after a stop, not one picked on it. */
    val nixieMovedTo: UUID? = null,
) {
    val item: MediaItem? get() = details?.item
}

@HiltViewModel
class DetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: DetailRepository,
    private val trackSelections: TrackSelections,
    private val music: MusicRepository,
    private val playback: PlaybackRepository,
    private val settings: SettingsRepository,
    private val serverPreferences: ServerPreferencesRepository,
    private val parental: ParentalControl,
    private val ageFilter: AgeFilter,
    private val musicPlayback: MusicController,
    private val versions: VersionChooser,
    // Nixie: Undo after marking a show or season watched (WatchedUndo).
    watchedServer: WatchedServer,
) : ViewModel() {

    // Nixie: see the constructor.
    private val nixieWatched = WatchedUndo(viewModelScope, watchedServer)

    private var itemId: UUID = UUID.fromString(savedStateHandle.toRoute<DetailRoute>().itemId)

    /** Theme song area known from the route, before the page has loaded. */
    val routeThemeArea: String? = savedStateHandle.toRoute<DetailRoute>().themeArea

    /** The season a show opens on, when its page was opened for one (a season in a collection). */
    private val routeSeasonId: UUID? = savedStateHandle.toRoute<DetailRoute>().seasonId?.let(UUID::fromString)

    // Nixie (episode trail): a show opened from an episode's way up: the season by its number, the episode to land on.
    private val nixieLanding = TrailLanding.of(savedStateHandle.toRoute<DetailRoute>())

    /** Nixie (episode trail): the episode whose card takes the show's page's first focus (CardReturn's landing). */
    val nixieLandOn: String? get() = nixieLanding.episodeId?.toString()
        // Nixie (TV 1.4.2): a show crumb names the season alone: the page lands on that season's chip.
        ?: NIXIE_LAND_ON_SEASON.takeIf { nixieLanding.seasonNumber != null }

    /** Nixie (TV 1.4.2): the season a trail's route asks for, by its number. */
    val nixieLandSeason: Int? get() = nixieLanding.seasonNumber

    /** Settings › Appearance: a collection's movies and shows in one row. */
    val collectionMoviesWithShows: Boolean get() = settings.settings.value.appearance.collectionMoviesWithShows

    /** Nixie (TV 1.5.4): whether a collection's page offers Favorite: Silo keeps none for a collection. */
    val nixieCollectionHeart: Boolean get() = !repository.nixieOnSilo

    /** Nixie (tv103): Settings › Playback › Look up trailers on TMDB (on by default). */
    val nixieTmdbTrailers: Boolean get() = settings.settings.value.nixiePlay.tmdbTrailers
    private var themeSongLoaded = false

    private val _state = MutableStateFlow(DetailState())
    val state: StateFlow<DetailState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val pin = PinGate(viewModelScope, parental) { _events.send(it) }

    val musicActions = MusicActions(
        scope = viewModelScope,
        controller = musicPlayback,
        music = music,
        toast = { _events.send(it) },
        onPlaylistChanged = { id ->
            if (id == itemId &&
                _state.value.item?.kind == ItemKind.Playlist
            ) {
                reloadPlaylist()
            }
        },
    )

    init {
        load()
        viewModelScope.launch { playback.stopped.collect { refresh(it) } }
        // Something else marked watched or not (a movie of this collection, an episode of this show):
        // the page follows. This page's own item it already shows as changed.
        // Nixie (TV 1.5.5): unless it was marked on another page of it. An episode's page stays on its episode.
        viewModelScope.launch {
            repository.playedChanged.collect { id -> if (id != itemId || nixieMarks == 0) refresh(id, moves = false) }
        }
    }

    fun load() {
        viewModelScope.launch {
            _state.update {
                // Nixie (TV 1.5.5): Try again after another episode didn't load: not the last one's page, with its Play.
                val shown = if (it.failed) null else it.details
                it.copy(loading = true, failed = false, details = shown, nixieMovedTo = null)
            }
            try {
                val loaded = repository.details(itemId)
                if (ageFilter.isLocked(itemId, listOfNotNull(loaded.seriesId))) {
                    askPin(loaded)
                    return@launch
                }
                val similarAsync = async { runSuspendCatching { repository.similar(itemId) }.getOrDefault(emptyList()) }
                val (details, selection) = withVersion(loaded)
                if (details.item.kind == ItemKind.MusicVideo) {
                    _events.send(UiEvent.Navigate(MusicRoute(itemId.toString()), replace = true))
                    return@launch
                }
                _state.update { it.copy(details = details, selection = selection) }
                when (details.item.kind) {
                    ItemKind.Series -> loadSeries(details)

                    ItemKind.Episode -> loadSeasonOf(details)

                    ItemKind.Collection -> loadCollection(details)

                    ItemKind.Album -> _state.update { it.copy(musicTracks = music.albumTracks(itemId)) }

                    ItemKind.Playlist -> {
                        val videos = runSuspendCatching { repository.playlistVideos(itemId) }.getOrDefault(emptyList())
                        _state.update {
                            it.copy(
                                musicTracks = music.playlistQueue(itemId),
                                playlistVideos = videos.filterNot { v -> v.kind == ItemKind.MusicVideo },
                            )
                        }
                    }

                    ItemKind.Artist -> {
                        val videos = runSuspendCatching { repository.artistVideos(itemId) }.getOrDefault(emptyList())
                        _state.update { it.copy(artistAlbums = music.artistAlbums(itemId), artistVideos = videos) }
                    }

                    else -> Unit
                }
                if (details.item.kind == ItemKind.Movie || details.item.kind == ItemKind.Series) loadThemeSong()
                val withSimilar = details.item.kind in setOf(
                    ItemKind.Movie,
                    ItemKind.Series,
                    ItemKind.Album,
                    ItemKind.MusicVideo,
                )
                _state.update {
                    it.copy(
                        loading = false,
                        similar = if (withSimilar) similarAsync.await() else emptyList(),
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Loading details failed", e)
                _state.update { it.copy(loading = false, failed = true) }
            }
        }
    }

    /**
     * The details as the file that plays shows them (tracks, picture format), and what plays of it.
     * A title with one file stays as it is.
     */
    private suspend fun withVersion(details: ItemDetails): Pair<ItemDetails, TrackSelection?> {
        val versionId = trackSelections.get(details.item.id)?.versionId ?: versions.choose(details)?.id
        val shown = details.forVersion(versionId)
        return shown to selectionOf(shown, versionId)
    }

    /**
     * What plays: a choice made for this title, else the last title's tracks
     * where they apply (as the player takes them over), else the server's defaults.
     */
    private suspend fun selectionOf(details: ItemDetails, versionId: String?): TrackSelection? {
        trackSelections.get(details.item.id)?.let { return it }
        val tracks = details.tracks ?: return versionId?.let { TrackSelection(null, null, it) }
        val preferences = serverPreferences.preferences.value ?: serverPreferences.refresh()
        val remembered = preferences?.let {
            rememberedTracks(
                settings.current().showTracks[details.showKey()],
                it,
                tracks,
            )
        }
        val audio = remembered?.audio ?: tracks.defaultAudio
        // Nixie (TV 1.1.1): nothing kept for the show: the profile's subtitles on or off, as the player (KeptSubtitles).
        val kept = settings.current().nixieSubtitles.ifKept(preferences) // only with "Remember subtitle choice" on
        val subtitle = when (val index = remembered?.subtitle ?: kept.subtitleIn(tracks)) {
            // Under the last title's audio, not the server's default: a forced pick stays forced under its own language.
            null -> tracks.subtitleFor(audio)

            RememberedTracks.SUBTITLES_OFF -> null

            else -> index
        }
        return TrackSelection(audio, subtitle, versionId)
    }

    private var refreshJob: Job? = null

    /** Nixie (TV 1.5.5): marks of this page the server hasn't answered, and the title of a refresh they hold back. */
    private var nixieMarks = 0
    private var nixieRefreshOf: UUID? = null

    /**
     * Nixie (TV 1.5.5): sends a mark of this page. A refresh under way may have read the title before the mark, and
     * brought its Resume back: it is ended, and read again once the server has answered, as one asked for meanwhile.
     * An episode's page then stays on its episode: marked watched, the stop would have moved it to the next one.
     */
    private suspend fun nixieMark(send: suspend () -> Unit): Result<Unit> {
        val running = refreshJob?.isActive == true
        if (running) refreshJob?.cancel()
        if (!running && nixieMarks == 0) nixieRefreshOf = null
        nixieMarks++
        try {
            // the yield: this mark's own playedChanged comes in before the page counts it as answered
            return runSuspendCatching { send() }.also { yield() }
        } finally {
            nixieMarks--
            nixieRefreshOf?.takeIf { nixieMarks == 0 }?.let { refresh(it, moves = false) }
        }
    }

    /**
     * After playback of [stoppedId] stopped: watched state, resume point, episodes and next episode follow,
     * quietly, without the loading state. A show's pages move to the episode that was playing
     * (or the next one, once it was watched to the end), even when autoplay went on past the opened one.
     * Nixie (TV 1.5.5): after a mark, not a stop, an episode's page doesn't move ([moves] false).
     */
    private fun refresh(stoppedId: UUID, moves: Boolean = true) {
        if (_state.value.details == null) return
        nixieRefreshOf = stoppedId
        if (nixieMarks > 0) return // Nixie (TV 1.5.5): once the mark is answered (nixieMark)
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            try {
                var loaded = repository.details(itemId)
                val target = when (loaded.item.kind) {
                    ItemKind.Series -> episodeAfter(stoppedId, loaded.item.id)
                    ItemKind.Episode -> if (moves) episodeAfter(stoppedId, loaded.seriesId) else null
                    else -> null
                }
                if (loaded.item.kind == ItemKind.Episode && target != null && target.item.id != itemId) {
                    itemId = target.item.id
                    loaded = target
                }
                val (details, selection) = withVersion(loaded)
                _state.update {
                    val moved = if (it.details?.item?.id != details.item.id) details.item.id else it.nixieMovedTo
                    it.copy(details = details, selection = selection, nixieMovedTo = moved)
                }
                when (details.item.kind) {
                    ItemKind.Series -> {
                        val seasons = repository.seasons(details.item.id)
                        val next = runSuspendCatching { repository.nextEpisode(details.item.id) }.getOrNull()
                        _state.update { it.copy(seasons = seasons, nextEpisode = next, nixieSeasonsUnread = false) }
                        val season = seasons.firstOrNull { it.id == target?.seasonId }
                            ?: seasons.firstOrNull { it.id == _state.value.season?.id }
                            // Nixie (TV 1.5.5): the seasons weren't read before
                            ?: nixieFirstSeason(details.item.id, seasons)
                        season?.let { selectSeason(it, details.item.id, focusId = target?.item?.id) }
                    }

                    ItemKind.Episode -> loadSeasonOf(details)

                    ItemKind.Collection -> loadCollection(details)

                    else -> Unit
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Refreshing details failed", e)
            }
        }
    }

    /** The PIN reloads the page; without it the page is left. */
    private fun askPin(details: ItemDetails) {
        _state.update { it.copy(loading = false) }
        pin.openTitle(
            ageFilter,
            id = itemId,
            name = details.item.title,
            rating = details.item.officialRating,
            parents = listOfNotNull(details.seriesId),
            onRefused = ::leave,
            onOpen = ::load,
        )
    }

    fun dismissPin() {
        pin.dismiss()
        leave()
    }

    private fun leave() = _state.update { it.copy(leave = true) }

    private fun loadThemeSong() {
        if (themeSongLoaded || !settings.settings.value.playback.themeSongs) return
        // Music the user chose wins over the theme song.
        if (musicPlayback.isPlaying) return
        themeSongLoaded = true
        viewModelScope.launch {
            runSuspendCatching { music.themeSong(itemId)?.let(playback::audioSource) }
                .onSuccess { source -> _state.update { it.copy(themeSong = source) } }
                .onFailure { Log.w(TAG, "Loading the theme song failed", it) }
        }
    }

    /** Design: open a show on the first season with something unwatched. Specials (season 0) only when there is nothing else. */
    private suspend fun loadSeries(details: ItemDetails) {
        // Nixie (TV 1.5.5): seasons that can't be read are said on the page; the rest of it still loads.
        val read = runSuspendCatching { repository.seasons(details.item.id) }
            .onFailure { Log.w(TAG, "Loading the seasons failed", it) }
        val seasons = read.getOrDefault(emptyList())
        val season = nixieFirstSeason(details.item.id, seasons)
        val next = runSuspendCatching { repository.nextEpisode(details.item.id) }.getOrNull()
        _state.update { it.copy(seasons = seasons, nextEpisode = next, nixieSeasonsUnread = read.isFailure) }
        // Nixie (episode trail): the row lands on the episode the trail came from.
        season?.let { selectSeason(it, details.item.id, focusId = nixieLanding.episodeId) }
    }

    /** The season a show's page opens on (Glacier's rule, see [loadSeries]). */
    private suspend fun nixieFirstSeason(seriesId: UUID, seasons: List<Season>): Season? {
        val regular = seasons.filter { it.number != 0 }.ifEmpty { seasons }
        return seasons.firstOrNull { it.id == routeSeasonId }
            // Nixie (episode trail): the season by its number; of two with one number, the episode's.
            ?: nixieLanding.seasonOf(seasons) { nixieEpisodesOf(seriesId, it) }
            ?: regular.firstOrNull { (it.unwatchedCount ?: 0) > 0 } ?: regular.lastOrNull()
    }

    private var nixieAgain: Job? = null

    /** Nixie (TV 1.5.5): Try again under a show's (or an episode's) buttons: the seasons, or the listed season. */
    fun nixieReadAgain() {
        if (nixieAgain?.isActive == true) return
        val state = _state.value
        val details = state.details ?: return
        val seriesId = if (details.item.kind == ItemKind.Series) details.item.id else details.seriesId ?: return
        nixieAgain = viewModelScope.launch {
            val season = state.season
            if (state.nixieSeasonsUnread) {
                loadSeries(details)
            } else if (season != null) {
                selectSeason(season, seriesId, focusId = details.item.id)
            }
        }
    }

    private suspend fun loadSeasonOf(details: ItemDetails) {
        val seriesId = details.seriesId ?: return
        val seasonId = details.seasonId ?: return
        // Nixie (TV 1.5.5): episodes that can't be read are said on the page; it still has the show's seasons.
        val read = runSuspendCatching { repository.episodes(seriesId, seasonId) }
            .onFailure { Log.w(TAG, "Loading the episode's season failed", it) }
        _state.update { state ->
            val episodes = read.getOrElse { state.nixieListed(seasonId) }
            state.copy(
                episodes = episodes,
                nixieEpisodesUnread = read.isFailure && episodes.isEmpty(),
                nixieEpisodesOf = seasonId,
                season = Season(seasonId, details.item.seasonNumber, "", null),
                focusEpisode = episodes.indexOfFirst { it.id == details.item.id }.coerceAtLeast(0),
            )
        }
        nixieEpisodeSeasons(seriesId) // Nixie (TV 1.1.1, F3)
    }

    // ---- Nixie (TV 1.1.1, F3): the episode page's way up (design rule 8): Go to show and the season chips

    /** The show whose seasons the episode page lists, once per show (an episode switched in place keeps them). */
    private var nixieSeasonsOf: UUID? = null

    /** The show's seasons for the episode page's chips, behind the page (never waited for); none on a failure. */
    private fun nixieEpisodeSeasons(seriesId: UUID) {
        if (nixieSeasonsOf == seriesId && _state.value.seasons.isNotEmpty()) return
        nixieSeasonsOf = seriesId
        viewModelScope.launch {
            runSuspendCatching { repository.seasons(seriesId) }
                .onSuccess { seasons ->
                    _state.update { if (it.details?.seriesId == seriesId) it.copy(seasons = seasons) else it }
                }
                .onFailure { Log.w(TAG, "Loading the show's seasons for the episode page failed", it) }
        }
    }

    /** A season chip on the episode page: its episodes in the row below; the page's episode stays. */
    fun nixieShowSeason(season: Season) {
        val seriesId = _state.value.details?.seriesId ?: return
        viewModelScope.launch { selectSeason(season, seriesId, focusId = _state.value.item?.id) }
    }

    /** The episode page's "Go to show": the show's page, on the season looked at (the trail's show, EpisodeTrail). */
    fun nixieGoToShow() {
        val details = _state.value.details ?: return
        EpisodeTrail.of(details, lookedAt = _state.value.season).show?.let { navigate(it.route) }
    }

    private suspend fun nixieEpisodesOf(seriesId: UUID, season: Season): List<MediaItem> =
        runSuspendCatching { repository.episodes(seriesId, season.id) }.getOrDefault(emptyList())

    /** Nixie (episode trail): a crumb of the episode page's trail: the show's page as that crumb opens it. */
    fun nixieOpenTrail(route: DetailRoute) = navigate(route)

    private suspend fun loadCollection(details: ItemDetails) {
        val items = repository.collectionItems(details.item.id)
        // The PIN given for the collection counts for its movies too.
        if (details.item.id.toString() in parental.unlockedItems.value) {
            items.forEach {
                parental.unlock(it.id.toString())
            }
        }
        _state.update { it.copy(collectionItems = items) }
    }

    /** Design: a collection plays the title in progress, else the first one not yet watched. People or seasons in it do not play. */
    fun collectionNext(): MediaItem? {
        val items = _state.value.collectionItems.filter { it.kind in PLAYABLE_IN_COLLECTION }
        return items.firstOrNull { it.progress != null } ?: items.firstOrNull { !it.played } ?: items.firstOrNull()
    }

    /** A collection with nothing to watch plays its music: songs, albums and playlists in their order. */
    fun collectionHasMusic(): Boolean = _state.value.collectionItems.any { it.kind in MusicInCollection }

    private fun playCollectionMusic(from: MediaItem? = null) {
        val collection = _state.value.item ?: return
        val items = _state.value.collectionItems.filter { it.kind in MusicInCollection }
        if (items.isEmpty()) return
        viewModelScope.launch {
            runSuspendCatching {
                val songs = music.tracks(items.filter { it.kind == ItemKind.Song }.map { it.id }).associateBy { it.id }
                items.flatMap { item ->
                    when (item.kind) {
                        ItemKind.Song -> listOfNotNull(songs[item.id])
                        ItemKind.Album -> music.albumTracks(item.id)
                        else -> music.playlistTracks(item.id)
                    }
                }
            }
                .onSuccess { tracks ->
                    if (tracks.isEmpty()) return@onSuccess
                    musicPlayback.playTracks(null, collection.title, tracks, startTrackId = from?.id?.toString())
                    navigate(MusicRoute())
                }
                .onFailure { Log.w(TAG, "Loading the collection's music failed", it) }
        }
    }

    /** A song of a collection plays with the collection's music around it. */
    fun playCollectionSong(song: MediaItem) = playCollectionMusic(from = song)

    /** A season of a collection opens its show on that season. */
    fun openSeason(season: MediaItem) {
        val seriesId = season.seriesId ?: return openItem(season)
        navigate(DetailRoute(seriesId.toString(), themeArea = seriesId.toString(), seasonId = season.id.toString()))
    }

    fun openPerson(person: MediaItem) = navigate(
        PersonRoute(person.id.toString(), fromTitle = _state.value.item?.title),
    )

    fun selectSeason(season: Season) {
        val seriesId = _state.value.item?.id ?: return
        viewModelScope.launch { selectSeason(season, seriesId) }
    }

    /** The episode row lands on [focusId] if given, else on the first unwatched episode. */
    private suspend fun selectSeason(
        season: Season,
        seriesId: UUID,
        focusId: UUID? = null,
    ) {
        _state.update { it.copy(season = season) }
        val read = runSuspendCatching { repository.episodes(seriesId, season.id) }
            .onFailure { Log.w(TAG, "Loading episodes failed", it) }
        _state.update { state ->
            if (state.season?.id != season.id) return@update state
            // Nixie (TV 1.5.5): a read that fails keeps this season's episodes already listed, and says so with none.
            val episodes = read.getOrElse { state.nixieListed(season.id) }
            val focus = episodes.indexOfFirst { it.id == focusId }.takeIf { it >= 0 }
                ?: episodes.indexOfFirst { !it.played }.takeIf { it >= 0 } ?: 0
            state.copy(
                episodes = episodes,
                focusEpisode = focus,
                nixieEpisodesUnread = read.isFailure && episodes.isEmpty(),
                nixieEpisodesOf = season.id,
            )
        }
    }

    /** Nixie (TV 1.5.5): the episodes listed, when they are [seasonId]'s. */
    private fun DetailState.nixieListed(seasonId: UUID): List<MediaItem> =
        if (nixieEpisodesOf == seasonId) episodes else emptyList()

    /** The episode of show [seriesId] to show after [stoppedId] played: it, or the next one once watched to the end. */
    private suspend fun episodeAfter(stoppedId: UUID, seriesId: UUID?): ItemDetails? {
        if (seriesId == null) return null
        val stopped = repository.details(stoppedId)
        if (stopped.item.kind != ItemKind.Episode || stopped.seriesId != seriesId) return null
        if (!stopped.item.played) return stopped
        val next = runSuspendCatching { repository.nextEpisode(seriesId) }.getOrNull() ?: return stopped
        return runSuspendCatching { repository.details(next.id) }.getOrDefault(stopped)
    }

    /** Episode pages switch in place when another episode of the season is picked (design). */
    fun showEpisode(episode: MediaItem) {
        if (episode.id == itemId) return
        itemId = episode.id
        load()
    }

    fun play(fromStart: Boolean = false) {
        val current = _state.value
        val item = current.item ?: return
        val target = when (item.kind) {
            ItemKind.Series -> current.nextEpisode ?: current.episodes.firstOrNull() ?: return

            ItemKind.Collection -> collectionNext()?.also {
                if (it.kind == ItemKind.Series) {
                    return playShow(it)
                }
            } ?: return playCollectionMusic()

            else -> item
        }
        // The tracks the chips show are the ones that play: the player takes them instead of working them out again.
        if (target.id == item.id && trackSelections.get(item.id) == null) {
            current.selection?.let { trackSelections.set(item.id, it) }
        }
        navigate(PlayerRoute(target.id.toString(), fromStart))
    }

    /** A show of a collection plays where it stands; with nothing left to watch its page opens. */
    private fun playShow(show: MediaItem) {
        viewModelScope.launch {
            val episode = runSuspendCatching { repository.nextEpisode(show.id) }
                .onFailure { Log.w(TAG, "Loading the next episode failed", it) }
                .getOrNull()
            if (episode != null) navigate(PlayerRoute(episode.id.toString())) else openItem(show)
        }
    }

    /** A video of the page (an artist's music video, a playlist's video), the rest of them following it. */
    fun playVideo(video: MediaItem) {
        val item = _state.value.item ?: return
        // Music videos play in the music player: an artist's with the artist's other videos, a playlist's with its songs.
        if (video.kind == ItemKind.MusicVideo) {
            if (item.kind == ItemKind.Artist) return playArtistVideos(from = video)
            if (item.kind == ItemKind.Playlist) return navigate(MusicRoute(item.id.toString(), video.id.toString()))
        }
        pin.openTitle(ageFilter, video.id, video.title, video.officialRating) {
            navigate(PlayerRoute(video.id.toString(), queueOf = item.id.toString()))
        }
    }

    /** Options for a video of the page (holding OK, or the menu key). */
    fun videoOptions(video: MediaItem) {
        val item = _state.value.item ?: return
        val target = MusicTarget(
            title = video.title,
            subtitle = video.parentTitle,
            tracks = { music.tracks(listOf(video.id)) },
        )
        if (item.kind != ItemKind.Playlist) return musicActions.open(target)
        // On a playlist's page it can leave the playlist: its entries there are asked for first.
        viewModelScope.launch {
            val entries = runSuspendCatching { music.playlistQueue(item.id) }
                .onFailure { Log.w(TAG, "Loading the playlist's entries failed", it) }
                .getOrDefault(emptyList())
                .filter { it.id == video.id }
                .mapNotNull { it.playlistItemId }
            musicActions.open(
                MusicTarget(
                    title = target.title,
                    subtitle = target.subtitle,
                    tracks = target.tracks,
                    playlistId = item.id.takeIf { entries.isNotEmpty() },
                    playlistEntryIds = entries,
                ),
            )
        }
    }

    /** An artist's music videos in the music player, from [from] or from the first. */
    fun playArtistVideos(from: MediaItem? = null) {
        val item = _state.value.item ?: return
        val videos = _state.value.artistVideos.takeIf { it.isNotEmpty() } ?: return
        musicPlayback.playSongs(item.title, videos.map { it.id }, startTrackId = from?.id?.toString())
        navigate(MusicRoute())
    }

    /** Album, artist or playlist in the music player, from [track] or from the start. */
    fun playMusic(track: MusicTrack? = null) {
        val item = _state.value.item ?: return
        navigate(MusicRoute(item.id.toString(), track?.id?.toString()))
    }

    /** Options for one song of the page (hold OK, or the menu key). */
    fun trackOptions(track: MusicTrack) {
        val item = _state.value.item ?: return
        val entry = track.playlistItemId.takeIf { item.kind == ItemKind.Playlist }
        musicActions.open(
            MusicTarget(
                title = track.title,
                subtitle = listOfNotNull(track.artist, track.album).joinToString(" · ").ifEmpty { null },
                tracks = { listOf(track) },
                mixFrom = track.id.takeUnless { track.isVideo },
                playlistId = item.id.takeIf { entry != null },
                playlistEntryIds = listOfNotNull(entry),
            ),
        )
    }

    /** Options for every song of the album, artist or playlist. */
    fun sourceOptions() {
        val item = _state.value.item ?: return
        musicActions.open(
            MusicTarget(
                title = item.title,
                subtitle = item.parentTitle,
                // Albums, artists and playlists have their instant mix beside Shuffle, not in their options.
                tracks = {
                    val state = _state.value
                    when (item.kind) {
                        ItemKind.Artist -> music.artistTracks(item.id, state.artistAlbums.ifEmpty { null })
                        ItemKind.Playlist -> music.playlistQueue(item.id)
                        else -> state.musicTracks.ifEmpty { music.albumTracks(item.id) }
                    }
                },
                // An artist's music videos are offered apart from the songs.
                videos = if (item.kind == ItemKind.Artist && _state.value.artistVideos.isNotEmpty()) {
                    { music.tracks(_state.value.artistVideos.map { it.id }) }
                } else {
                    null
                },
            ),
        )
    }

    /** After songs went in or out: the songs and the item's counts. */
    private fun reloadPlaylist() {
        viewModelScope.launch {
            runSuspendCatching {
                Triple(repository.details(itemId), music.playlistQueue(itemId), repository.playlistVideos(itemId))
            }
                .onSuccess { (details, tracks, videos) ->
                    _state.update {
                        it.copy(
                            details = details,
                            musicTracks = tracks,
                            playlistVideos = videos.filterNot { v -> v.kind == ItemKind.MusicVideo },
                        )
                    }
                }
        }
    }

    /** Album, artist or playlist in the music player in a random order, as Shuffle in Jellyfin's web client. */
    fun shuffleMusic() {
        val item = _state.value.item ?: return
        navigate(MusicRoute(item.id.toString(), shuffle = true))
    }

    /** Songs like the album, artist or playlist, picked by the server, in the music player. */
    fun playInstantMix() {
        val item = _state.value.item ?: return
        viewModelScope.launch {
            val tracks = runSuspendCatching { music.instantMix(item.id) }
                .onFailure { Log.w(TAG, "Loading the instant mix failed", it) }
                .getOrDefault(emptyList())
            if (tracks.isEmpty()) return@launch toast(R.string.music_mix_failed)
            musicPlayback.playTracks(ItemKind.Other, item.title, tracks)
            navigate(MusicRoute())
        }
    }

    fun playTrailer() {
        val item = _state.value.item ?: return
        navigate(TrailerRoute(item.id.toString()))
    }

    fun toggleFavorite() {
        val item = _state.value.item ?: return
        val favorite = !item.isFavorite
        updateItem { it.copy(isFavorite = favorite) }
        viewModelScope.launch {
            runSuspendCatching { repository.setFavorite(item.id, favorite) }
                .onSuccess { toast(if (favorite) R.string.favorite_added else R.string.favorite_removed) }
                .onFailure {
                    updateItem { current -> current.copy(isFavorite = !favorite) }
                    toast(MarkFailed.message(it)) // Nixie (TV 1.2.0): says why, it went back without a word
                }
        }
    }

    fun togglePlayed() {
        val item = _state.value.item ?: return
        if (item.kind == ItemKind.Collection) return toggleCollectionPlayed(item)
        // Nixie: Seen again while the Undo is open puts the episodes back as they were.
        if (nixieWatched.isOpen(item.id)) return nixieUndoWatched(item.id, item.id)
        val played = !item.played
        val before = _state.value
        updateItem(playedMark(played))
        if (item.kind == ItemKind.Series) {
            // The button marks the whole show: its episode row and season counts follow at once.
            markSeasonsAndEpisodes(played)
        } else {
            val marked = playedMark(played)
            _state.update { state ->
                state.copy(
                    episodes = state.episodes.map { if (it.id == item.id) marked(it) else it },
                )
            }
        }
        viewModelScope.launch {
            // Nixie: what the episodes were at, for the Undo.
            val nixieBefore = if (item.kind == ItemKind.Series && played) nixieWatched.snapshot(item.id) else null
            nixieMark { repository.setPlayed(item.id, played) } // Nixie (TV 1.5.5): and no older read after it
                .onSuccess {
                    toast(
                        when {
                            item.kind == ItemKind.Album && played -> R.string.marked_heard
                            item.kind == ItemKind.Album -> R.string.marked_unheard
                            played -> R.string.marked_watched
                            else -> R.string.marked_unwatched
                        },
                    )
                    nixieOfferUndo(item.id, nixieBefore, R.string.nixie_marked_watched_undo) // Nixie
                    // A whole show or collection changes its episodes or movies too.
                    if (item.kind == ItemKind.Series) reloadShowState(item.id)
                    if (item.kind == ItemKind.Collection) loadCollection(_state.value.details ?: return@onSuccess)
                }
                .onFailure {
                    updateItem { item }
                    toast(MarkFailed.message(it)) // Nixie (TV 1.2.0): says why, it went back without a word
                    if (item.kind == ItemKind.Series) {
                        restoreSeasonsAndEpisodes(before)
                    } else {
                        _state.update { state ->
                            state.copy(
                                episodes = state.episodes.map { if (it.id == item.id) item else it },
                            )
                        }
                    }
                }
        }
    }

    /** The server drops the resume point both ways; the resume button and the episode row follow at once. */
    private fun playedMark(played: Boolean): (MediaItem) -> MediaItem =
        { it.copy(played = played, progress = null, remainingMinutes = null, resumePositionMs = 0) }

    /**
     * Marks a whole show ([seasonId] null) or one season at once, before the server answers: the listed
     * episodes and the seasons' unwatched counts. Unwatched, only the listed season's count is known.
     */
    private fun markSeasonsAndEpisodes(played: Boolean, seasonId: UUID? = null) {
        val marked = playedMark(played)
        _state.update { state ->
            val listed = state.season?.id
            state.copy(
                episodes = if (seasonId == null || seasonId == listed) state.episodes.map(marked) else state.episodes,
                seasons = state.seasons.map { season ->
                    if (seasonId != null && season.id != seasonId) {
                        season
                    } else {
                        season.copy(
                            unwatchedCount = when {
                                played -> 0
                                season.id == listed -> state.episodes.size
                                else -> season.unwatchedCount?.takeIf { it > 0 }
                            },
                        )
                    }
                },
            )
        }
    }

    /** After a failed marking: the episodes (while their season is still listed) and seasons as they were. */
    private fun restoreSeasonsAndEpisodes(before: DetailState) {
        _state.update { state ->
            state.copy(
                episodes = if (state.season?.id == before.season?.id) before.episodes else state.episodes,
                seasons = before.seasons,
            )
        }
    }

    /** After a show or one of its seasons was marked: seasons, the listed season's episodes and the next episode as the server has them. */
    private suspend fun reloadShowState(seriesId: UUID) {
        val seasons = runSuspendCatching { repository.seasons(seriesId) }
            .onFailure { Log.w(TAG, "Reloading the seasons failed", it) }
            .getOrNull()
        val next = runSuspendCatching { repository.nextEpisode(seriesId) }.getOrNull()
        _state.update {
            // Nixie (TV 1.5.5): seasons that weren't read before are there now
            val unread = it.nixieSeasonsUnread && seasons == null
            it.copy(seasons = seasons ?: it.seasons, nextEpisode = next, nixieSeasonsUnread = unread)
        }
        val listed = _state.value.season ?: nixieFirstSeason(seriesId, seasons.orEmpty()) ?: return
        selectSeason(seasons?.firstOrNull { it.id == listed.id } ?: listed, seriesId)
    }

    fun openSeasonOptions(season: Season) = _state.update { it.copy(seasonSheet = season) }

    fun closeSeasonOptions() = _state.update { it.copy(seasonSheet = null) }

    /** Marks one season of the show watched or unwatched (the server marks its episodes). */
    fun toggleSeasonPlayed(season: Season) {
        val show = _state.value.item ?: return
        if (show.kind != ItemKind.Series) return
        // Nixie: the same choice again while the Undo is open puts the episodes back as they were.
        if (nixieWatched.isOpen(season.id)) return nixieUndoWatched(show.id, season.id)
        val before = _state.value
        // The sheet's copy of the season may be older than the page's.
        val played = !(before.seasons.firstOrNull { it.id == season.id } ?: season).played
        _state.update { it.copy(seasonSheet = null) }
        markSeasonsAndEpisodes(played, season.id)
        // A show with a season left to watch is not seen.
        if (!played) updateItem { it.copy(played = false) }
        viewModelScope.launch {
            // Nixie: what the episodes were at, for the Undo.
            val nixieBefore = if (played) nixieWatched.snapshot(season.id) else null
            nixieMark { repository.setPlayed(season.id, played) } // Nixie (TV 1.5.5)
                .onSuccess {
                    toast(if (played) R.string.marked_watched else R.string.marked_unwatched)
                    nixieOfferUndo(season.id, nixieBefore, R.string.nixie_season_marked_watched_undo) // Nixie
                    // The show's own seen state follows from its seasons.
                    runSuspendCatching { repository.details(show.id).item.played }
                        .onSuccess { shown -> updateItem { it.copy(played = shown) } }
                    reloadShowState(show.id)
                }
                .onFailure {
                    Log.w(TAG, "Marking the season failed", it)
                    updateItem { show }
                    restoreSeasonsAndEpisodes(before)
                    toast(MarkFailed.message(it)) // Nixie (TV 1.5.5): the season went back without a word
                }
        }
    }

    /**
     * A collection is seen when everything in it to watch is. Music, people and the like in it stay as they are,
     * so a mixed collection marks its titles one by one; the server would mark its songs too.
     */
    private fun toggleCollectionPlayed(collection: MediaItem) {
        val items = _state.value.collectionItems
        val watchable = items.filter { it.kind in WatchableInCollection }
        if (watchable.isEmpty()) return
        val played = !watchable.all { it.played }
        val mixed = watchable.size < items.size
        _state.update { state ->
            state.copy(
                collectionItems = state.collectionItems.map {
                    if (it.kind in WatchableInCollection) {
                        it.copy(played = played)
                    } else {
                        it
                    }
                },
            )
        }
        viewModelScope.launch {
            runSuspendCatching {
                if (mixed) {
                    watchable.forEach {
                        repository.setPlayed(it.id, played)
                    }
                } else {
                    repository.setPlayed(collection.id, played)
                }
            }
                .onSuccess { toast(if (played) R.string.marked_watched else R.string.marked_unwatched) }
                .onFailure {
                    Log.w(TAG, "Marking the collection failed", it)
                    // Nixie (TV 1.5.4): as they were, then as the server has them (some may have been taken): with a
                    // reload that failed too, the titles stayed marked.
                    _state.update { state ->
                        state.copy(collectionItems = MarkFailed.putBack(state.collectionItems, items))
                    }
                    // Nixie (TV 1.2.0); TV 1.5.5: one title of it that is gone is not the collection
                    toast(MarkFailed.message(it, own = !mixed && !repository.nixieOnSilo))
                }
            val details = _state.value.details ?: return@launch
            runSuspendCatching {
                loadCollection(details)
            }.onFailure { Log.w(TAG, "Reloading the collection failed", it) }
        }
    }

    fun openTracks(kind: TrackKind) = _state.update { it.copy(trackPanel = kind) }

    fun closeTracks() = _state.update { it.copy(trackPanel = null) }

    fun pickTrack(
        kind: TrackKind,
        index: Int?,
        label: String,
    ) {
        val current = _state.value.selection ?: TrackSelection(null, null)
        val selection = if (kind == TrackKind.Audio) current.copy(audio = index) else current.copy(subtitle = index)
        trackSelections.set(itemId, selection)
        _state.update { it.copy(selection = selection, trackPanel = null) }
        recordTracks(selection)
        if (kind == TrackKind.Subtitles) nixieKeepSubtitles(index) // Nixie (TV 1.1.1)
        viewModelScope.launch {
            _events.send(
                UiEvent.Toast(
                    if (kind == TrackKind.Audio) R.string.track_audio_set else R.string.track_subtitles_set,
                    listOf(label),
                ),
            )
        }
    }

    /** Nixie (TV 1.1.1): a pick of subtitles here (null: off) is kept for the profile too (KeptSubtitles). */
    private fun nixieKeepSubtitles(index: Int?) {
        // The review (1.1.1): "Remember subtitle choice" off keeps no pick.
        if (!serverPreferences.preferences.value.keepsSubtitles()) return
        val picked = _state.value.details?.tracks?.subtitles?.firstOrNull { it.index == index }?.toKey()
        viewModelScope.launch { settings.update { it.copy(nixieSubtitles = it.nixieSubtitles.afterPick(picked)) } }
    }

    /** A pick here, "subtitles off" included, is what the show's next episode starts with, as in the player. */
    private fun recordTracks(selection: TrackSelection) {
        val details = _state.value.details ?: return
        val tracks = details.tracks ?: return
        val last = lastTracksOf(tracks, selection.audio, selection.subtitle)
        val key = details.showKey()
        viewModelScope.launch { settings.update { it.copy(showTracks = it.showTracks + (key to last)) } }
    }

    /**
     * Another file of the title. Its tracks are other streams: the ones picked
     * carry over by language, else the file's defaults apply. Subtitles off stay off.
     * The pick holds for the movie, or for every episode of the show.
     */
    fun pickVersion(id: String, label: String) {
        val current = _state.value
        val details = current.details ?: return
        val version = details.versions.firstOrNull { it.id == id } ?: return
        val shown = details.forVersion(id)
        val old = current.selection
        val audio = old?.audio
            ?.let { index -> details.tracks?.audio?.firstOrNull { it.index == index } }
            ?.let { closestTrack(it.toKey(), shown.tracks?.audio.orEmpty()) }?.index
            ?: shown.tracks?.defaultAudio
        val subtitle = when {
            old != null && old.subtitle == null -> null

            else ->
                old?.subtitle
                    ?.let { index -> details.tracks?.subtitles?.firstOrNull { it.index == index } }
                    ?.let { closestTrack(it.toKey(), shown.tracks?.subtitles.orEmpty()) }?.index
                    ?: shown.tracks?.subtitleFor(audio)
        }
        val selection = TrackSelection(audio, subtitle, id)
        trackSelections.set(itemId, selection)
        _state.update { it.copy(details = shown, selection = selection, trackPanel = null) }
        viewModelScope.launch {
            versions.remember(details, version)
            _events.send(UiEvent.Toast(R.string.version_set, listOf(label)))
        }
    }

    fun openEpisode(episode: MediaItem) = navigate(
        DetailRoute(episode.id.toString(), themeArea = episode.seriesId?.toString()),
    )

    fun openItem(item: MediaItem) = navigate(routeFor(item))

    /**
     * A title of "More like this" leaves the titles and cast pages opened so far:
     * Back returns to where the first of them was opened from (a library, search).
     */
    fun openSimilar(item: MediaItem) = navigate(routeFor(item), leaveTitles = true)

    /** An album's artist page. */
    fun openArtist() {
        val artistId = _state.value.item?.artistId ?: return
        navigate(DetailRoute(artistId.toString()))
    }

    /** The full music player, from the mini player. */
    fun openNowPlaying() = navigate(MusicRoute())

    fun openPerson(person: CastMember) =
        navigate(PersonRoute(person.id.toString(), fromTitle = _state.value.item?.title, role = person.role))

    private fun updateItem(change: (MediaItem) -> MediaItem) = _state.update { state ->
        state.copy(details = state.details?.let { it.copy(item = change(it.item)) })
    }

    private fun toast(message: Int) {
        viewModelScope.launch { _events.send(UiEvent.Toast(message)) }
    }

    // ---- Nixie: Undo after marking a show or season watched (WatchedUndo) ----

    /** The marking of [parentId] took: with what its episodes were at, its Undo opens, and the toast says how. */
    private fun nixieOfferUndo(
        parentId: UUID,
        before: Map<UUID, ResumeSnapshot>?,
        message: Int,
    ) {
        if (before == null) return
        nixieWatched.open(parentId, before)
        toast(message)
    }

    /** Puts the episodes of [parentId] (the show [showId] or one of its seasons) back as they were. */
    private fun nixieUndoWatched(showId: UUID, parentId: UUID) {
        _state.update { it.copy(seasonSheet = null) }
        viewModelScope.launch {
            toast(
                when (nixieWatched.undo(parentId)) {
                    WatchedUndoResult.Restored -> R.string.nixie_watched_undone
                    is WatchedUndoResult.Partly -> R.string.nixie_watched_undone_partly
                    WatchedUndoResult.Failed -> R.string.nixie_watched_not_undone
                    WatchedUndoResult.Gone -> return@launch
                },
            )
            runSuspendCatching { repository.details(showId).item.played }
                .onSuccess { shown -> updateItem { it.copy(played = shown) } }
            reloadShowState(showId)
        }
    }

    private fun navigate(route: Any, leaveTitles: Boolean = false) {
        viewModelScope.launch { _events.send(UiEvent.Navigate(route, leaveTitles = leaveTitles)) }
    }

    private companion object {
        const val TAG = "Detail"
        val PLAYABLE_IN_COLLECTION = setOf(ItemKind.Movie, ItemKind.Series, ItemKind.Episode, ItemKind.MusicVideo)
    }
}
