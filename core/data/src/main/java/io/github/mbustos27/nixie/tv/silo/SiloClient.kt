// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// SwallowedException: a refusal's body that can't be read names no problem (problemOf), by design.
@file:Suppress("MagicNumber", "ReturnCount", "TooManyFunctions", "SwallowedException")

package io.github.mbustos27.nixie.tv.silo

import io.github.mbustos27.nixie.tv.jellyfin.HeaderText
import io.github.mbustos27.nixie.tv.jellyfin.NixieRetryAfter
import java.io.IOException
import java.io.InterruptedIOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** What went wrong talking to Silo's own API, for the words that say it. */
enum class SiloFailure {
    /** No answer, or the connection broke. */
    Unreachable,

    /** 401: a wrong name or password, or a session Silo no longer knows. */
    Refused,

    /** 429 or 503 with a pause longer than Nixie waits, or after [SiloClient.MOST_WAITS] waits ([SiloError.retryAfterMs]). */
    Busy,

    /** 426, or 410 `client_upgrade_required`: this Nixie is too old for the server ("update Nixie"). */
    UpgradeRequired,

    /** An answer that is not what the contract says (not JSON, cut short, the wrong shape). */
    Malformed,

    /** Any other refusal ([SiloError.status], [SiloError.problem]). */
    Other,
}

/**
 * An RFC 9457 problem, as Silo answers every refusal (`application/problem+json`). [code] is the problem's identifier:
 * the last segment of [type] (the contract: "the final segment is the problem identifier"), else a `code` member.
 * [detail] is for a log at most, never for control flow (the contract says so) and never shown as it is.
 */
data class SiloProblem(
    val type: String?,
    val title: String?,
    val status: Int?,
    val detail: String?,
    val instance: String?,
    val code: String?,
) {
    companion object {
        /** The problem in [root], or null when it isn't one (no `type`, `title` or `code`). */
        fun of(root: JsonElement?): SiloProblem? {
            val o = root as? JsonObject ?: return null
            val type = o.text("type")
            val code = codeOf(type) ?: o.text("code")?.takeIf { it.isNotEmpty() }
            if (type == null && code == null && o.text("title") == null) return null
            return SiloProblem(type, o.text("title"), o.int("status"), o.text("detail"), o.text("instance"), code)
        }

        /** The last segment of a problem's type URI; null for none or `about:blank`. */
        fun codeOf(type: String?): String? {
            val t = type?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() && it != "about:blank" } ?: return null
            return t.substring(t.lastIndexOfAny(charArrayOf('/', ':', '#')) + 1).takeIf { it.isNotEmpty() }
        }
    }
}

/** A refusal or failure of Silo's own API. Its message names the status, the failure and the problem's code, never a body. */
class SiloError(
    val failure: SiloFailure,
    val status: Int = 0,
    val problem: SiloProblem? = null,
    /** How long Silo asked to wait (a 429 or 503's Retry-After, or the account's pause), in ms; null when not said. */
    val retryAfterMs: Long? = null,
    cause: Throwable? = null,
    code: String? = null,
    /** TV 1.5.5: the answer was a web page, so a proxy's and not Silo's: a 404 then says nothing about the title. */
    val webPage: Boolean = false,
) : Exception("Silo's API answered $status ($failure${(code ?: problem?.code)?.let { ", $it" }.orEmpty()})", cause) {
    /** The problem's identifier (`session_expired`, `client_upgrade_required`, ...), or this app's own (`no_session`). */
    val code: String? = code ?: problem?.code
}

/** The device headers every request carries. The id is the one the login session was opened with. */
data class SiloDevice(
    val id: String,
    val name: String,
    val platform: String = PLATFORM,
) {
    init {
        require(ID.matches(id)) { "A Silo device id is 1 to 128 of A-Z, a-z, 0-9, '.', '_', ':' and '-'" }
    }

    companion object {
        const val PLATFORM = "AndroidTV"
        private val ID = Regex("[A-Za-z0-9._:-]{1,128}")

        /** [raw] with every character Silo doesn't take left out (at most 128); null when nothing is left. */
        fun cleanId(raw: String): String? = raw.filter { (it.isLetterOrDigit() && it.code < 128) || it in "._:-" }
            .take(128).takeIf { it.isNotEmpty() }
    }
}

/** The household profile a request acts as: `X-Profile-Id`, and `X-Profile-Token` for a PIN profile. */
data class SiloActing(val profileId: String, val profileToken: String? = null) {
    override fun toString(): String = "SiloActing(profile, pin proof: ${!profileToken.isNullOrEmpty()})"
}

/**
 * TV 1.1 (S0): a pause Silo asked of an account (a 429 or 503's `Retry-After`), shared by every request of that
 * account, so one refusal holds the rest instead of each finding it out. Nothing is held past a day.
 */
class SiloPause(private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile
    private var until = 0L

    /** How long the account is held from now (ms); 0 when not. */
    fun remaining(): Long = (until - clock()).coerceAtLeast(0)

    fun holdFor(ms: Long) {
        val end = clock() + ms.coerceIn(0, DAY_MS)
        synchronized(this) { if (end > until) until = end }
    }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}

/**
 * TV 1.1 (S0): "update Nixie". Set once a request is refused with 426, or 410 `client_upgrade_required`, or the server
 * serves a newer API major; the app's shell says it in plain words (stream E). Never cleared during a run.
 */
object SiloUpgrade {
    private val _required = MutableStateFlow(false)
    val required: StateFlow<Boolean> = _required.asStateFlow()

    fun raise() {
        _required.value = true
    }

    /** Tests. */
    internal fun clear() {
        _required.value = false
    }
}

/**
 * TV 1.1 (S0): Silo's own API (`/api/v2`) over HTTP, for one address and one device. Every request carries the device
 * headers, a Bearer token when given, and the profile it acts as. Nothing but [SiloError] (or a cancellation) leaves.
 * - **429 and 503:** a read ([send]'s `waitBusy`, a GET by default) waits out a `Retry-After` of up to
 *   [SHORT_WAIT_MS], at most [MOST_WAITS] times; a longer one fails at once ([SiloFailure.Busy]). The pause holds the
 *   account's other reads too ([SiloPause]) unless `holdPause` is off (a PIN check's lockout, a code's poll: their
 *   own). A write is never held and never repeated: its 429 fails it at once.
 * - **410 and 426:** a 426, or a 410 `client_upgrade_required`, is [SiloFailure.UpgradeRequired] and raises
 *   [SiloUpgrade]; another 410 (an expired code, an ended play) is [SiloFailure.Other].
 * - **Problems:** a refusal's RFC 9457 body is read (16 KB at most) into [SiloError.problem].
 * No token, password, PIN or body is ever logged or put in a message.
 */
class SiloClient(
    private val http: OkHttpClient,
    baseAddress: String,
    val device: SiloDevice,
    private val pause: SiloPause = SiloPause(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Silo's own address, no trailing slash. */
    val base: String = baseAddress.trim().trimEnd('/')

    /**
     * A request of `/api/v2/...` ([path] with its query). The answer's JSON: an object or an array; `{}` for none. Its
     * answer is read on the IO threads whoever asks (F, found on the emulator: a sign-in screen asks from the main
     * thread, and an answer whose body came after its headers was read there: NetworkOnMainThreadException).
     */
    suspend fun send(
        method: String,
        path: String,
        token: String? = null,
        acting: SiloActing? = null,
        body: JsonElement? = null,
        waitBusy: Boolean = method == "GET",
        holdPause: Boolean = true,
    ): JsonElement = withContext(Dispatchers.IO) { sendHere(method, path, token, acting, body, waitBusy, holdPause) }

    // the pause and Retry-After rules, in one place
    @Suppress("CyclomaticComplexMethod", "ThrowsCount", "LongParameterList")
    private suspend fun sendHere(
        method: String,
        path: String,
        token: String?,
        acting: SiloActing?,
        body: JsonElement?,
        waitBusy: Boolean,
        holdPause: Boolean,
    ): JsonElement {
        var waits = 0
        var resent = false
        while (true) {
            val held = if (waitBusy) pause.remaining() else 0 // a write is the viewer's own: never held, never repeated
            if (held > 0) {
                if (held > SHORT_WAIT_MS || waits >= MOST_WAITS) {
                    throw SiloError(SiloFailure.Busy, 0, retryAfterMs = held, code = "paused")
                }
                waits++
                sleep(held)
            }
            val answer = try {
                await(http.newCall(request(method, path, token, acting, body)))
            } catch (e: IOException) {
                // F (seen on the emulator against the QA Silo): a kept-alive connection Silo had already closed fails
                // a read at once ("unexpected end of stream"), and OkHttp never resends by itself. A GET is asked once
                // more on a fresh connection; a write never, and a timeout never.
                if (method == "GET" && !resent && e !is InterruptedIOException) {
                    resent = true
                    http.connectionPool.evictAll()
                    continue
                }
                throw SiloError(SiloFailure.Unreachable, cause = e)
            } catch (e: IllegalArgumentException) {
                // the review's Major 2: a request OkHttp won't make (a header it refuses, an address that isn't one)
                // is this request's failure, never a crash
                throw SiloError(SiloFailure.Other, cause = e, code = "request_not_made")
            }
            answer.use { response ->
                val status = response.code
                if (status == TOO_MANY || status == UNAVAILABLE) {
                    val asked = retryAfterMs(response.header("Retry-After"), clock())
                    val wait = asked ?: if (status == TOO_MANY) DEFAULT_429_MS else DEFAULT_503_MS
                    if (holdPause) pause.holdFor(wait)
                    if (!waitBusy || wait > SHORT_WAIT_MS || waits >= MOST_WAITS) {
                        throw SiloError(SiloFailure.Busy, status, problemOf(response), asked ?: wait)
                    }
                    if (!holdPause) {
                        waits++
                        sleep(wait)
                    }
                    return@use null // asked again (a held pause is waited out at the top)
                }
                return@use answer(response, status)
            }?.let { return it }
        }
    }

    @Suppress("ThrowsCount") // one failure per status class, as the contract names them
    private fun answer(response: Response, status: Int): JsonElement {
        when {
            status == UNAUTHORIZED -> throw SiloError(SiloFailure.Refused, status, problemOf(response))

            status == GONE || status == UPGRADE -> {
                val problem = problemOf(response)
                if (status == UPGRADE || problem?.code == UPGRADE_CODE) {
                    SiloUpgrade.raise()
                    throw SiloError(SiloFailure.UpgradeRequired, status, problem)
                }
                throw SiloError(SiloFailure.Other, status, problem, webPage = NixieRetryAfter.isWebPage(response))
            }

            !response.isSuccessful -> throw SiloError(
                SiloFailure.Other,
                status,
                problemOf(response),
                webPage = NixieRetryAfter.isWebPage(response),
            )
        }
        val text = try {
            response.body.string()
        } catch (e: IOException) {
            throw SiloError(SiloFailure.Unreachable, status, cause = e) // the connection dropped mid-answer
        }
        if (text.isBlank()) return JsonObject(emptyMap())
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw SiloError(SiloFailure.Malformed, status, cause = e)
        }
        if (root !is JsonObject && root !is JsonArray) throw SiloError(SiloFailure.Malformed, status)
        return root
    }

    private fun request(
        method: String,
        path: String,
        token: String?,
        acting: SiloActing?,
        body: JsonElement?,
    ): Request {
        val builder = Request.Builder().url(base + path)
            .header("Accept", "application/json")
            .header("X-Silo-Device-Id", device.id)
            .header("X-Silo-Device-Name", HeaderText.ascii(device.name).take(NAME_MOST)) // the review's Major 2
            .header("X-Silo-Device-Platform", device.platform.take(PLATFORM_MOST))
        token?.let { builder.header("Authorization", "Bearer $it") }
        acting?.let { a ->
            builder.header("X-Profile-Id", a.profileId)
            a.profileToken?.takeIf { it.isNotEmpty() }?.let { builder.header("X-Profile-Token", it) }
        }
        val content = body?.toString()?.toRequestBody(JSON)
        val needsBody = method == "POST" || method == "PUT" || method == "PATCH"
        return builder.method(method, content ?: if (needsBody) "".toRequestBody(JSON) else null).build()
    }

    // a refusal's problem: at most 16 KB of a JSON body; never throws (a body that can't be read names nothing)
    private fun problemOf(response: Response): SiloProblem? = try {
        val type = response.header("Content-Type").orEmpty()
        if (!type.contains("json", ignoreCase = true)) {
            null
        } else {
            SiloProblem.of(json.parseToJsonElement(response.peekBody(PROBLEM_MOST).string()))
        }
    } catch (e: IOException) {
        null
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    // OkHttp's call as a suspension: a cancelled caller cancels the call
    private suspend fun await(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, r, _ -> r.close() }

                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isCancelled) cont.resumeWithException(e)
                }
            },
        )
    }

    companion object {
        /** The longest `Retry-After` a read waits out itself; a longer one fails at once. */
        const val SHORT_WAIT_MS = 10_000L

        /** How many pauses one request waits out before it fails. */
        const val MOST_WAITS = 3

        const val UPGRADE_CODE = "client_upgrade_required"
        private const val DEFAULT_429_MS = 5_000L
        private const val DEFAULT_503_MS = 1_000L
        private const val UNAUTHORIZED = 401
        private const val GONE = 410
        private const val UPGRADE = 426
        private const val TOO_MANY = 429
        private const val UNAVAILABLE = 503
        private const val PROBLEM_MOST = 16L * 1024
        private const val NAME_MOST = 120
        private const val PLATFORM_MOST = 40
        private const val DAY_MS = 86_400_000L
        private val JSON = "application/json; charset=utf-8".toMediaType()
        internal val json = Json { ignoreUnknownKeys = true }

        /** A `Retry-After` in ms: delta-seconds or an HTTP date; null when absent or not either. At most a day. */
        fun retryAfterMs(value: String?, now: Long): Long? {
            val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            text.toLongOrNull()?.let { return if (it < 0) null else minOf(it, DAY_MS / 1000) * 1000 }
            return try {
                val at = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                (at - now).coerceIn(0, DAY_MS)
            } catch (e: DateTimeParseException) {
                null
            }
        }

        /**
         * A client with Silo's own timeouts: never follows a redirect (a sign-in's body must not go elsewhere), and never
         * repeats a request on a broken connection (a spent refresh token, a counted PIN check).
         */
        fun http(): OkHttpClient = OkHttpClient.Builder()
            // the review's Minor 5: OkHttp never sends a request again by itself (a refresh, a PIN check: never twice)
            .retryOnConnectionFailure(false)
            .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        private const val CONNECT_SECONDS = 8L
        private const val CALL_SECONDS = 30L
    }
}

internal fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf {
    it.isString
}?.contentOrNull

internal fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
