// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.PlaybackSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.data.settings.profileKey
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.DeviceCapabilities
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.MediaCapabilityDetector
import io.github.mbustos27.nixie.tv.jellyfin.NixieRetryAfter
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.HttpMethod
import org.jellyfin.sdk.api.client.RawResponse
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.sockets.SocketApi
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.CodecType
import org.jellyfin.sdk.model.api.DeviceProfile
import org.jellyfin.sdk.model.api.DlnaProfileType
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import org.jellyfin.sdk.model.api.ProfileCondition
import org.jellyfin.sdk.model.api.ProfileConditionType
import org.jellyfin.sdk.model.api.ProfileConditionValue
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod

/** One video file on the fake server: its picture and its one audio track. */
internal data class FakeTitle(
    val width: Int,
    val height: Int,
    val videoCodec: String = "hevc",
    val videoProfile: String = "Main 10",
    val level: Int = 153,
    val bitDepth: Int = 10,
    /** The server's VideoRangeType: "SDR", "HDR10", "DOVI", "DOVIWithHDR10", … */
    val range: String = "HDR10",
    val dolbyVisionProfile: Int? = null,
    val audioCodec: String = "eac3",
    val audioProfile: String? = null,
    val channels: Int = 6,
    val container: String = "mkv",
    val videoBitrate: Int = 60_000_000,
    /** Nixie (tv-1.0.1): a subtitle track (index 2), the default one, that the server burns into the picture. */
    val burnedInSubtitle: Boolean = false,
    /** Nixie (TV 1.5.2): the title's subtitles, numbered from 2 in this order; not together with [burnedInSubtitle]. */
    val subtitles: List<FakeSubtitle> = emptyList(),
    /** Nixie (TV 1.5.2): the stream index of the subtitle the server shows when none is asked for; -1 for none. */
    val defaultSubtitle: Int = -1,
) {
    /** The file's bitrate: the picture and its audio track (1 Mbit/s). */
    val bitrate: Int get() = videoBitrate + 1_000_000
}

/**
 * Nixie (TV 1.5.2): one subtitle of a [FakeTitle]. [codec] as the server names it; [external] for a file next to the
 * video. The server decides its delivery from the posted profile as Jellyfin's `StreamBuilder.GetSubtitleProfile` does.
 */
internal data class FakeSubtitle(
    val codec: String,
    val external: Boolean = false,
    /** A server that offers it as a text file whatever the profile says. */
    val alwaysFile: Boolean = false,
) {
    /**
     * Jellyfin's `MediaStream.IsTextFormat`: text is whatever is not on its short list of picture names. A picture codec
     * it does not list ("xsub", "idx") counts as text, which is how a picture subtitle is offered as a text file.
     */
    val serverText: Boolean get() = serverText(codec)

    companion object {
        fun serverText(format: String?): Boolean {
            val name = format.orEmpty().lowercase()
            return "microdvd" in name ||
                (listOf("pgs", "dvdsub", "vobsub", "dvbsub").none { it in name } && name != "sup" && name != "sub")
        }
    }
}

/** What the fake server chose for one PlaybackInfo request. */
internal sealed interface Choice {
    data object DirectPlay : Choice

    /** Nixie (tv-1.0.1): the file repackaged as it is (a container the device doesn't play). */
    data object DirectStream : Choice

    /** Only the audio is converted; the picture is copied as it is. */
    data class CopyVideo(val reasons: List<String>) : Choice

    /** The picture is converted, at most [maxWidth] x [maxHeight] (the profile's limits). */
    data class EncodeVideo(
        val maxWidth: Int?,
        val maxHeight: Int?,
        val reasons: List<String>,
    ) : Choice

    /** Nixie (tv-1.0.1): what the server would have made ([wanted]), refused with NoCompatibleStream. */
    data class Refused(val wanted: Choice) : Choice
}

/** Nixie (tv-1.0.1): a server where this user may not transcode or remux: everything but direct play is refused. */
internal val NO_TRANSCODES: (PlaybackInfoDto, Choice) -> Boolean = { _, choice -> choice != Choice.DirectPlay }

/**
 * A server that decides like Jellyfin's StreamBuilder, cut down to what a video file needs: the direct play profiles
 * (container, codecs) and the codec profiles' conditions (size, level, profile, bit depth, range, audio). Every posted
 * device profile is kept in [asked] and every choice in [choices]. Nothing goes over a network.
 */
internal class FakePlaybackServer(
    private val title: FakeTitle,
    // Nixie (tv-1.0.1): where the bandwidth test goes (a FakeLink); the API itself never leaves this process.
    private val address: String = "http://home.invalid",
    // Nixie (tv-1.0.1): the answers the server refuses with NoCompatibleStream (see NO_TRANSCODES).
    private val refuses: (PlaybackInfoDto, Choice) -> Boolean = { _, _ -> false },
    // Nixie (tv-1.0.1): the HTTP status of each PlaybackInfo answer (401: the token no longer counts).
    private val status: (PlaybackInfoDto) -> Int = { 200 },
    // Nixie (TV 1.0.2, Silo): an HTTP failure as the SDK's OkHttp client raises it: the status and the answer's headers
    // (Retry-After), noted by the interceptor, then an InvalidStatusException that carries only the status.
    private val failure: (PlaybackInfoDto) -> Pair<Int, Map<String, List<String>>>? = { null },
    // Nixie (TV 1.0.2, Silo): a 200 body of the test's own (PlaybackUnavailable, no sources), in place of the fake's.
    private val body: (PlaybackInfoDto) -> String? = { null },
    // Nixie (TV 1.0.2, Silo): the id the file's source carries (a Silo gives each file its own, not the item's id).
    private val sourceId: String = SOURCE,
) {
    val asked: MutableList<PlaybackInfoDto> = java.util.Collections.synchronizedList(mutableListOf())
    val choices: MutableList<Choice> = java.util.Collections.synchronizedList(mutableListOf())

    /** Nixie (tv-1.0.1): the app's settings file, kept from one [repository] to the next (as across a restart). */
    private var settingsStore: MemoryStore<SettingsState>? = null

    /** Nixie (tv-1.0.1): the sessions of the last [repository], to sign out. */
    lateinit var sessions: SessionManager

    /**
     * A signed-in [PlaybackRepository] on this server for a device with [capabilities] whose panel is [mode] and whose
     * UI is [ui], with the bitrate setting at 120 Mbit/s (a cap: no link measurement, no ladder), or [maxBitrate].
     * [deviceId]: the sign-in's own device id (a new sign-in has a new one).
     */
    fun repository(
        capabilities: DeviceCapabilities,
        mode: Pair<Int, Int>?,
        ui: Pair<Int, Int>,
        hdAudio: Boolean = false,
        maxBitrate: io.github.glacier_jellyfin.androidtv.core.data.settings.MaxBitrate =
            io.github.glacier_jellyfin.androidtv.core.data.settings.MaxBitrate.M120,
        deviceId: String = "d",
        // Nixie (TV 1.1.1): HDMI takes IEC 61937 bursts, and the encodings the HDMI device lists
        iec61937: Boolean = false,
        hdmi: Set<Int> = emptySet(),
    ): PlaybackRepository {
        val server = StoredServer("s1", "Home", address, "12.4.0", lastUsedAt = 0)
        val user = StoredUser("s1", USER.toString(), "anna", null, "t", lastUsedAt = 0, deviceId = deviceId)
        val accounts = AccountRepository(MemoryStore(AccountState(servers = listOf(server), users = listOf(user))))
        val jellyfin = Jellyfin(
            JellyfinOptions(
                context = ContextWrapper(null),
                clientInfo = ClientInfo("Nixie for TV", "test"),
                deviceInfo = DeviceInfo(id = "install", name = "Test TV"),
                apiClientFactory = Factory(),
                socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
                minimumServerVersion = Jellyfin.minimumVersion,
            ),
        )
        val sessions = SessionManager(jellyfin, accounts, Authenticator(jellyfin))
        this.sessions = sessions
        runBlocking { check(sessions.open("s1", USER.toString())) }
        val playback = PlaybackSettings(
            maxBitrate = maxBitrate,
            hdAudio = if (hdAudio) {
                io.github.glacier_jellyfin.androidtv.core.data.settings.HdAudioOutput.ServerEac3
            } else {
                io.github.glacier_jellyfin.androidtv.core.data.settings.HdAudioOutput.Glacier
            },
        )
        val profiles = mapOf(profileKey("s1", USER.toString()) to ProfileSettings(playback = playback))
        val store = settingsStore?.also { it.data.value = it.data.value.copy(profiles = profiles) }
            ?: MemoryStore(SettingsState(profiles = profiles)).also { settingsStore = it }
        val settings = SettingsRepository(store, sessions)
        val detector = mockk<MediaCapabilityDetector> {
            every { this@mockk.capabilities } returns capabilities
            every { iec61937() } returns iec61937
            every { hdmiEncodings() } returns hdmi
        }
        return PlaybackRepository(
            sessions,
            detector,
            settings,
            ServerPreferencesRepository(sessions),
            jellyfin,
            DisplayPanel(modeSize = { mode }, uiSize = { ui }),
        )
    }

    private fun answer(dto: PlaybackInfoDto): String {
        asked += dto
        val profile = checkNotNull(dto.deviceProfile) { "PlaybackInfo without a device profile" }
        val video = videoReasons(profile, dto.maxStreamingBitrate)
        val audio = buildList {
            val direct = profile.directPlayProfiles.any {
                it.type == DlnaProfileType.VIDEO && title.audioCodec in it.audioCodec.orEmpty().split(',')
            }
            if (!direct) add("AudioCodecNotSupported")
            val failing = profile.applying(CodecType.VIDEO_AUDIO, title.audioCodec).filterNot(::holds)
            failing.forEach { add(reason(it.property)) }
        }.distinct()
        val choice = when {
            video.isEmpty() && audio.isEmpty() -> Choice.DirectPlay

            video == listOf(CONTAINER) && audio.isEmpty() -> Choice.DirectStream

            video.isEmpty() -> Choice.CopyVideo(audio)

            else -> {
                val limits = profile.applying(CodecType.VIDEO, "hevc")
                Choice.EncodeVideo(
                    limits.limit(ProfileConditionValue.WIDTH),
                    limits.limit(ProfileConditionValue.HEIGHT),
                    video + audio,
                )
            }
        }.let { withSubtitle(it, dto, profile, video + audio) }
            .let { if (refuses(dto, it)) Choice.Refused(it) else it }
        choices += choice
        return playbackInfo(choice, profile)
    }

    /**
     * Nixie (TV 1.5.2): [made], or a conversion of the picture when the subtitle that shows has no way to the device
     * but the picture (the server burns it in).
     */
    private fun withSubtitle(
        made: Choice,
        dto: PlaybackInfoDto,
        profile: DeviceProfile,
        reasons: List<String>,
    ): Choice {
        val shown = (dto.subtitleStreamIndex ?: title.defaultSubtitle).takeIf { it >= 0 }
        val subtitle = shown?.let { title.subtitles.getOrNull(it - FIRST_SUBTITLE) }
        val burned = subtitle != null && delivery(profile, subtitle, made != Choice.DirectPlay).first == "Encode"
        return when {
            !burned -> made

            made is Choice.EncodeVideo -> made.copy(reasons = made.reasons + SUBTITLE)

            else -> {
                val limits = profile.applying(CodecType.VIDEO, "hevc")
                Choice.EncodeVideo(
                    limits.limit(ProfileConditionValue.WIDTH),
                    limits.limit(ProfileConditionValue.HEIGHT),
                    reasons + SUBTITLE,
                )
            }
        }
    }

    /**
     * Nixie (TV 1.5.2): how [subtitle] reaches the device with [profile], as Jellyfin's `StreamBuilder.GetSubtitleProfile`
     * decides it: the method and the format of the file. Inside the stream only for the file as it is (an HLS transcode
     * carries none, and a file next to the video is never inside); then a separate file of the same kind (text or
     * pictures, as the server sees it), converted when it is text; else burned in.
     */
    private fun delivery(
        profile: DeviceProfile,
        subtitle: FakeSubtitle,
        converted: Boolean,
    ): Pair<String, String?> {
        if (subtitle.alwaysFile) return "External" to "srt"
        val profiles = profile.subtitleProfiles
        fun same(format: String?) = format.equals(subtitle.codec, ignoreCase = true)
        if (!converted && !subtitle.external) {
            val embed = profiles.filter { it.method == SubtitleDeliveryMethod.EMBED }
            if (embed.any { same(it.format) } || (subtitle.serverText && embed.isNotEmpty())) return "Embed" to null
        }
        val files = profiles.filter {
            it.method == SubtitleDeliveryMethod.EXTERNAL && FakeSubtitle.serverText(it.format) == subtitle.serverText
        }
        files.firstOrNull { same(it.format) }?.let { return "External" to it.format }
        if (subtitle.serverText) files.firstOrNull()?.let { return "External" to it.format }
        return "Encode" to null
    }

    private fun subtitleStreams(choice: Choice, profile: DeviceProfile): String =
        title.subtitles.withIndex().joinToString("") { (at, subtitle) ->
            val index = FIRST_SUBTITLE + at
            val (method, format) = delivery(profile, subtitle, choice != Choice.DirectPlay)
            val url = format?.let {
                ""","DeliveryUrl":"/Videos/$ITEM/$sourceId/Subtitles/$index/0/Stream.$it?ApiKey=t""""
            }.orEmpty()
            """,{"Codec":"${subtitle.codec}","Language":"eng","IsInterlaced":false,"IsDefault":false,
            "IsForced":false,"IsHearingImpaired":false,"IsOriginal":false,"IsAVC":false,"AudioSpatialFormat":"None",
            "VideoRange":"Unknown","VideoRangeType":"Unknown","Type":"Subtitle","Index":$index,
            "IsExternal":${subtitle.external},"IsTextSubtitleStream":${subtitle.serverText},
            "SupportsExternalStream":${subtitle.serverText},"DeliveryMethod":"$method"$url}"""
        }

    /** Why the picture can't play as it is with [profile] and a limit of [maxBitrate]; empty when it can. */
    private fun videoReasons(profile: DeviceProfile, maxBitrate: Int?): List<String> = buildList {
        val video = profile.directPlayProfiles.filter {
            it.type == DlnaProfileType.VIDEO && title.videoCodec in it.videoCodec.orEmpty().split(',')
        }
        when {
            video.isEmpty() -> add("VideoCodecNotSupported")
            video.none { title.container in it.container.split(',') } -> add(CONTAINER)
        }
        profile.applying(CodecType.VIDEO, title.videoCodec).filterNot(::holds).forEach { add(reason(it.property)) }
        // Against the file's bitrate, as Jellyfin does (Nixie tv-1.0.1: it was the picture's alone).
        if ((maxBitrate ?: Int.MAX_VALUE) < title.bitrate) add("ContainerBitrateExceedsLimit")
    }.distinct()

    /** The conditions of the codec profiles of [type] for [codec] whose apply-conditions hold. */
    private fun DeviceProfile.applying(type: CodecType, codec: String): List<ProfileCondition> = codecProfiles
        .filter { it.type == type && it.codec?.split(',')?.contains(codec) != false }
        .filter { it.applyConditions.all(::holds) }
        .flatMap { it.conditions }

    private fun List<ProfileCondition>.limit(property: ProfileConditionValue): Int? =
        filter { it.property == property && it.condition == ProfileConditionType.LESS_THAN_EQUAL }
            .mapNotNull { it.value?.toIntOrNull() }.minOrNull()

    private fun value(property: ProfileConditionValue): String? = when (property) {
        ProfileConditionValue.WIDTH -> title.width.toString()
        ProfileConditionValue.HEIGHT -> title.height.toString()
        ProfileConditionValue.VIDEO_LEVEL -> title.level.toString()
        ProfileConditionValue.VIDEO_PROFILE -> title.videoProfile
        ProfileConditionValue.VIDEO_BIT_DEPTH -> title.bitDepth.toString()
        ProfileConditionValue.VIDEO_RANGE_TYPE -> title.range
        ProfileConditionValue.AUDIO_CHANNELS -> title.channels.toString()
        ProfileConditionValue.AUDIO_PROFILE -> title.audioProfile
        else -> null
    }

    private fun holds(condition: ProfileCondition): Boolean {
        val actual = value(condition.property) ?: return true
        val wanted = condition.value.orEmpty()
        return when (condition.condition) {
            ProfileConditionType.EQUALS -> actual.equals(wanted, ignoreCase = true)
            ProfileConditionType.NOT_EQUALS -> !actual.equals(wanted, ignoreCase = true)
            ProfileConditionType.EQUALS_ANY -> wanted.split('|').any { it.equals(actual, ignoreCase = true) }
            ProfileConditionType.LESS_THAN_EQUAL -> actual.toDouble() <= wanted.toDouble()
            ProfileConditionType.GREATER_THAN_EQUAL -> actual.toDouble() >= wanted.toDouble()
        }
    }

    private fun reason(property: ProfileConditionValue): String = when (property) {
        ProfileConditionValue.WIDTH, ProfileConditionValue.HEIGHT -> "VideoResolutionNotSupported"
        ProfileConditionValue.VIDEO_LEVEL -> "VideoLevelNotSupported"
        ProfileConditionValue.VIDEO_PROFILE -> "VideoProfileNotSupported"
        ProfileConditionValue.VIDEO_BIT_DEPTH -> "VideoBitDepthNotSupported"
        ProfileConditionValue.VIDEO_RANGE_TYPE -> "VideoRangeTypeNotSupported"
        ProfileConditionValue.AUDIO_CHANNELS -> "AudioChannelsNotSupported"
        ProfileConditionValue.AUDIO_PROFILE -> "AudioProfileNotSupported"
        else -> "UnknownVideoStreamInfo"
    }

    private fun transcodingUrl(choice: Choice): String? = when (choice) {
        Choice.DirectPlay, is Choice.Refused -> null

        Choice.DirectStream ->
            "/videos/$ITEM/master.m3u8?MediaSourceId=$sourceId&VideoCodec=${title.videoCodec}" +
                "&AudioCodec=${title.audioCodec}&AudioStreamIndex=1&VideoBitrate=${title.videoBitrate}" +
                "&SegmentContainer=ts&TranscodeReasons=$CONTAINER"

        is Choice.CopyVideo ->
            "/videos/$ITEM/master.m3u8?MediaSourceId=$sourceId&VideoCodec=${title.videoCodec}&AudioCodec=eac3" +
                "&AudioStreamIndex=1&VideoBitrate=${title.videoBitrate}&SegmentContainer=ts" +
                "&TranscodeReasons=${choice.reasons.joinToString(",")}"

        is Choice.EncodeVideo ->
            "/videos/$ITEM/master.m3u8?MediaSourceId=$sourceId&VideoCodec=hevc&AudioCodec=eac3&AudioStreamIndex=1" +
                "&VideoBitrate=20000000&SegmentContainer=ts" +
                (choice.maxWidth?.let { "&MaxWidth=$it" } ?: "") +
                (choice.maxHeight?.let { "&MaxHeight=$it" } ?: "") +
                (if (SUBTITLE in choice.reasons) "&SubtitleMethod=Encode" else "") +
                "&TranscodeReasons=${choice.reasons.joinToString(",")}"
    }

    private fun playbackInfo(choice: Choice, profile: DeviceProfile): String {
        val direct = choice == Choice.DirectPlay
        val stream = direct || choice == Choice.DirectStream
        val url = transcodingUrl(choice)
        // Nixie (tv-1.0.1): a refusal as Jellyfin answers it: the source with nothing allowed, and the error code.
        val refused = choice is Choice.Refused
        val dolbyVision = title.dolbyVisionProfile?.let { ""","DvProfile":$it,"DvLevel":6""" } ?: ""
        return """
            {"MediaSources":[{"Protocol":"File","Id":"$sourceId","Path":"/media/film.mkv","Type":"Default",
             "Container":"${title.container}","Size":1000000000,"Name":"Film","IsRemote":false,"ETag":"e",
             "RunTimeTicks":72000000000,"ReadAtNativeFramerate":false,"IgnoreDts":false,"IgnoreIndex":false,
             "GenPtsInput":false,"SupportsTranscoding":${!refused},"SupportsDirectStream":$stream,"SupportsDirectPlay":$direct,
             "IsInfiniteStream":false,"UseMostCompatibleTranscodingProfile":false,"RequiresOpening":false,
             "RequiresClosing":false,"RequiresLooping":false,"SupportsProbing":true,"VideoType":"VideoFile",
             "MediaAttachments":[],"Formats":[],"Bitrate":${title.bitrate},"RequiredHttpHeaders":{},
             "TranscodingSubProtocol":"${if (url == null) "http" else "hls"}",
             ${url?.let { "\"TranscodingUrl\":\"$it\",\"TranscodingContainer\":\"ts\"," } ?: ""}
             "HasSegments":false,"DefaultAudioStreamIndex":1,
             "DefaultSubtitleStreamIndex":${if (title.burnedInSubtitle) 2 else title.defaultSubtitle},
             "MediaStreams":[
              {"Codec":"${title.videoCodec}","Profile":"${title.videoProfile}","Level":${title.level},
               "Width":${title.width},"Height":${title.height},"BitDepth":${title.bitDepth},
               "VideoRangeType":"${title.range}"$dolbyVision,"BitRate":${title.videoBitrate},
               "AverageFrameRate":23.976,"RealFrameRate":23.976,"IsInterlaced":false,"IsDefault":true,"IsForced":false,
               "IsHearingImpaired":false,"IsOriginal":false,"IsAVC":false,"AudioSpatialFormat":"None",
               "VideoRange":"${if (title.range == "SDR") "SDR" else "HDR"}","Type":"Video","Index":0,"IsExternal":false,
               "IsTextSubtitleStream":false,"SupportsExternalStream":false},
              {"Codec":"${title.audioCodec}"${title.audioProfile?.let { ",\"Profile\":\"$it\"" } ?: ""},
               "Language":"eng","Channels":${title.channels},"BitRate":1000000,"SampleRate":48000,"IsInterlaced":false,
               "IsDefault":true,"IsForced":false,"IsHearingImpaired":false,"IsOriginal":false,"IsAVC":false,
               "AudioSpatialFormat":"None","VideoRange":"Unknown","VideoRangeType":"Unknown","Type":"Audio","Index":1,
               "IsExternal":false,"IsTextSubtitleStream":false,"SupportsExternalStream":false,"Level":0}
              ${if (title.burnedInSubtitle) BURNED_IN_SUBTITLE else subtitleStreams(choice, profile)}
             ]}],
             ${if (refused) "\"ErrorCode\":\"NoCompatibleStream\"," else ""}
             "PlaySessionId":"p${asked.size}"}
        """.trimIndent()
    }

    private inner class Factory : ApiClientFactory {
        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): ApiClient = Client(baseUrl, accessToken, clientInfo, deviceInfo, httpClientOptions)
    }

    private inner class Client(
        override var baseUrl: String?,
        override var accessToken: String?,
        override var clientInfo: ClientInfo,
        override var deviceInfo: DeviceInfo,
        override val httpClientOptions: HttpClientOptions,
    ) : ApiClient() {
        override val webSocket: SocketApi get() = error("no sockets here")

        override fun update(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
        ) = Unit

        override suspend fun request(
            method: HttpMethod,
            pathTemplate: String,
            pathParameters: Map<String, Any?>,
            queryParameters: Map<String, Any?>,
            requestBody: Any?,
        ): RawResponse {
            // The user's configuration (subtitle mode) is not part of these tests: the app goes on without it.
            check(pathTemplate == "/Items/{itemId}/PlaybackInfo") { "not on this server: $pathTemplate" }
            val dto = requestBody as PlaybackInfoDto
            failure(dto)?.let { (code, headers) ->
                asked += dto
                NixieRetryAfter.note(code, headers)
                throw InvalidStatusException(code)
            }
            body(dto)?.let { custom ->
                asked += dto
                return RawResponse(custom.toByteArray(), 200, mapOf("content-type" to listOf("application/json")))
            }
            val code = status(dto)
            if (code != 200) {
                asked += dto
                return RawResponse(ByteArray(0), code, emptyMap())
            }
            val body = answer(dto)
            return RawResponse(body.toByteArray(), 200, mapOf("content-type" to listOf("application/json")))
        }
    }

    private class MemoryStore<T>(start: T) : DataStore<T> {
        override val data = MutableStateFlow(start)

        override suspend fun updateData(transform: suspend (t: T) -> T): T =
            transform(data.value).also { data.value = it }
    }

    companion object {
        val USER: UUID = UUID.nameUUIDFromBytes("anna".toByteArray())
        val ITEM: UUID = UUID.nameUUIDFromBytes("film".toByteArray())
        val SOURCE: String = ITEM.toString().replace("-", "")

        /** Nixie (tv-1.0.1): the reason a file is repackaged (direct stream). */
        const val CONTAINER = "ContainerNotSupported"

        /** Nixie (TV 1.5.2): the reason a title is converted to burn its subtitle in. */
        const val SUBTITLE = "SubtitleCodecNotSupported"

        /** Nixie (TV 1.5.2): the stream index of a title's first subtitle (video 0, audio 1). */
        const val FIRST_SUBTITLE = 2

        /** Nixie (tv-1.0.1): a PGS subtitle the server burns in (DeliveryMethod Encode), after the audio track. */
        const val BURNED_IN_SUBTITLE = """,{"Codec":"PGSSUB","Language":"eng","IsInterlaced":false,"IsDefault":true,
            "IsForced":false,"IsHearingImpaired":false,"IsOriginal":false,"IsAVC":false,"AudioSpatialFormat":"None",
            "VideoRange":"Unknown","VideoRangeType":"Unknown","Type":"Subtitle","Index":2,"IsExternal":false,
            "IsTextSubtitleStream":false,"SupportsExternalStream":false,"DeliveryMethod":"Encode"}"""
    }
}
