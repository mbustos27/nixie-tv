// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress(
    "TooManyFunctions",
    "MagicNumber",
    "ReturnCount",
    "LargeClass",
    "CyclomaticComplexMethod",
    "ComplexCondition",
    "LoopWithTooManyJumpStatements",
    "ThrowsCount",
)

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.Trickplay
import io.github.glacier_jellyfin.androidtv.core.data.playback.MediaSegment
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackPosition
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentKind
import io.github.glacier_jellyfin.androidtv.core.data.playback.StreamBudget
import io.github.glacier_jellyfin.androidtv.core.data.playback.mergeOverlapping
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.DeviceCapabilities
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.play.SubtitleDeliveries
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextProgress
import io.github.mbustos27.nixie.tv.silo.SiloPlayOffers.capped
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * TV 1.1 (D): playback on Silo's own API, protocol v3, for the TV's ExoPlayer. PlaybackRepository's Silo hooks land
 * here; the player's (`PlayerViewModel`) reach it as `playback.nixieSilo`. What desktop 1.11 learned live, kept:
 * - **Start:** capabilities (kept per profile, with the `installation_id`), the item's files (`watch/{id}`), then
 *   `POST /playback/start` with a fresh attempt id, `start_position` always (0 too), the tracks as Silo's ordinals, the
 *   TV's capabilities ([SiloPlayOffers]), signed URLs only. Sent again unchanged while Silo can't answer, within
 *   [startBudgetMs] (it fits the player's 30 s wait for an open); Silo is idempotent on the attempt and its body.
 * - **Replans:** the player's "open again" (a seek outside the plan's window, a track that needs a new stream, a lower
 *   quality after a stall, a link about to run out, a failed stream) carries the session over ([carryOver]) and the
 *   next open of the title is `POST /playback/{id}/replan`: `seek_reanchor`, `track_change`, `quality_change` (a rung of
 *   the plan, never a bitrate) or `failure_recovery`. One request id per replan, for each of its retries.
 * - **Progress:** every report takes the next sequence; a `409 progress_conflict` is sent once more under the next. A
 *   heartbeat sends one every [heartbeatMs] (5 s), paused too, from the player's first real position on (never a 0 the
 *   player didn't give), moving a playing position on; it ends at the stop, at Silo's end, or when the player's own
 *   reports stop for 45 s while playing.
 * - **Stop:** a DELETE with the session's one `stop_id` and the final sample, sent again within [stopBudgetMs] (30 s)
 *   in its own job; no sample goes after it. Played is Silo's own threshold; "watched" is `POST /watched/{id}` after.
 * - **Sessions Silo ended** (a 404, a long pause's 410) start again once from the viewer's spot ([SiloPlayAsk.Reopen]);
 *   while paused, when play goes on. An administrator's 410 is left alone.
 * - **The link:** 90 s before the stream's signed reference runs out, fresh headers (`header_refresh: "session"`) or a
 *   replan at the spot (a replan gives the link 24 h more, seen live 2026-12-04).
 * Never logged: a URL, `st`, a header's value or a token; logs say the delivery, the status and the problem's code.
 */
class SiloPlayback(
    private val scope: CoroutineScope,
    /** Each position Silo took from the player (videos only), for the title's Watch Next row. */
    private val onProgress: (WatchNextProgress) -> Unit = {},
    /**
     * A play ended (its stop was answered or failed, or Silo ended it): the title's rows read it again. TV 1.5.4: for a
     * title played to its end once the watched mark was answered too, or the rows would read the state before it.
     */
    private val onStopped: (UUID) -> Unit = {},
) {
    internal var now: () -> Long = System::currentTimeMillis
    internal var sleep: suspend (Long) -> Unit = { delay(it) }
    internal var heartbeatMs = HEARTBEAT_MS
    internal var startBudgetMs = START_BUDGET_MS
    internal var stopBudgetMs = STOP_BUDGET_MS
    internal var carryMs = CARRY_MS

    private val caps = ConcurrentHashMap<String, SiloPlayCaps>()
    private val plays = ConcurrentHashMap<String, SiloPlay>()
    private val carried = AtomicReference<SiloPlay?>(null)
    private val _asks = MutableSharedFlow<SiloPlayAsk>(extraBufferCapacity = ASKS_BUFFER)

    /** What the player is asked to do for a play (open again, fresh headers), by its session id. */
    val asks: SharedFlow<SiloPlayAsk> = _asks.asSharedFlow()

    /** The Silo play [source] belongs to; null for a Jellyfin source or one that ended here. */
    fun play(source: PlaybackSource?): SiloPlay? = source?.playSessionId?.let { plays[it] }

    /** Whether [source] is a live Silo play's. */
    fun plays(source: PlaybackSource?): Boolean = play(source) != null

    /** Where in the title the stream's 0 is (a remux may start mid-file), in ms; 0 for anything else. */
    fun offsetMs(source: PlaybackSource?): Long =
        play(source)?.plan?.timeline?.offsetSeconds?.takeIf { it > 0 }?.let { (it * 1000).roundToLong() } ?: 0

    /** A seek to [targetMs] of the title must go through Silo (a `seek_reanchor` replan): the player opens it again. */
    fun reanchors(source: PlaybackSource?, targetMs: Long): Boolean {
        val play = play(source) ?: return false
        if (!play.needsReanchor(targetMs / 1000.0)) return false
        play.hint = SiloReplans.SEEK
        return true
    }

    /**
     * The player opens the title again ([positionMs]): instead of a stop, its session waits for that open, which
     * replans it (or starts anew when Silo ended it). Paused meanwhile, so the heartbeat keeps it alive without moving
     * on. False when [source] is no live Silo play's (then the player stops it as before).
     */
    fun carryOver(source: PlaybackSource, positionMs: Long): Boolean {
        val play = play(source) ?: return false
        if (play.stopping) return false
        if (play.lastPosition != null) play.report(positionMs / 1000.0, paused = true, now())
        play.carriedAt = now()
        carried.getAndSet(play)?.takeIf { it !== play }?.let { stopLater(it, null) }
        return true
    }

    /**
     * TV 1.1.1: [source]'s play is held to a rung below Silo's own choice (a stall stepped it down, or the viewer's cap),
     * so it may go back up. False for any other source. The review (1.1.1): only a capped play is held down
     * ([steppedDownBy]); Silo may name a rung on a play of its own choice too (a transcode), which is no step down.
     */
    fun steppedDown(source: PlaybackSource?): Boolean =
        play(source)?.let { steppedDownBy(it.offer, it.quality) } == true

    /**
     * TV 1.1.1: the rung [source]'s play may go back up to on a link that gives streams [budgetBps] ([rungAbove]); null
     * when it isn't a Silo play, it isn't held down ([steppedDown]), or nothing higher fits.
     */
    fun stepUpTo(source: PlaybackSource?, budgetBps: Int): String? =
        play(source)?.takeIf { steppedDownBy(it.offer, it.quality) }?.let { rungAbove(it.quality, it.plan, budgetBps) }

    /** The stream of [source] failed: the next open replans it as `failure_recovery`, once per session; false after. */
    fun recovers(source: PlaybackSource?): Boolean {
        val play = play(source) ?: return false
        if (play.stopping || !play.recoverError()) return false
        if (play.ended == SiloPlayEnd.None) play.hint = SiloReplans.FAILURE
        Log.i(TAG, "The stream failed: the title opens again where it was (${play.plan.delivery})")
        return true
    }

    // ---- start and replan

    /**
     * The stream of [ask]'s title on [silo]: a replan of the session carried over for it, else a new start. Throws
     * [SiloPlayRefused] when Silo won't play it, [SiloError] when it can't be reached or refuses the request itself.
     */
    suspend fun open(silo: SiloSession, ask: SiloOpen): PlaybackSource {
        val carry = carried.getAndSet(null)
        if (carry != null &&
            (carry.itemId != ask.itemId || carry.silo.key != silo.key || carry.silo.acting != silo.acting)
        ) {
            stopLater(carry, null)
        } else if (carry != null && !carry.stopping) {
            when (carry.ended) {
                SiloPlayEnd.None -> return stopIfFailed(carry) { replan(carry, ask) }

                SiloPlayEnd.AdminEnded -> {
                    forget(carry)
                    throw SiloPlayRefused(SiloRefusal.AdminEnded, ADMIN_ENDED)
                }

                SiloPlayEnd.Stopped -> Unit

                else -> {
                    forget(carry)
                    if (!mayRestart(carry)) throw SiloPlayRefused(SiloRefusal.SessionEnded, "session_expired")
                    Log.i(TAG, "The play session ended on Silo (${carry.ended}): a new start from where the viewer was")
                    return start(silo, restartAsk(carry, ask), restarted = true)
                }
            }
        }
        return start(silo, ask, restarted = false)
    }

    /**
     * TV 1.5.3: the player does not list the picture subtitle that [source] said is inside the played file. From here
     * this play's picture subtitles are burn-ins: the next open of the title (carried over) is a `track_change` with
     * an offer that shows no picture subtitles on the TV ([burnsPictures]). False when it was said before, or the
     * play is not held here: nothing new can be asked.
     */
    fun burnPictures(source: PlaybackSource): Boolean {
        val play = play(source)?.takeIf { !it.stopping && !it.burnPictures } ?: return false
        play.burnPictures = true
        play.hint = SiloReplans.TRACK
        Log.i(TAG, "The player lists no such picture subtitle in the file (${play.plan.delivery}): asked as a burn-in")
        return true
    }

    /**
     * TV 1.5.3: the play carried over for [ask]'s title takes its picture subtitles as burn-ins ([burnPictures]).
     * TV 1.5.4: also one whose picture subtitle Silo burned in when asked, while the file itself can't come back: at a
     * lower rung, or when its picture or container never played here. One replan then, not two. Else (the
     * full quality again, another subtitle) it is asked as usual, so the file and its own subtitle can play.
     */
    fun burnsPictures(ask: SiloOpen): Boolean {
        val play = carried.get()?.takeIf { it.itemId == ask.itemId } ?: return false
        if (play.burnPictures) return true
        val shown = SiloPlaySources.shownSubtitle(play)
        val same = play.plan.subtitle?.mode == "burn_in" && shown != null && (ask.subtitleIndex ?: shown) == shown
        return play.askedBurned && same &&
            (play.neverOriginal || qualityFor(capOf(ask), play.plan) != SiloPlay.AUTO)
    }

    /** TV 1.5.4: no quality brings [source]'s own picture subtitle back: only a burn-in shows it. */
    fun onlyBurnedIn(source: PlaybackSource): Boolean =
        play(source)?.let { it.burnPictures || it.neverOriginal } == true

    /** TV 1.5.4: [source] was opened with a burn-in ask: its next replans may go straight to one ([burnsPictures]). */
    fun askedBurned(source: PlaybackSource) {
        play(source)?.askedBurned = true
    }

    /**
     * TV 1.5.3: [source]'s plan shows a picture subtitle as a separate file, which the TV can't read. Its session is
     * asked once more for the same tracks (a `track_change`) with [ask]'s offer, which shows no picture subtitles on
     * the TV: Silo burns it in, plans the file again (the answer then says not shown, as [source] did), or refuses, and
     * the refused session is stopped as after any failed replan. [source] itself when its session is not held here.
     */
    suspend fun burnedIn(source: PlaybackSource, ask: SiloOpen): PlaybackSource {
        val play = play(source)?.takeIf { !it.stopping } ?: return source
        Log.i(
            TAG,
            "The shown subtitle is a picture file this TV can't read (${play.plan.delivery}): asked as a burn-in",
        )
        // no cap held it, and yet the file's picture or container did not play here: no replan brings the file
        val neverOriginal = play.offer.bandwidthCapKbps == null && play.plan.changesPicture()
        val again = stopIfFailed(play) { replan(play, ask, SiloReplans.TRACK) }
        // the answer's own play: a new one when Silo had ended the session
        play(again)?.let {
            it.askedBurned = true
            it.neverOriginal = neverOriginal
        }
        Log.i(
            TAG,
            if (again.subtitleNotShown) {
                "Silo planned the picture file again: the title plays without the subtitle"
            } else {
                "Silo's new plan shows the subtitle (${play.plan.delivery}, plan: " +
                    SubtitleDeliveries.siloMode(play.plan.subtitle?.mode) + ")"
            },
        )
        return again
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod", "ThrowsCount")
    private suspend fun start(
        silo: SiloSession,
        ask: SiloOpen,
        restarted: Boolean,
    ): PlaybackSource {
        val contentId = silo.ids.toNative(ask.itemId, SiloIdKind.Item)
            ?: throw SiloPlayRefused(SiloRefusal.NoFile, "unknown_item")
        var caps = capabilities(silo)
        val watch = watch(silo, contentId)
        val picked = ask.versionId?.let(::uuidOf)?.let { silo.ids.toNative(it, SiloIdKind.MediaSource) }
        val version = watch.versions.firstOrNull { it.fileId == picked } ?: watch.versions.firstOrNull()
            ?: throw SiloPlayRefused(SiloRefusal.NoFile, "no_file")
        val tracks = SiloTrackMap(version)
        val cap = capOf(ask)
        val offer = ask.offer.capped(cap)

        fun body(installation: String) = SiloStartBody(
            installationId = installation,
            fileId = version.fileId,
            profileId = silo.acting.profileId,
            attemptId = newAttempt(),
            startPosition = (ask.startMs / 1000.0).coerceAtLeast(0.0),
            qualityPreference = SiloPlay.AUTO,
            subtitleFidelity = "compatible",
            capabilities = offer.capabilities,
            context = offer.context,
            features = offer.features,
            audioTrackId = tracks.audioIdentity(ask.audioIndex)?.id,
            audioTrackIndex = tracks.audioIdentity(ask.audioIndex)?.index,
            subtitleTrackId = tracks.subtitleIdentity(ask.subtitleIndex)?.id,
            subtitleTrackIndex = tracks.subtitleIdentity(ask.subtitleIndex)?.index,
            allowAlternateVersions = false.takeIf { picked != null && picked == version.fileId },
            bandwidthCapKbps = cap,
        )

        var body = body(caps.installationId!!)
        stopsFirst(silo)
        var decision = try {
            decide(silo, "start", START_PATH, siloBody(body))
        } catch (e: SiloError) {
            if (e.status != CONFLICT || e.code != INSTALLATION_CHANGED) throw refusalOf(e)
            // Silo was set up again: its capabilities (and installation) read again, and a new attempt
            forgetCaps(silo)
            caps = capabilities(silo)
            body = body(caps.installationId!!)
            try {
                decide(silo, "start", START_PATH, siloBody(body))
            } catch (again: SiloError) {
                throw refusalOf(again)
            }
        }
        if (decision.terminal?.reason == "session_expired" && decision.terminal?.retryable == true) {
            body = body.copy(attemptId = newAttempt()) // the attempt's session ended: a new attempt, once
            decision = try {
                decide(silo, "start", START_PATH, siloBody(body))
            } catch (e: SiloError) {
                throw refusalOf(e)
            }
        }
        val plan = decision.plan
        val sessionId = decision.sessionId?.takeIf { it.isNotEmpty() } ?: plan?.sessionId
        if (plan == null || sessionId.isNullOrEmpty()) throw refused(decision.terminal, decision.outcome)

        val fixed = body.allowAlternateVersions == false
        val map = tracksOf(watch.versions, plan, tracks)
        val play = SiloPlay(
            silo, ask.itemId, contentId, body.attemptId, body.installationId, sessionId, watch.versions,
            fixed, offer, plan, map, restarted,
        )
        play.subtitlesOff = ask.subtitleIndex?.let { it < 0 } == true
        play.linkSince = now()
        plays[sessionId] = play
        if (!SiloPlaySources.signed(plan.stream)) return refuseUnsigned(play)
        beginHeartbeat(play, startPosition = body.startPosition)
        Log.i(
            TAG,
            "A play session started: ${plan.delivery} (${plan.decisionReason}), " +
                "offset ${plan.timeline.offsetSeconds} s, " +
                "seek anywhere ${plan.timeline.canSeekAnywhere}, ${plan.qualities.size} quality rungs" +
                (if (restarted) ", a restart" else "") + (if (play.fixedFile) ", the named file" else ""),
        )
        return stopIfFailed(play) {
            // "no subtitles" can't be said at a start (an index is 0 or more): a burned-in one is replanned away
            if (play.subtitlesOff && plan.subtitle?.mode == "burn_in") {
                replan(play, ask, SiloReplans.TRACK)
            } else {
                SiloPlaySources.source(play)
            }
        }
    }

    /**
     * [block] on [play]'s session; when it fails (but for a cancellation), the session no one will play is stopped in its
     * own job, so it never runs on with no owner (an account allowed one stream couldn't play anything else).
     */
    @Suppress("TooGenericExceptionCaught") // whatever failed, the session goes; the failure goes on to the caller
    private suspend fun <T> stopIfFailed(play: SiloPlay, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (plays[play.sessionId] === play && !play.stopping) {
            Log.w(TAG, "The open failed (${e.javaClass.simpleName}): its play session is stopped")
            launchStop(play, null, watched = false)
        }
        throw e
    }

    /**
     * Before a start of [silo]'s account: the plays of the account no open took (given back, never played since) are
     * stopped, and the stops still running are waited for, [stopBudgetMs] at most, so the next title never finds the
     * last one still holding the account's stream.
     */
    private suspend fun stopsFirst(silo: SiloSession) {
        plays.values.filter { it.silo.key == silo.key && it.unowned && carried.get() !== it }
            .forEach { launchStop(it, null, watched = false) }
        val running = stopJobs[silo.key]?.let(::snapshot).orEmpty()
        if (running.isEmpty()) return
        Log.i(TAG, "A start waits for ${running.size} stop(s) of this account")
        withTimeoutOrNull(stopBudgetMs) { running.joinAll() }
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod", "ThrowsCount")
    private suspend fun replan(
        play: SiloPlay,
        ask: SiloOpen,
        operation: String? = null,
    ): PlaybackSource {
        val hint = operation ?: play.hint
        play.hint = null
        val plan = play.plan
        val tracks = play.tracks
        val audio = tracks.audioIdentity(ask.audioIndex) ?: plan.selectedTracks?.audio
        val off = ask.subtitleIndex?.let { it < 0 } == true
        val subtitle = when {
            off -> null
            ask.subtitleIndex != null -> tracks.subtitleIdentity(ask.subtitleIndex) ?: plan.selectedTracks?.subtitle
            play.subtitlesOff -> null
            else -> plan.selectedTracks?.subtitle
        }
        val cap = capOf(ask)
        val quality = if (cap != play.offer.bandwidthCapKbps) qualityFor(cap, plan) else play.quality
        val shown = if (play.subtitlesOff ||
            plan.subtitle?.mode == "off"
        ) {
            null
        } else {
            plan.selectedTracks?.subtitle?.index
        }
        val op = hint ?: when {
            quality != play.quality -> SiloReplans.QUALITY
            audio?.index != plan.selectedTracks?.audio?.index || subtitle?.index != shown -> SiloReplans.TRACK
            else -> SiloReplans.SEEK
        }
        val failure = op == SiloReplans.FAILURE
        if (failure && play.failures >= MOST_FAILURES) throw SiloPlayRefused(SiloRefusal.NotReady, EXHAUSTED)
        // Silo takes no new evidence on a seek (v3 §6): its capabilities go as they were
        val offer = if (op == SiloReplans.SEEK) play.offer else ask.offer.capped(cap)
        val position = (ask.startMs / 1000.0).coerceAtLeast(0.0)
        val body = SiloReplanBody(
            installationId = play.installationId,
            attemptId = play.attemptId,
            replanRequestId = "nixie-rp-" + hex(),
            planAttemptId = play.planAttemptId,
            planAttemptKey = plan.planAttemptKey,
            failedPlanId = plan.planId,
            attemptCount = if (failure) minOf(MOST_FAILURES, play.failures + 1).toLong() else 1,
            attemptedPlanKeys = play.attempted(addCurrent = failure),
            operation = op,
            positionSeconds = position,
            qualityPreference = quality,
            selectedTracks = SiloSelectedTracks(audio, subtitle),
            capabilities = offer.capabilities,
            context = offer.context,
            features = offer.features,
            bandwidthCapKbps = cap,
            failure = SiloFailureReport("playback_failed").takeIf { failure },
        )
        val decision = try {
            decide(play.silo, "replan", "/api/v2/playback/${segment(play.sessionId)}/replan", siloBody(body))
        } catch (e: SiloError) {
            val gone = e.status == NOT_FOUND || (e.status == GONE && e.code == PAUSED_TIMEOUT)
            when {
                gone -> {
                    endedBySilo(
                        play,
                        if (e.status == NOT_FOUND) SiloPlayEnd.Expired else SiloPlayEnd.PausedTimeout,
                        ask = false,
                    )
                    forget(play)
                    if (!mayRestart(play)) throw SiloPlayRefused(SiloRefusal.SessionEnded, "session_expired", cause = e)
                    Log.i(TAG, "A replan found the session ended on Silo: a new start from where the viewer was")
                    return start(play.silo, restartAsk(play, ask), restarted = true)
                }

                e.status == GONE && e.failure != SiloFailure.UpgradeRequired -> {
                    endedBySilo(play, SiloPlayEnd.AdminEnded, ask = false)
                    forget(play)
                    throw SiloPlayRefused(SiloRefusal.AdminEnded, ADMIN_ENDED, cause = e)
                }

                else -> throw refusalOf(e)
            }
        }
        if (failure) play.failures++
        val next = decision.plan ?: throw refused(decision.terminal, decision.outcome)
        play.quality = next.activeQuality ?: quality
        play.offer = offer.capped(cap)
        play.subtitlesOff = off || (ask.subtitleIndex == null && play.subtitlesOff)
        play.load(next, tracksOf(play.versions, next, tracks), now())
        if (!SiloPlaySources.signed(next.stream)) return refuseUnsigned(play)
        Log.i(
            TAG,
            "Replanned ($op): ${next.delivery} (${next.decisionReason}), quality ${play.quality}, " +
                "offset ${next.timeline.offsetSeconds} s, same plan ${next.planId == plan.planId}",
        )
        return SiloPlaySources.source(play)
    }

    /** A plan whose media would need the session's token: its session stopped, and the play refused. */
    private suspend fun refuseUnsigned(play: SiloPlay): Nothing {
        Log.w(TAG, "The plan's media needs the session's token: refused, and its session stopped")
        stopNow(play, null, watched = false)
        throw SiloPlayRefused(SiloRefusal.HeaderAuthenticated, "header_authenticated")
    }

    private fun restartAsk(play: SiloPlay, ask: SiloOpen) = ask.copy(
        audioIndex = ask.audioIndex ?: play.plan.selectedTracks?.audio?.index?.toInt()?.let(play.tracks::audioIndex),
        subtitleIndex = ask.subtitleIndex ?: (-1).takeIf { play.subtitlesOff },
        versionId = ask.versionId ?: play.takeIf { it.fixedFile }?.let {
            SiloIds.compat(
                SiloIdKind.MediaSource,
                SiloPlaySources.effectiveFile(it.plan, it.tracks),
            ).toString().replace("-", "")
        },
    )

    /** A session Silo ended starts again once: a restart that never played isn't started again. */
    private fun mayRestart(play: SiloPlay) = !play.restarted || play.accepted != null

    private suspend fun decide(
        silo: SiloSession,
        what: String,
        path: String,
        body: JsonElement,
    ): SiloDecision {
        val decision = retried(what, startBudgetMs) { silo.send("POST", path, body) }.siloAs(SiloDecision.serializer())
        decision.terminal?.let { Log.w(TAG, "$what: Silo won't play it (${it.reason}, retryable ${it.retryable})") }
        return decision
    }

    // ---- reports

    /** The player's first real position (`reportStart`): its report, and the heartbeat's from here on. */
    fun started(source: PlaybackSource, position: PlaybackPosition) = progress(source, position)

    /** A hand over (none on Silo: the player replans instead): the old play stops, the new one reports. */
    fun handOver(
        old: PlaybackSource,
        new: PlaybackSource,
        position: PlaybackPosition,
    ) {
        stopped(old, position.positionMs)
        started(new, position)
    }

    /** The player's own report: kept as the spot, and sent with the next sequence. */
    fun progress(source: PlaybackSource, position: PlaybackPosition) {
        val play = play(source) ?: return
        play.report(position.positionMs / 1000.0, position.paused, now())
        if (play.ended != SiloPlayEnd.None) {
            if (!position.paused && play.restartWhenPlaying.compareAndSet(true, false)) restart(play)
            return
        }
        scope.launch { send(play, position.positionMs / 1000.0, position.paused, own = true) }
    }

    /**
     * A sample with the next sequence; a `409 progress_conflict` once more under the next. A 404 or a 410 ends the
     * play here ([endedBySilo]). True when Silo took it.
     */
    private suspend fun send(
        play: SiloPlay,
        position: Double,
        paused: Boolean,
        own: Boolean,
    ): Boolean {
        repeat(2) { resend ->
            val sequence = synchronized(play) {
                if (play.ended != SiloPlayEnd.None || play.stopping) return false
                play.nextSequence()
            }
            val body = SiloProgressBody(play.installationId, sequence, position.coerceAtLeast(0.0), paused)
            try {
                val answer = play.silo.send(
                    "POST",
                    "/api/v2/playback/${segment(play.sessionId)}/progress",
                    siloBody(body),
                )
                    .siloAs(SiloMutation.serializer())
                play.took(answer.accepted)
                if (own && answer.outcome != "stale_sample") {
                    onProgress(WatchNextProgress(play.itemId, (position * 1000).roundToLong(), paused))
                }
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: SiloError) {
                when {
                    e.status == CONFLICT && e.code == "progress_conflict" && resend == 0 ->
                        Log.i(TAG, "A progress sequence was taken by another sample: sent again under the next")

                    e.failure == SiloFailure.UpgradeRequired -> return false

                    e.status == NOT_FOUND -> {
                        endedBySilo(play, SiloPlayEnd.Expired)
                        return false
                    }

                    e.status == GONE -> {
                        endedBySilo(
                            play,
                            if (e.code == PAUSED_TIMEOUT) SiloPlayEnd.PausedTimeout else SiloPlayEnd.AdminEnded,
                        )
                        return false
                    }

                    e.status == CONFLICT && e.code == INSTALLATION_CHANGED -> {
                        forgetCaps(play.silo)
                        endedBySilo(play, SiloPlayEnd.InstallationChanged)
                        return false
                    }

                    else -> {
                        Log.i(
                            TAG,
                            "A progress report didn't get through (${e.status}, ${e.code ?: e.failure}); " +
                                "the next one tries again",
                        )
                        return false
                    }
                }
            }
        }
        return false
    }

    /**
     * The play's heartbeat, once: every [heartbeatMs], paused too. Before the player's first real position only a
     * start past 0 is kept alive (after [PRE_START_MS], at that start, paused: a slow transcode may take longer than
     * Silo's 45 s); never a 0 the player didn't give. It moves a playing position on from the player's last report,
     * and ends at the stop, at Silo's end, or [GRACE_MS] after the player's own reports stopped while playing.
     */
    private fun beginHeartbeat(play: SiloPlay, startPosition: Double) {
        if (!play.beginHeartbeat()) return
        val begun = now()
        play.heartbeat = scope.launch {
            while (isActive) {
                sleep(heartbeatMs)
                if (play.ended != SiloPlayEnd.None || play.stopping) break
                if (carried.get() === play && now() - play.carriedAt > carryMs && carried.compareAndSet(play, null)) {
                    Log.i(TAG, "No open took the carried-over session: it is stopped")
                    launchStop(play, null, watched = false) // its own job: the stop cancels this heartbeat
                    break
                }
                if (play.unowned && now() - play.givenBackAt > GIVE_BACK_MS) {
                    Log.i(TAG, "No retry took the open given back: its session is stopped")
                    launchStop(play, null, watched = false)
                    break
                }
                val at = play.lastPosition
                if (at == null) {
                    if (now() - begun > NO_PLAYER_MS) {
                        Log.i(TAG, "No player reported the session: it is stopped")
                        launchStop(play, null, watched = false)
                        break
                    }
                    if (startPosition > 0 && now() - begun >= PRE_START_MS) keepStart(play, startPosition)
                    continue
                }
                val since = now() - play.lastOwnAt
                if (!play.lastPaused && since > GRACE_MS) {
                    Log.i(
                        TAG,
                        "The player stopped reporting: the heartbeat ends, and Silo ends the play session by itself",
                    )
                    break
                }
                linkDue(play)
                send(play, at + if (play.lastPaused) 0.0 else since / 1000.0, play.lastPaused, own = false)
            }
        }
    }

    // a start past 0 kept alive while its stream is made: that start, paused (never a 0 the player didn't give)
    private suspend fun keepStart(play: SiloPlay, startPosition: Double) {
        send(play, startPosition, paused = true, own = false)
    }

    // ---- the link

    /** 90 s before the stream's link runs out: fresh headers, else the player opens the title again (a replan). */
    private suspend fun linkDue(play: SiloPlay) {
        val expires = play.linkExpiresMs() ?: return
        if (now() < expires - LINK_AHEAD_MS || !play.beginLinkRefresh(now(), expires)) return
        val stream = play.plan.stream
        if (stream.headerRefresh.equals("session", ignoreCase = true) && refreshHeaders(play)) return
        Log.i(TAG, "The stream's link runs out within 90 s: a replan gives the player a new one")
        play.hint = SiloReplans.SEEK
        _asks.tryEmit(SiloPlayAsk.Reopen(play.sessionId, SiloPlayAsk.Why.Link))
    }

    /** `header_refresh_url` (only on Silo's own address): the stream's headers made fresh, to the player. */
    private suspend fun refreshHeaders(play: SiloPlay): Boolean {
        val path = SiloPlayUrls.pathOnSilo(play.silo.siloUrl, play.plan.stream.headerRefreshUrl) ?: return false
        val answer = try {
            play.silo.get(path) as? JsonObject
        } catch (e: SiloError) {
            Log.w(TAG, "The stream's headers couldn't be made fresh (${e.status}, ${e.code ?: e.failure})")
            return false
        } ?: return false
        val url = answer.string("url")
        val base = play.silo.siloUrl
        val same = SiloPlayUrls.resolve(base, url) == SiloPlayUrls.resolve(base, play.plan.stream.url)
        if (url != null && !same) return false // a new URL: a replan gives it
        val headers = (answer["headers"] as? JsonObject).orEmpty().mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.takeIf { it.isString }?.let { k to it.content }
        }.toMap()
        play.freshened(headers, answer.string("expires_at")?.let(SiloPlay::epochMs), now())
        Log.i(TAG, "The stream's headers were made fresh (${headers.size})")
        _asks.tryEmit(SiloPlayAsk.Headers(play.sessionId, SiloPlaySources.headersOf(play)))
        return true
    }

    // ---- ends

    /** Silo said the session ended: it ends here too, told once, and (but an administrator's end) starts again. */
    private fun endedBySilo(
        play: SiloPlay,
        how: SiloPlayEnd,
        ask: Boolean = true,
    ) {
        if (play.stopping) return
        play.end(how)
        tellEnd(play)
        Log.i(TAG, "The play session ended on Silo ($how)")
        if (!ask) return
        if (how == SiloPlayEnd.AdminEnded) {
            Log.i(TAG, "An administrator ended it: it isn't started again by itself")
            return
        }
        if (!mayRestart(play)) {
            Log.i(TAG, "A restart that never played ended too: it isn't started again")
            return
        }
        if (play.lastPaused) play.restartWhenPlaying.set(true) else restart(play)
    }

    private fun restart(play: SiloPlay) {
        _asks.tryEmit(SiloPlayAsk.Reopen(play.sessionId, SiloPlayAsk.Why.Restart))
    }

    private fun tellEnd(play: SiloPlay) {
        if (play.tellEnd()) onStopped(play.itemId)
    }

    private fun forget(play: SiloPlay) {
        plays.remove(play.sessionId, play)
        play.heartbeat?.cancel()
    }

    // ---- stop

    /**
     * The player stopped [source] at [positionMs] (`reportStopped`); [watched] marks it played after the stop. The
     * stop runs in its own job, whoever asked.
     */
    fun stopped(
        source: PlaybackSource,
        positionMs: Long?,
        watched: Boolean = false,
    ) {
        val play = play(source) ?: return
        carried.compareAndSet(play, null)
        launchStop(play, positionMs, watched)
    }

    /** A stream opened that nobody plays (a hand over given up). */
    fun discard(source: PlaybackSource) {
        val play = play(source) ?: return
        if (carried.get() === play) return
        stopLater(play, null)
    }

    /**
     * The open of [source] was given back: its caller stopped waiting, but a retry of the same open may still take and
     * play it. Kept until then: stopped when no player reports it within [GIVE_BACK_MS], or when the account starts
     * another title first.
     */
    fun giveBack(source: PlaybackSource) {
        val play = play(source) ?: return
        if (carried.get() === play || play.stopping) return
        play.givenBackAt = now()
        Log.i(TAG, "An open was given back: its session waits for a retry")
    }

    private fun stopLater(play: SiloPlay, positionMs: Long?) {
        launchStop(play, positionMs, watched = false)
    }

    // the stops running, by account: a start of the account waits for them (stopsFirst)
    private val stopJobs = ConcurrentHashMap<String, MutableSet<Job>>()

    private fun launchStop(
        play: SiloPlay,
        positionMs: Long?,
        watched: Boolean,
    ): Job {
        val jobs = stopJobs.getOrPut(play.silo.key) { ConcurrentHashMap.newKeySet() }
        val job = scope.launch(start = CoroutineStart.LAZY) { stopNow(play, positionMs, watched) }
        jobs += job
        job.invokeOnCompletion { jobs -= job }
        job.start()
        return job
    }

    private suspend fun stopNow(
        play: SiloPlay,
        positionMs: Long?,
        watched: Boolean,
    ) {
        if (!play.beginStop()) return
        play.heartbeat?.cancel()
        // the final sample only after the player's own first position; its sequence after every sample's
        val body = synchronized(play) {
            val at = (positionMs?.div(1000.0) ?: play.lastPosition)?.takeIf { play.lastPosition != null }
            if (at == null) {
                SiloStopBody(play.installationId, play.stopId)
            } else {
                SiloStopBody(
                    play.installationId,
                    play.stopId,
                    play.nextSequence(),
                    at.coerceAtLeast(0.0),
                    play.lastPaused,
                )
            }
        }
        var told = false
        try {
            val answer = retried("stop", stopBudgetMs) {
                play.silo.send("DELETE", "/api/v2/playback/${segment(play.sessionId)}", siloBody(body))
            }.siloAs(SiloMutation.serializer())
            play.took(answer.accepted)
            told = true
            Log.i(
                TAG,
                "The play session was stopped (${answer.outcome}" +
                    (if (answer.historyId != null) ", a history row)" else ")"),
            )
        } catch (e: SiloError) {
            told = e.status == NOT_FOUND
            if (told) {
                Log.i(TAG, "The stopped session was no longer known to Silo")
            } else {
                Log.w(
                    TAG,
                    "The play session couldn't be stopped (${e.status}, ${e.code ?: e.failure}); " +
                        "Silo ends it by itself",
                )
            }
        }
        play.end(SiloPlayEnd.Stopped)
        forget(play)
        if (!told) return tellEnd(play) // the samples before it may have moved the title all the same
        if (!watched) tellEnd(play)
        val at = body.position
        if (at != null && !watched) onProgress(WatchNextProgress(play.itemId, (at * 1000).roundToLong(), final = true))
        if (watched) {
            markWatched(play)
            play.tellEnd()
            onStopped(play.itemId) // also when Silo had ended the play, which was told before the mark
        }
    }

    private suspend fun markWatched(play: SiloPlay) {
        try {
            play.silo.send("POST", "/api/v2/watched/${segment(play.contentId)}")
        } catch (e: SiloError) {
            Log.w(TAG, "Marking the title watched failed (${e.status}, ${e.code ?: e.failure})")
        }
    }

    // ---- the item's files

    /** The title's skip segments from its file's markers (`watch/{id}`); empty when it has none or can't be read. */
    suspend fun segments(silo: SiloSession, itemId: UUID): List<MediaSegment> {
        val contentId = silo.ids.toNative(itemId, SiloIdKind.Item) ?: return emptyList()
        val version = try {
            watch(silo, contentId).versions.firstOrNull()
        } catch (e: SiloError) {
            Log.w(TAG, "Reading the title's markers failed (${e.status}, ${e.code ?: e.failure})")
            null
        } ?: return emptyList()
        val markers = version.markers.ifEmpty {
            listOfNotNull(
                version.intro?.let { SiloMarkerSegment("intro", it.startSeconds, it.endSeconds) },
                version.credits?.let { SiloMarkerSegment("credits", it.startSeconds, it.endSeconds) },
                version.recap?.let { SiloMarkerSegment("recap", it.startSeconds, it.endSeconds) },
                version.preview?.let { SiloMarkerSegment("preview", it.startSeconds, it.endSeconds) },
            )
        }
        return mergeOverlapping(
            markers.mapNotNull { m ->
                val kind = when (m.kind) {
                    "intro" -> SegmentKind.Intro
                    "credits" -> SegmentKind.Outro
                    "recap" -> SegmentKind.Recap
                    "preview" -> SegmentKind.Preview
                    else -> return@mapNotNull null
                }
                // as the title's page reads them (C's SiloSkips): an intro or a recap with no start starts at 0,
                // credits or a preview with no end run to the file's end (F, the review's Minor 7)
                val atFront = kind == SegmentKind.Intro || kind == SegmentKind.Recap
                val from = m.startSeconds ?: 0.0.takeIf { atFront && m.endSeconds != null } ?: return@mapNotNull null
                val to = m.endSeconds ?: version.durationSeconds.takeIf { !atFront && m.startSeconds != null }
                    ?: return@mapNotNull null
                MediaSegment(kind, (from * 1000).roundToLong(), (to * 1000).roundToLong())
                    .takeIf { from >= 0 && it.endMs > it.startMs }
            },
        )
    }

    /**
     * TV 1.4: the seek bar's previews for [itemId]'s file [versionId] (else its first file), read from Silo's own
     * `watch/{id}/trickplay`, as desktop 1.11 does for a file that says `trickplay_available`. Null when Silo has none
     * (no flag, a 404, or a layout that cannot be cut). The sheets' URLs are signed: nothing is sent with them, and
     * nothing is logged of them.
     */
    suspend fun trickplay(
        silo: SiloSession,
        itemId: UUID,
        versionId: String?,
    ): Trickplay? {
        val contentId = silo.ids.toNative(itemId, SiloIdKind.Item) ?: return null
        return try {
            val versions = watch(silo, contentId).versions
            val version = versions.firstOrNull { v ->
                versionId != null &&
                    silo.ids.remember(SiloIdKind.MediaSource, v.fileId).toString().replace("-", "") == versionId
            } ?: versions.firstOrNull()
            if (version == null || !version.trickplayAvailable) return null
            val read = silo.get(
                "/api/v2/watch/${segment(contentId)}/trickplay?file_id=${segment(version.fileId)}",
            ).siloAs(SiloTrickplay.serializer())
            val urls = read.sheets.sortedBy { it.index }.mapNotNull { SiloImages.resolve(silo.siloUrl, it.url) }
            val sound = read.thumbnailWidth > 0 && read.thumbnailHeight > 0 && read.tileColumns > 0 &&
                read.tileRows > 0 && read.intervalMs > 0 && read.thumbnailCount > 0
            val perSheet = (read.tileColumns * read.tileRows).coerceAtLeast(1)
            val needed = (read.thumbnailCount + perSheet - 1) / perSheet
            if (!sound || urls.size < needed) return null
            Trickplay(
                width = read.thumbnailWidth,
                height = read.thumbnailHeight,
                columns = read.tileColumns,
                rows = read.tileRows,
                count = read.thumbnailCount,
                intervalMs = read.intervalMs,
                tileUrls = urls,
                signed = true,
            )
        } catch (e: SiloError) {
            Log.i(TAG, "No seek previews from Silo (${e.status}, ${e.code ?: e.failure})")
            null
        }
    }

    /**
     * The files of [itemId] this TV plays as they are, judged here (Silo has no dry run): a video codec it decodes in
     * a container Media3 reads. Their ids in Glacier's models.
     */
    suspend fun directVersions(
        silo: SiloSession,
        itemId: UUID,
        device: DeviceCapabilities,
    ): Set<String> {
        val contentId = silo.ids.toNative(itemId, SiloIdKind.Item) ?: return emptySet()
        val video = buildSet {
            if (device.h264 != null) add("h264")
            if (device.hevc != null) add("hevc")
            if (device.av1 != null) add("av1")
            if (device.vp9 != null) add("vp9")
            addAll(device.otherVideoCodecs)
        }
        val versions = try {
            watch(silo, contentId).versions
        } catch (e: SiloError) {
            Log.w(TAG, "Reading the title's files failed (${e.status}, ${e.code ?: e.failure})")
            return emptySet()
        }
        return versions.filter { v ->
            val codec = v.codecVideo?.lowercase()?.let { if (it == "h265") "hevc" else it }
            val container = v.container?.lowercase()?.split(',')
            codec in video && (container == null || container.any { it.trim() in SiloPlayOffers.CONTAINERS })
        }.map { silo.ids.remember(SiloIdKind.MediaSource, it.fileId).toString().replace("-", "") }.toSet()
    }

    private suspend fun watch(silo: SiloSession, contentId: String): SiloWatch =
        silo.get("/api/v2/watch/${segment(contentId)}").siloAs(SiloWatch.serializer())

    // ---- capabilities

    private suspend fun capabilities(silo: SiloSession): SiloPlayCaps {
        val key = capsKey(silo)
        caps[key]?.let { return it }
        val read = try {
            silo.get("/api/v2/playback/capabilities").siloAs(SiloPlayCaps.serializer())
        } catch (e: SiloError) {
            throw if (e.status == NOT_FOUND) e else refusalOf(e) // TV 1.5.5: a 404 here isn't the title's
        }
        Log.i(
            TAG,
            "Playback capabilities: ${read.state}, allowed ${read.allowed}, protocols ${read.protocolVersions}, " +
                "${read.deliveries.size} deliveries",
        )
        if (!read.allowed) throw SiloPlayRefused(SiloRefusal.NotAllowed, "not_allowed")
        if (!read.state.equals("available", ignoreCase = true) || read.installationId.isNullOrEmpty()) {
            throw SiloPlayRefused(SiloRefusal.Unavailable, read.state.ifEmpty { "unavailable" })
        }
        if (read.protocolVersions.isNotEmpty() && SiloStartBody.PROTOCOL !in read.protocolVersions) {
            SiloUpgrade.raise() // a Silo that no longer speaks v3: "update Nixie"
            throw SiloError(SiloFailure.UpgradeRequired, UPGRADE, code = SiloClient.UPGRADE_CODE)
        }
        caps[key] = read
        return read
    }

    private fun forgetCaps(silo: SiloSession) {
        caps.remove(capsKey(silo))
    }

    private fun capsKey(silo: SiloSession) = silo.key + "|" + silo.acting.profileId

    // ---- the retries

    /** A write sent again unchanged while Silo can't be reached or asks to wait, within [budgetMs]. */
    private suspend fun retried(
        what: String,
        budgetMs: Long,
        send: suspend () -> JsonElement,
    ): JsonElement {
        val until = now() + budgetMs
        var wait = FIRST_WAIT_MS
        var tries = 0
        while (true) {
            tries++
            try {
                return send()
            } catch (e: SiloError) {
                if (!transient(e)) throw e
                val pause = e.retryAfterMs?.takeIf { it > 0 } ?: wait
                if (now() + pause > until) {
                    Log.w(
                        TAG,
                        "$what didn't get through (${e.status}, ${e.code ?: e.failure}): given up after $tries tries",
                    )
                    throw e
                }
                Log.i(TAG, "$what is sent again in $pause ms (${e.status}, ${e.code ?: e.failure})")
                sleep(pause)
                wait = minOf(wait * 2, MOST_WAIT_MS)
            }
        }
    }

    private fun transient(e: SiloError) = e.failure == SiloFailure.Unreachable || e.failure == SiloFailure.Busy ||
        e.status in TRANSIENT

    /** A refusal of the request itself, in the words' kinds where it has one; otherwise as it came. */
    private fun refusalOf(e: SiloError): Exception = when {
        e.failure == SiloFailure.Busy -> SiloPlayRefused(SiloRefusal.Busy, "busy", e.retryAfterMs, e)

        e.status == FORBIDDEN -> SiloPlayRefused(SiloRefusal.TitleNotAllowed, e.code ?: "forbidden", cause = e)

        // TV 1.5.5: a proxy's web page says nothing about the file
        e.status == NOT_FOUND && !e.webPage -> SiloPlayRefused(SiloRefusal.NoFile, e.code ?: "not_found", cause = e)

        else -> e
    }

    private fun refused(terminal: SiloTerminal?, outcome: String): SiloPlayRefused {
        val reason = terminal?.reason?.takeIf { it.isNotEmpty() } ?: outcome.ifEmpty { "adaptation_unavailable" }
        return SiloPlayRefused(SiloRefusal.of(reason), reason)
    }

    companion object {
        private const val TAG = "SiloPlayback"
        private const val START_PATH = "/api/v2/playback/start"

        /** How often the heartbeat reports (Silo ends a session after 45 s with none). */
        const val HEARTBEAT_MS = 5_000L

        /** How long the heartbeat goes on after the player's own last report while playing. */
        const val GRACE_MS = 45_000L

        /** A start past 0 is kept alive from here on while its stream is still being made. */
        const val PRE_START_MS = 30_000L

        /** How long before the stream's link runs out it is made fresh. */
        const val LINK_AHEAD_MS = 90_000L

        /** A session carried over for an open that never came is stopped after this. */
        const val CARRY_MS = 60_000L

        /** An open given back is stopped when no player took it within this (a transcode may start in 75 s). */
        const val GIVE_BACK_MS = 90_000L

        /** A session no player ever reported is stopped after this (the player gives a start 75 s at most). */
        const val NO_PLAYER_MS = 120_000L

        /** A start or replan sent again within this (the player waits 30 s for an open). */
        const val START_BUDGET_MS = 25_000L

        /** A stop sent again within this. */
        const val STOP_BUDGET_MS = 30_000L

        /** A bandwidth cap at or over this (1 Gbit/s) is none. */
        const val NO_CAP_KBPS = 1_000_000L

        private const val MOST_FAILURES = 8
        private const val FIRST_WAIT_MS = 1_000L
        private const val MOST_WAIT_MS = 8_000L
        private const val ASKS_BUFFER = 8
        private const val FORBIDDEN = 403
        private const val NOT_FOUND = 404
        private const val CONFLICT = 409
        private const val GONE = 410
        private const val UPGRADE = 426
        private val TRANSIENT = setOf(500, 502, 503, 504)
        private const val INSTALLATION_CHANGED = "installation_changed"
        private const val PAUSED_TIMEOUT = "playback_session_paused_timeout"
        private const val ADMIN_ENDED = "playback_session_ended"
        private const val EXHAUSTED = "adaptation_exhausted"

        /**
         * The quality for a cap: the plan's highest rung within it, or `auto` (Silo's own choice, the file as it is)
         * when there's no cap, the cap carries the file, or no rung is offered. Silo's rungs replace Glacier's tiers.
         */
        fun qualityFor(capKbps: Long?, plan: SiloPlan): String {
            val kbps = capKbps ?: return SiloPlay.AUTO
            val source = plan.source?.bitrateKbps
            if (kbps >= NO_CAP_KBPS || (source != null && kbps >= source) ||
                plan.qualities.isEmpty()
            ) {
                return SiloPlay.AUTO
            }
            val rated = plan.qualities.filter { it.bitrateKbps != null }
            val fits = rated.filter { it.bitrateKbps!! <= kbps }.maxByOrNull { it.bitrateKbps!! }
            return (fits ?: rated.minByOrNull { it.bitrateKbps!! } ?: plan.qualities.last()).label
        }

        // the plan converts the picture, or repackages the file for its container: its sound is not the only reason
        private fun SiloPlan.changesPicture() =
            decisionReason == "container_remux" || transformations.any { it.name.startsWith("video_") }

        /**
         * The review (1.1.1): a play is held below Silo's own choice only when Nixie capped it ([offer]'s bandwidth cap:
         * a stall's budget or the viewer's cap) to a named rung ([quality]). The rung Silo names on its own (a transcode
         * at `auto`) is not a step down.
         */
        fun steppedDownBy(offer: SiloPlayOffer, quality: String): Boolean =
            offer.bandwidthCapKbps != null && quality != SiloPlay.AUTO

        /**
         * TV 1.1.1: the rung above [quality] that a budget of [budgetBps] carries with room to spare (the 115 % of
         * [StreamBudget.returnsTo], as the way back to a file): the highest that fits ([qualityFor]), `auto` when it
         * carries the file. Null when [quality] is `auto` already, the plan doesn't rate the rungs, or nothing higher
         * than [quality] fits.
         */
        fun rungAbove(
            quality: String,
            plan: SiloPlan,
            budgetBps: Int,
        ): String? {
            if (quality == SiloPlay.AUTO) return null
            val next = qualityFor((StreamBudget.withRoom(budgetBps) / 1000L).coerceAtLeast(1), plan)
            if (next == SiloPlay.AUTO) return next
            val now = plan.qualities.firstOrNull { it.label == quality }?.bitrateKbps ?: return null
            val then = plan.qualities.firstOrNull { it.label == next }?.bitrateKbps ?: return null
            return next.takeIf { then > now }
        }

        /** The lower of the viewer's cap and a stall's budget, in kbit/s; null when neither holds the stream. */
        fun capOf(ask: SiloOpen): Long? = listOfNotNull(
            ask.offer.bandwidthCapKbps,
            ask.budgetBps?.let { (it / 1000L).coerceAtLeast(1) },
        ).minOrNull()?.takeIf { it < NO_CAP_KBPS }

        /** The track map of the plan's own file: the one asked for, or the version Silo moved to. */
        internal fun tracksOf(
            versions: List<SiloWatchVersion>,
            plan: SiloPlan,
            asked: SiloTrackMap,
        ): SiloTrackMap {
            val effective = plan.effectiveFileId
            if (effective.isEmpty() || effective == asked.fileId) return asked
            return versions.firstOrNull { it.fileId == effective }?.let(::SiloTrackMap) ?: asked
        }

        private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf {
            it.isString
        }?.content

        /**
         * TV 1.5.4: a copy of a set other threads change. Not Kotlin's toList(): it reads the size first and takes the
         * one item of a set of one, so a stop that ended in between failed the start with a NoSuchElementException.
         */
        internal fun <T> snapshot(items: Collection<T>): List<T> = ArrayList(items)

        private fun newAttempt() = "nixie-" + hex()

        private fun hex() = UUID.randomUUID().toString().replace("-", "")

        /** A media source id in Glacier's models (32 digits, or a UUID with dashes) as a UUID; null when it isn't one. */
        internal fun uuidOf(text: String): UUID? {
            val t = text.trim()
            val dashed = if (t.length == 32 && !t.contains('-')) {
                "${t.substring(
                    0,
                    8,
                )}-${t.substring(8, 12)}-${t.substring(12, 16)}-${t.substring(16, 20)}-${t.substring(20)}"
            } else {
                t
            }
            return runCatching { UUID.fromString(dashed) }.getOrNull()
        }
    }
}
