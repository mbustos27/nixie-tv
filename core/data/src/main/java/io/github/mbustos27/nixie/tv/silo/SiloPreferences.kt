// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// SwallowedException: a language Java has no ISO 639-2 code for is none, by design.
@file:Suppress("SwallowedException")

package io.github.mbustos27.nixie.tv.silo

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.glacier_jellyfin.androidtv.core.data.media.Languages
import io.github.glacier_jellyfin.androidtv.core.data.settings.Language
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.SubtitleMode
import io.github.glacier_jellyfin.androidtv.core.log.Log
import java.text.Collator
import java.util.Locale
import java.util.MissingResourceException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * TV 1.1 (E): a Silo profile's audio and subtitle preferences, the same in every Silo app. Read and written in one
 * place, Silo's settings (its settings contract, checked on the QA server): resolved for the profile
 * (`settings/values/effective`) and written at the profile's scope (`PUT settings/values/{key}?scope=profile`; no
 * preference is the profile's value removed, `DELETE`). The keys: `playback.audio_language` and
 * `playback.subtitle_language` (language tags: `jpn` is kept as `ja`), `playback.subtitle_mode` (only auto, always and
 * off), `playback.show_forced_subtitles`, `playback.auto_play_next`. Glacier's "only forced" is off with forced
 * subtitles shown; "none" is off without them. What Silo has no setting for (play the default track, remember the audio
 * and subtitle picks) stays on this TV, per profile. The language list is this TV's own.
 */
@Singleton
class SiloPreferences internal constructor(private val local: () -> SharedPreferences?) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) },
    )

    /** The profile's preferences: Silo's resolved settings, and this TV's own switches. Throws [SiloError]. */
    suspend fun read(silo: SiloSession): ServerPreferences {
        val values = silo.get(EFFECTIVE + KEYS.joinToString("") { "&keys=$it" }.replaceFirst('&', '?')).obj()
        return fromEffective(values).withLocal(silo)
    }

    /** [changed] saved: what Silo keeps, on Silo (only what changed from [before]); the rest on this TV. Throws [SiloError]. */
    suspend fun write(
        silo: SiloSession,
        before: ServerPreferences,
        changed: ServerPreferences,
    ) {
        for ((key, value) in settingsChanged(before, changed)) {
            val path = "/api/v2/settings/values/$key?scope=profile"
            if (value == JsonNull) {
                try {
                    silo.send("DELETE", path)
                } catch (e: SiloError) {
                    if (e.status != NOT_FOUND) throw e // no value at the profile's scope: nothing to remove
                }
            } else {
                silo.send("PUT", path, buildJsonObject { put("value", value) })
            }
        }
        local()?.edit()?.apply {
            val key = keyOf(silo)
            putBoolean("$key.default_audio", changed.playDefaultAudioTrack)
            putBoolean("$key.remember_audio", changed.rememberAudio)
            putBoolean("$key.remember_subtitles", changed.rememberSubtitles)
        }?.apply()
    }

    /**
     * [read], or null (logged) when Silo couldn't be asked: ServerPreferencesRepository's refresh on Silo.
     * TV 1.1.1: [failed] hears why (Silo not reached, or Silo's refusal), so Settings doesn't call a refusal unreachable.
     */
    suspend fun refresh(silo: SiloSession, failed: (SiloError) -> Unit = {}): ServerPreferences? = try {
        read(silo)
    } catch (e: SiloError) {
        Log.w(TAG, "Loading the profile's preferences from Silo failed (${e.failure} ${e.status} ${e.code.orEmpty()})")
        failed(e)
        null
    }

    /** The preferences read fresh, [transform]ed and saved; the saved ones, or null (logged) when that failed. */
    suspend fun update(silo: SiloSession, transform: (ServerPreferences) -> ServerPreferences): ServerPreferences? =
        try {
            val before = read(silo)
            transform(before).also { write(silo, before, it) }
        } catch (e: SiloError) {
            Log.w(TAG, "Saving the profile's preferences on Silo failed (${e.failure} ${e.status})")
            null
        }

    /** The languages to pick from: this TV's own list, ISO 639-2 codes named in the device language. */
    fun languages(): List<Language> = Locale.getISOLanguages().mapNotNull { two ->
        val code = iso3(two) ?: return@mapNotNull null
        Language(code, Languages.name(code) ?: Locale(two).getDisplayLanguage(Locale.getDefault()))
    }.filter { it.name.isNotBlank() }.distinctBy { it.code }.sortedWith(compareBy(Collator.getInstance()) { it.name })

    private fun ServerPreferences.withLocal(silo: SiloSession): ServerPreferences {
        val prefs = local() ?: return this
        val key = keyOf(silo)
        return copy(
            playDefaultAudioTrack = prefs.getBoolean("$key.default_audio", playDefaultAudioTrack),
            rememberAudio = prefs.getBoolean("$key.remember_audio", rememberAudio),
            rememberSubtitles = prefs.getBoolean("$key.remember_subtitles", rememberSubtitles),
        )
    }

    private fun keyOf(silo: SiloSession) = "${silo.serverId}|${silo.userId}"

    companion object {
        private const val TAG = "SiloPreferences"
        private const val PREFS = "nixie_silo_preferences"
        private const val EFFECTIVE = "/api/v2/settings/values/effective"
        private const val AUDIO = "playback.audio_language"
        private const val SUBTITLES = "playback.subtitle_language"
        private const val MODE = "playback.subtitle_mode"
        private const val FORCED = "playback.show_forced_subtitles"
        private const val AUTO_PLAY_NEXT = "playback.auto_play_next"
        private const val NOT_FOUND = 404
        private val KEYS = listOf(AUDIO, SUBTITLES, MODE, FORCED, AUTO_PLAY_NEXT)

        /** No test needs the TV's own switches. */
        internal fun standalone() = SiloPreferences { null }

        /** The preferences in Silo's resolved settings (`EffectiveSettingCollection`); a missing one keeps its default. */
        fun fromEffective(root: JsonObject): ServerPreferences {
            val values = (root["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .associate { it.text("key").orEmpty() to it["value"] }
            val defaults = ServerPreferences()
            return defaults.copy(
                audioLanguage = language(values[AUDIO]),
                subtitleLanguage = language(values[SUBTITLES]),
                subtitleMode = modeOf(values[MODE].string(), values[FORCED].flag() ?: true) ?: defaults.subtitleMode,
                nextEpisodeAutoPlay = (values[AUTO_PLAY_NEXT] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                    ?: defaults.nextEpisodeAutoPlay,
            )
        }

        /** Silo's subtitle mode (auto, always, off) and its forced-subtitles switch as Glacier's mode. */
        private fun modeOf(mode: String?, forced: Boolean): SubtitleMode? = when (mode?.lowercase()) {
            "auto" -> SubtitleMode.Smart
            "always" -> SubtitleMode.Always
            "off" -> if (forced) SubtitleMode.OnlyForced else SubtitleMode.None
            else -> null
        }

        /** Glacier's mode as Silo's subtitle mode and, where it says, its forced-subtitles switch (null: as it is). */
        private fun settingsOf(mode: SubtitleMode): Pair<String, Boolean?> = when (mode) {
            SubtitleMode.Default, SubtitleMode.Smart -> "auto" to null
            SubtitleMode.Always -> "always" to null
            SubtitleMode.OnlyForced -> "off" to true
            SubtitleMode.None -> "off" to false
        }

        /**
         * The settings that changed from [before] to [after], as Silo keeps them (a language as given, [JsonNull] for
         * no preference); empty when nothing Silo keeps changed.
         */
        fun settingsChanged(before: ServerPreferences, after: ServerPreferences): List<Pair<String, JsonElement>> =
            buildList {
                if (before.audioLanguage != after.audioLanguage) add(AUDIO to after.audioLanguage.toJson())
                if (before.subtitleLanguage != after.subtitleLanguage) add(SUBTITLES to after.subtitleLanguage.toJson())
                if (before.subtitleMode != after.subtitleMode) {
                    val (mode, forced) = settingsOf(after.subtitleMode)
                    add(MODE to JsonPrimitive(mode))
                    forced?.let { add(FORCED to JsonPrimitive(it)) }
                }
                if (before.nextEpisodeAutoPlay != after.nextEpisodeAutoPlay) {
                    add(AUTO_PLAY_NEXT to JsonPrimitive(after.nextEpisodeAutoPlay))
                }
            }

        private fun JsonElement?.flag(): Boolean? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

        private fun String?.toJson(): JsonElement = this?.let(::JsonPrimitive) ?: JsonNull

        private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

        /** Silo's language (BCP 47 or ISO 639, canonical) as the ISO 639-2 code the pickers use; null for none or "original". */
        internal fun language(value: JsonElement?): String? {
            val text = value.string()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (text.startsWith("x-", ignoreCase = true)) return null // x-silo-original: each item's own
            val primary = text.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
            return if (primary.length == 3) primary else iso3(primary)
        }

        private fun iso3(two: String): String? = try {
            Locale(two).isO3Language.takeIf { it.length == 3 }
        } catch (e: MissingResourceException) {
            null
        }
    }
}
