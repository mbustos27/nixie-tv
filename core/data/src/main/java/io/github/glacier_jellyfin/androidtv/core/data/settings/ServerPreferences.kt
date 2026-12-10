package io.github.glacier_jellyfin.androidtv.core.data.settings

import io.github.glacier_jellyfin.androidtv.core.data.Session
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.Languages
import io.github.glacier_jellyfin.androidtv.core.log.Log
import java.text.Collator
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.localizationApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.api.SubtitlePlaybackMode
import org.jellyfin.sdk.model.api.UserConfiguration

/** Which subtitles start with playback; the server picks them (Jellyfin subtitle mode). */
enum class SubtitleMode(internal val api: SubtitlePlaybackMode) {
    Default(SubtitlePlaybackMode.DEFAULT),
    Smart(SubtitlePlaybackMode.SMART),
    OnlyForced(SubtitlePlaybackMode.ONLY_FORCED),
    Always(SubtitlePlaybackMode.ALWAYS),
    None(SubtitlePlaybackMode.NONE),
}

/**
 * Audio and subtitle preferences from the user's Jellyfin configuration, so
 * they are the same in every Jellyfin client. The server applies languages,
 * the default flag and the subtitle mode when it picks the tracks; the two
 * "remember" switches are applied by the player (see [rememberedTracks]).
 */
data class ServerPreferences(
    /** ISO 639-2 code as the server keeps it; null plays the original (default) track. */
    val audioLanguage: String? = null,
    val playDefaultAudioTrack: Boolean = true,
    val rememberAudio: Boolean = true,
    /** Null: no preferred language. */
    val subtitleLanguage: String? = null,
    val subtitleMode: SubtitleMode = SubtitleMode.Smart,
    val rememberSubtitles: Boolean = true,
    // Nixie: the user's "play the next episode automatically" (EnableNextEpisodeAutoPlay), the same in every client.
    val nextEpisodeAutoPlay: Boolean = true,
)

/** A language the server knows, for the language pickers. */
data class Language(val code: String, val name: String)

/**
 * Nixie (TV 1.1.1): why the last [ServerPreferencesRepository.refresh] got no preferences: the server wasn't reached, or
 * it answered with a refusal (Silo's 404 for a settings route it lacks said "cannot be reached" in Settings before).
 */
enum class PreferencesFailure {
    Unreachable,
    Refused,
    ;

    companion object {
        /**
         * Nixie (TV 1.2, the TV 1.1.1 sound review's Minor 5): what an HTTP failure [status] says. A gateway's 502 or 504,
         * or a 503, says the server behind it wasn't reached; any other status is the server's own refusal.
         */
        fun ofStatus(status: Int): PreferencesFailure = if (status in NOT_REACHED) Unreachable else Refused

        private val NOT_REACHED = setOf(502, 503, 504)
    }
}

@Singleton
class ServerPreferencesRepository @Inject constructor(
    private val sessions: SessionManager,
    // Nixie (TV 1.1, E): a Silo profile's preferences are Silo's own (the profile and its resolved settings).
    private val nixieSilo: io.github.mbustos27.nixie.tv.silo.SiloPreferences =
        io.github.mbustos27.nixie.tv.silo.SiloPreferences.standalone(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    private val _preferences = MutableStateFlow<ServerPreferences?>(null)

    /** Null until loaded, or when the server could not be reached. */
    val preferences: StateFlow<ServerPreferences?> = _preferences.asStateFlow()

    private var languages: List<Language>? = null

    init {
        scope.launch {
            sessions.session.distinctUntilChangedBy { it?.user?.userId to it?.server?.id }.collect {
                _preferences.value = null
                languages = null
                if (it != null) refresh()
            }
        }
    }

    /** Nixie (TV 1.1.1): why the last [refresh] got nothing; null when it got the preferences. */
    @Volatile
    var lastFailure: PreferencesFailure? = null
        private set

    /** Loads the preferences again; other clients may have changed them. */
    suspend fun refresh(): ServerPreferences? = withContext(Dispatchers.IO) {
        val session = sessions.session.value ?: return@withContext null
        session.silo?.let { silo ->
            // Nixie (TV 1.1, E): Silo's own resolved settings
            var failure = PreferencesFailure.Unreachable
            val read = nixieSilo.refresh(silo) { e ->
                // Nixie (TV 1.1.1): Silo answered, with a refusal; TV 1.2: a gateway's 502 is no answer of Silo's
                if (e.failure !=
                    io.github.mbustos27.nixie.tv.silo.SiloFailure.Unreachable
                ) {
                    failure = PreferencesFailure.ofStatus(e.status)
                }
            }
            lastFailure = failure.takeIf { read == null }
            if (read != null && sessions.session.value === session) _preferences.value = read
            return@withContext read
        }
        try {
            session.api.userApi.getCurrentUser().content.configuration?.toPreferences()
                ?.also { if (sessions.session.value === session) _preferences.value = it }
                // Nixie (TV 1.2): an answer without the configuration is the server's, not an unreachable server
                .also { lastFailure = if (it == null) PreferencesFailure.Refused else null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidStatusException) {
            Log.w(TAG, "Loading the user configuration was refused (${e.status})")
            // Nixie (TV 1.1.1): an answer, not an unreachable server; TV 1.2: but a gateway's 502 is none
            lastFailure = PreferencesFailure.ofStatus(e.status)
            null
        } catch (e: Exception) {
            Log.w(TAG, "Loading the user configuration failed", e)
            lastFailure = PreferencesFailure.Unreachable
            null
        }
    }

    /**
     * Saves a change on the server. The configuration is read fresh first so
     * fields Glacier does not show (and changes from other clients) survive.
     */
    suspend fun update(transform: (ServerPreferences) -> ServerPreferences): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val session = sessions.session.value ?: return@withLock false
            session.silo?.let { silo ->
                // Nixie (TV 1.1, E)
                val saved = nixieSilo.update(silo, transform) ?: return@withLock false
                if (sessions.session.value === session) _preferences.value = saved
                return@withLock true
            }
            try {
                val api = session.api
                val config = api.userApi.getCurrentUser().content.configuration ?: return@withLock false
                val changed = transform(config.toPreferences())
                api.userApi.updateUserConfiguration(session.userId, config.with(changed))
                if (sessions.session.value === session) _preferences.value = changed
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Saving the user configuration failed", e)
                false
            }
        }
    }

    /**
     * The server's languages, named in the device language and sorted by that
     * name. Only languages with a two-letter code: the full list also has
     * hundreds of historic and regional ones nobody picks for a film.
     */
    suspend fun languages(): List<Language> = withContext(Dispatchers.IO) {
        languages?.let { return@withContext it }
        val session = sessions.session.value ?: return@withContext emptyList()
        if (session.silo != null) return@withContext nixieSilo.languages().also { languages = it } // Nixie (TV 1.1, E)
        try {
            session.api.localizationApi.getCultures().content
                .filter { !it.twoLetterIsoLanguageName.isNullOrBlank() }
                .mapNotNull { culture ->
                    val code = culture.threeLetterIsoLanguageName ?: return@mapNotNull null
                    Language(code, Languages.name(code) ?: culture.displayName)
                }
                .distinctBy { it.code }
                .sortedWith(compareBy(Collator.getInstance()) { it.name })
                .also { languages = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Loading the server's languages failed", e)
            emptyList()
        }
    }

    private val Session.userId: UUID get() = UUID.fromString(user.userId)

    private fun UserConfiguration.toPreferences() = ServerPreferences(
        audioLanguage = audioLanguagePreference?.takeIf { it.isNotBlank() },
        playDefaultAudioTrack = playDefaultAudioTrack,
        rememberAudio = rememberAudioSelections,
        subtitleLanguage = subtitleLanguagePreference?.takeIf { it.isNotBlank() },
        subtitleMode = SubtitleMode.entries.firstOrNull { it.api == subtitleMode } ?: SubtitleMode.Default,
        rememberSubtitles = rememberSubtitleSelections,
        nextEpisodeAutoPlay = enableNextEpisodeAutoPlay, // Nixie
    )

    private fun UserConfiguration.with(preferences: ServerPreferences) = copy(
        audioLanguagePreference = preferences.audioLanguage.orEmpty(),
        playDefaultAudioTrack = preferences.playDefaultAudioTrack,
        rememberAudioSelections = preferences.rememberAudio,
        subtitleLanguagePreference = preferences.subtitleLanguage.orEmpty(),
        subtitleMode = preferences.subtitleMode.api,
        rememberSubtitleSelections = preferences.rememberSubtitles,
    )

    private companion object {
        const val TAG = "ServerPreferences"
    }
}
