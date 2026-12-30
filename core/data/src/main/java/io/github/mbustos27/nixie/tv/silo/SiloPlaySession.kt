// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Job

/** How a Silo play session ended ([SiloPlay.ended]). */
enum class SiloPlayEnd {
    /** It goes on. */
    None,

    /** Nixie stopped it (the stop's DELETE). */
    Stopped,

    /** Silo ended it: a 404 (45 s with no report, or a restart). A viewer still watching gets a new start from their spot. */
    Expired,

    /** It stayed paused too long (410 `playback_session_paused_timeout`): a new start from the spot when play goes on. */
    PausedTimeout,

    /** An administrator ended it (410 `playback_session_ended`): left alone, never started again by itself. */
    AdminEnded,

    /** Silo's installation changed (409 `installation_changed`): its capabilities are read again, and a new start. */
    InstallationChanged,
}

/** What the player is asked to do for a Silo play ([SiloPlayback.asks]), by the play's session id. */
sealed interface SiloPlayAsk {
    val sessionId: String

    /**
     * Open the title again where it stands (the player's `reopen`, which carries the session over): Silo ended the
     * session ([Why.Restart], a new start), or the stream's link runs out soon ([Why.Link], a replan).
     */
    data class Reopen(override val sessionId: String, val why: Why) : SiloPlayAsk

    /** The stream's own headers were made fresh (`header_refresh: "session"`): the player sends these from now on. */
    data class Headers(override val sessionId: String, val headers: Map<String, String>) : SiloPlayAsk {
        override fun toString(): String = "Headers(${headers.size})"
    }

    enum class Why { Restart, Link }
}

/** Why Silo won't play a title, for the words that say it (the app's `SiloPlayNotes`). */
enum class SiloRefusal {
    StreamLimit,
    TranscodeLimit,
    NotReady,
    NotReadYet,
    Unreadable,
    SessionEnded,
    AdminEnded,
    Subtitles,
    Audio,
    BitrateLimit,
    TitleNotAllowed,
    NotAllowed,
    Unavailable,
    HeaderAuthenticated,
    Busy,
    NoFile,
    Other,
    ;

    companion object {
        private val NOT_READY = setOf(
            "capacity_unavailable",
            "route_capacity_unavailable",
            "transcode_node_unavailable",
            "route_capability_unavailable",
            "route_preparation_failed",
            "transcode_start_failed",
            "internal_error",
        )
        private val SUBTITLES = setOf(
            "subtitle_burn_in_source_unsupported",
            "subtitle_codec_unsupported",
            "subtitle_track_invalid",
            "subtitle_track_unavailable",
            "subtitle_unavailable_in_version",
            "subtitle_conversion_unsupported",
            "subtitle_artifact_unavailable",
        )

        /** A terminal reason (TerminalV3) as the words' kind. */
        @Suppress("CyclomaticComplexMethod")
        fun of(reason: String): SiloRefusal = when (reason) {
            "stream_limit_reached" -> StreamLimit
            "transcode_limit_reached" -> TranscodeLimit
            in NOT_READY -> NotReady
            "source_metadata_incomplete" -> NotReadYet
            "source_unreadable", "source_unavailable" -> Unreadable
            "session_expired", "playback_session_paused_timeout" -> SessionEnded
            "playback_session_ended" -> AdminEnded
            in SUBTITLES -> Subtitles
            "audio_conversion_unsupported", "track_unavailable" -> Audio
            "bitrate_policy_unavailable" -> BitrateLimit
            "policy_denied" -> TitleNotAllowed
            else -> Other
        }
    }
}

/**
 * TV 1.1 (D): Silo won't play the title ([kind] for the words; [reason] is Silo's own, for the log). A refusal, not a
 * failure of Nixie's: the player shows the words. Never carries Silo's message.
 */
class SiloPlayRefused(
    val kind: SiloRefusal,
    val reason: String,
    val retryAfterMs: Long? = null,
    cause: Throwable? = null,
) : RuntimeException("Silo won't play it ($reason)", cause)

/** What the player asks of a start: Glacier's indexes (-1 subtitles off), the title's position, the file it names. */
data class SiloOpen(
    val itemId: UUID,
    val startMs: Long,
    val audioIndex: Int?,
    val subtitleIndex: Int?,
    /** The file's id in Glacier's models (a media source UUID, 32 digits); null lets Silo choose. */
    val versionId: String?,
    val offer: SiloPlayOffer,
    /** What a stream may use of the link after a stall, in bit/s; null when nothing holds it back. */
    val budgetBps: Int? = null,
)

/**
 * TV 1.1 (D): one play session on Silo (protocol v3): its ids, its current plan and the file's track map, the progress
 * sequence, the one [stopId] every retry of its stop carries, the failure replans' history, and where the viewer was.
 * Made by [SiloPlayback]; never says a URL, a stream reference or a token.
 */
@Suppress("LongParameterList", "TooManyFunctions")
class SiloPlay internal constructor(
    val silo: SiloSession,
    val itemId: UUID,
    /** The item's native id (`movie-tmdb-603`). */
    val contentId: String,
    /** The attempt's id (`playback_attempt_id`): one per start; replans keep it. */
    val attemptId: String,
    val installationId: String,
    /** Silo's session id: the source's `playSessionId`. */
    val sessionId: String,
    /** The item's files (`watch/{id}`), for a plan that moves to another version. */
    val versions: List<SiloWatchVersion>,
    /** This TV named the file (`allow_alternate_versions: false`). */
    val fixedFile: Boolean,
    offer: SiloPlayOffer,
    plan: SiloPlan,
    tracks: SiloTrackMap,
    /** This play is a new start after Silo ended the one before it. */
    val restarted: Boolean,
) {
    /** The stop's id, made once (a canonical UUID). */
    val stopId: String = UUID.randomUUID().toString()

    @Volatile var offer: SiloPlayOffer = offer
        internal set

    @Volatile var plan: SiloPlan = plan
        private set

    @Volatile var tracks: SiloTrackMap = tracks
        private set

    /** This client's id for the current plan (`plan_attempt_id`), made when it loads. */
    @Volatile var planAttemptId: String = newPlanAttempt()
        private set

    /** `auto`, or a rung's label. */
    @Volatile var quality: String = plan.activeQuality ?: AUTO
        internal set

    /** The viewer asked for no subtitles (v3 can't say so at a start). */
    @Volatile var subtitlesOff: Boolean = false
        internal set

    /** The stream's headers made fresh since the plan (`header_refresh: "session"`); null for the plan's own. */
    @Volatile var freshHeaders: Map<String, String>? = null
        internal set

    @Volatile var freshExpiresMs: Long? = null
        internal set

    /**
     * TV 1.5.3: the player could not reach a picture subtitle inside the played file: from here this play's picture
     * subtitles are asked for as burn-ins, and none is read from the file.
     */
    @Volatile var burnPictures: Boolean = false
        internal set

    /** TV 1.5.4: Silo was asked for this play's picture subtitle as a burn-in ([SiloPlayback.burnsPictures]). */
    @Volatile internal var askedBurned = false

    /** TV 1.5.4: before that ask, with no cap, the plan already changed the file's picture or container. */
    @Volatile internal var neverOriginal = false

    /** The next carried replan's operation, when the player's reason is known (a seek, a link, a failure). */
    @Volatile internal var hint: String? = null

    internal var failures = 0
    private val attempted = ArrayList<String>()
    private val sequence = AtomicLong()

    @Volatile var ended: SiloPlayEnd = SiloPlayEnd.None
        private set

    /** The last position the player gave (the title's seconds) and whether it was paused then; null before its first. */
    @Volatile var lastPosition: Double? = null
        private set

    @Volatile var lastPaused: Boolean = false
        private set

    @Volatile internal var lastOwnAt: Long = 0

    /** When the player last carried this session over for its next open. */
    @Volatile internal var carriedAt: Long = 0

    /**
     * When the open that made this session was given back (its caller stopped waiting): a retry of that open may still
     * play it; 0 when it wasn't. It is nobody's ([unowned]) until the player reports after it.
     */
    @Volatile internal var givenBackAt: Long = 0

    /** When the current plan (or its fresh headers) came: the link is never made new in its first half. */
    @Volatile internal var linkSince: Long = 0

    @Volatile var accepted: SiloAccepted? = null
        private set

    internal var heartbeat: Job? = null
    private val heartbeatBegun = AtomicBoolean()
    private val stopBegun = AtomicBoolean()
    private val endTold = AtomicBoolean()
    private val errorRecovered = AtomicBoolean()

    /** Silo ended it while the viewer was paused: a new start when play goes on. */
    internal val restartWhenPlaying = AtomicBoolean()

    // a new link asked for this plan already (once per plan, as desktop: a plan whose link is due at once never loops)
    private var linkAsked = false

    val stopping: Boolean get() = stopBegun.get()

    /** The last sequence used. */
    val lastSequence: Long get() = sequence.get()

    internal fun nextSequence(): Long = sequence.incrementAndGet()

    /** The current plan's expiry, or the fresh headers': when the stream's link runs out (ms); null when not said. */
    fun linkExpiresMs(): Long? = freshExpiresMs ?: plan.expiresAt?.let(::epochMs)

    internal fun load(
        next: SiloPlan,
        map: SiloTrackMap,
        at: Long,
    ) = synchronized(this) {
        plan = next
        tracks = map
        planAttemptId = newPlanAttempt()
        freshHeaders = null
        freshExpiresMs = null
        linkSince = at
        linkAsked = false
    }

    /** The stream's headers made fresh at [at]: their link runs to [expires], and may be made new again in its half. */
    internal fun freshened(
        headers: Map<String, String>,
        expires: Long?,
        at: Long,
    ) = synchronized(this) {
        freshHeaders = headers
        freshExpiresMs = expires
        linkSince = at
        linkAsked = false
    }

    /** The player reported after the open was given back: a retry plays it. True while nobody has since. */
    internal val unowned: Boolean get() = givenBackAt > 0 && lastOwnAt < givenBackAt

    /** The current plan failed: its key joins the ones not to plan again (16 at most, the newest kept). */
    internal fun attempted(addCurrent: Boolean): List<String> = synchronized(this) {
        if (addCurrent && plan.planAttemptKey.isNotEmpty() && plan.planAttemptKey !in attempted) {
            attempted += plan.planAttemptKey
            if (attempted.size > MOST_ATTEMPTED) attempted.removeAt(0)
        }
        attempted.toList()
    }

    internal fun report(
        position: Double,
        paused: Boolean,
        at: Long,
    ) = synchronized(this) {
        lastPosition = position.coerceAtLeast(0.0)
        lastPaused = paused
        lastOwnAt = at
    }

    internal fun took(sample: SiloAccepted?) {
        sample ?: return
        accepted = sample
        while (true) {
            val seen = sequence.get()
            if (seen >= sample.sequence || sequence.compareAndSet(seen, sample.sequence)) break
        }
    }

    internal fun end(how: SiloPlayEnd) {
        synchronized(this) { if (ended == SiloPlayEnd.None) ended = how }
        heartbeat?.cancel()
    }

    internal fun beginHeartbeat(): Boolean = heartbeatBegun.compareAndSet(false, true)

    internal fun beginStop(): Boolean = stopBegun.compareAndSet(false, true)

    /** True the first time only: a play's end is told once. */
    internal fun tellEnd(): Boolean = endTold.compareAndSet(false, true)

    /** True the first time only: one failed stream is opened again by itself, once per session. */
    internal fun recoverError(): Boolean = errorRecovered.compareAndSet(false, true)

    /**
     * True once per plan (or fresh headers), and never in the first half of its link's life: a link that runs out
     * within 90 s is made new once, not every heartbeat (desktop 1.11's rule against the restart loop).
     */
    internal fun beginLinkRefresh(now: Long, expires: Long): Boolean = synchronized(this) {
        if (linkAsked || now < linkSince + (expires - linkSince) / 2) return false
        linkAsked = true
        true
    }

    /**
     * Whether a seek to [targetSeconds] of the title must go through Silo (a `seek_reanchor` replan) rather than the
     * player: the plan can't seek anywhere, and the spot is outside its window (an open-ended window sends every seek
     * back to Silo, v3 §5).
     */
    fun needsReanchor(targetSeconds: Double): Boolean {
        val t = plan.timeline
        if (t.canSeekAnywhere) return false
        val end = t.windowEndSeconds ?: return true
        return targetSeconds < (t.windowStartSeconds ?: 0.0) || targetSeconds > end
    }

    /** Never a URL, a header's value or a token. */
    override fun toString(): String = "SiloPlay(${plan.delivery}, sequence ${sequence.get()}, ended $ended)"

    companion object {
        const val AUTO = "auto"
        private const val MOST_ATTEMPTED = 16

        private fun newPlanAttempt() = "nixie-pa-" + UUID.randomUUID().toString().replace("-", "")

        /** An RFC 3339 time in ms; null when it isn't one. */
        @Suppress("SwallowedException") // a time that doesn't read is no time
        fun epochMs(text: String): Long? = try {
            OffsetDateTime.parse(text.trim()).toInstant().toEpochMilli()
        } catch (e: DateTimeParseException) {
            null
        }
    }
}
