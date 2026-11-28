// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength", "SwallowedException", "MagicNumber")

package io.github.mbustos27.nixie.tv.jellyfin

import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What went wrong talking to Silo's own API, for the words that say it. */
enum class SiloFailure {
    /** No answer, or not Silo's JSON. */
    Unreachable,

    /** 401: a wrong name or password (or a session Silo no longer knows). */
    Refused,

    /** 429 or 503: a pause was asked for ([SiloException.retryAfterSeconds]). */
    Busy,

    /** Any other refusal. */
    Other,
}

class SiloException(
    val failure: SiloFailure,
    val status: Int = 0,
    val retryAfterSeconds: Int? = null,
    cause: Throwable? = null,
) : Exception("Silo's API answered $status ($failure)", cause)

data class SiloProfile(
    val id: String,
    val name: String,
    val hasPin: Boolean,
    val isPrimary: Boolean,
)

data class SiloDeviceStart(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresIn: Int,
    val interval: Int,
)

/** A device-code poll: [status] is pending, approved, denied, consumed, canceled or expired; the token is set when it carries the session. */
data class SiloDevicePoll(
    val status: String,
    val pollAfter: Int,
    val accessToken: String?,
    val profileId: String?,
    val profileToken: String?,
)

data class SiloConnectInfo(
    val enabled: Boolean,
    val publicUrl: String,
    val passwordLoginAvailable: Boolean,
)

/**
 * TV 1.0.2 (Silo, native step 2a): Silo's own API (`/api/v2`), the few routes a sign-in and a handoff to its
 * Jellyfin-compatible layer need (briefs/silo: auth-api.md, device-login.md). Built from those docs. A password is only
 * ever the body of [login]: never kept, logged or put in a message. Nothing but [SiloException] (or cancellation) leaves.
 */
class SiloApi(
    private val http: OkHttpClient,
    baseAddress: String,
    private val deviceId: String,
    private val deviceName: String = "Nixie for TV",
) {
    private val base = baseAddress.trim().trimEnd('/')

    /** The one request that recognises Silo's own address (`GET /api/v2/system/info`); true for Silo's JSON, false for anything else. */
    suspend fun detect(): Boolean = withContext(Dispatchers.IO) {
        try {
            http.newCall(request("/api/v2/system/info").build()).execute().use { response ->
                val json = response.header("Content-Type").orEmpty().contains("json", ignoreCase = true)
                if (!response.isSuccessful || !json) return@use false
                val root = Json.parseToJsonElement(response.body.string()).jsonObject
                root["api_major"]?.jsonPrimitive?.intOrNull != null &&
                    root["server_version"]?.jsonPrimitive?.contentOrNull != null
            }
        } catch (e: IOException) {
            false
        } catch (e: IllegalArgumentException) {
            false // not JSON, or not an address
        }
    }

    suspend fun login(username: String, password: String): String = post(
        "/api/v2/auth/login",
        token = null,
        body = buildJsonObject {
            put("username", username)
            put("password", password)
        },
    )
        .text("access_token") ?: throw SiloException(SiloFailure.Other, 200)

    suspend fun startDevice(): SiloDeviceStart {
        val root = post(
            "/api/v2/auth/device/start",
            token = null,
            body = buildJsonObject {
                put("device_name", deviceName)
                put("device_platform", "AndroidTV")
            },
        )
        return SiloDeviceStart(
            deviceCode = root.text("device_code") ?: throw SiloException(SiloFailure.Other, 201),
            userCode = root.text("user_code").orEmpty(),
            verificationUri = root.text("verification_uri").orEmpty(),
            expiresIn = root.number("expires_in") ?: DEFAULT_EXPIRES,
            interval = (root.number("interval") ?: DEFAULT_INTERVAL).coerceIn(1, MOST_SECONDS),
        )
    }

    suspend fun pollDevice(deviceCode: String): SiloDevicePoll {
        val root = post(
            "/api/v2/auth/device/poll",
            token = null,
            body = buildJsonObject { put("device_code", deviceCode) },
        )
        val tokens = root["tokens"] as? JsonObject
        return SiloDevicePoll(
            status = root.text("status") ?: "pending",
            pollAfter = (root.number("poll_after") ?: DEFAULT_INTERVAL).coerceIn(1, MOST_SECONDS),
            accessToken = tokens?.text("access_token"),
            profileId = root.text("profile_id"),
            profileToken = root.text("profile_token"),
        )
    }

    suspend fun profiles(token: String): List<SiloProfile> {
        val items = (get("/api/v2/profiles", token)["items"] as? kotlinx.serialization.json.JsonArray).orEmpty()
        return items.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val id = o.text("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            SiloProfile(id, o.text("name").orEmpty(), o.flag("has_pin"), o.flag("is_primary"))
        }
    }

    /** The profile token, or null for a wrong PIN (200 with `valid: false`). Never repeated by itself: every check counts to a lock. */
    suspend fun verifyPin(
        token: String,
        profileId: String,
        pin: String,
    ): String? {
        val root = post("/api/v2/profiles/$profileId/verify-pin", token, buildJsonObject { put("pin", pin) })
        return if (root.flag("valid")) root.text("profile_token").orEmpty() else null
    }

    /** Whether the Jellyfin layer is on, the address it tells apps to use (a hint, not validated), and whether the account's password works there. */
    suspend fun connectInfo(token: String): SiloConnectInfo {
        val root = get("/api/v2/compat/connect-info", token)
        val jellyfin = root["jellyfin"] as? JsonObject
        val account = root["account"] as? JsonObject
        return SiloConnectInfo(
            jellyfin?.flag("enabled") == true,
            jellyfin?.text("public_url").orEmpty(),
            account?.flag("password_login_available") == true,
        )
    }

    /** Approves a Jellyfin Quick Connect request ([code]) for the profile in X-Profile-Id. */
    suspend fun approveHandoff(
        token: String,
        profileId: String,
        profileToken: String?,
        code: String,
    ) {
        post(
            "/api/v2/auth/device/approve-handoff",
            token,
            buildJsonObject { put("code", code) },
            profileId,
            profileToken,
        )
    }

    /** Ends a pending device login (cancel, failure, expiry, leaving the screen). Never throws: it expires by itself. */
    suspend fun cancelDeviceLogin(deviceCode: String) {
        try {
            post("/api/v2/auth/device/cancel", null, buildJsonObject { put("device_code", deviceCode) })
        } catch (e: SiloException) {
            // expires by itself
        }
    }

    /** Never throws: a session that can't be ended is left to expire. */
    suspend fun logout(token: String) {
        try {
            post("/api/v2/auth/logout", token, null)
        } catch (e: SiloException) {
            // left to expire
        }
    }

    private suspend fun get(path: String, token: String?): JsonObject = send(request(path, token).get().build())

    private suspend fun post(
        path: String,
        token: String?,
        body: JsonObject?,
        profileId: String? = null,
        profileToken: String? = null,
    ): JsonObject {
        val builder = request(path, token)
        profileId?.let { builder.header("X-Profile-Id", it) }
        profileToken?.takeIf { it.isNotEmpty() }?.let { builder.header("X-Profile-Token", it) }
        return send(builder.post((body?.toString() ?: "").toRequestBody(JSON)).build())
    }

    private fun request(path: String, token: String? = null): Request.Builder = Request.Builder().url(base + path)
        .header("Accept", "application/json")
        .header("X-Silo-Device-Id", deviceId)
        .header("X-Silo-Device-Name", deviceName)
        .header("X-Silo-Device-Platform", "AndroidTV")
        .apply { token?.let { header("Authorization", "Bearer $it") } }

    private suspend fun send(request: Request): JsonObject = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { response ->
                val status = response.code
                when {
                    status == TOO_MANY || status == UNAVAILABLE ->
                        throw SiloException(
                            SiloFailure.Busy,
                            status,
                            NixieRetryAfter.parse(response.header("Retry-After")),
                        )

                    status == UNAUTHORIZED -> throw SiloException(SiloFailure.Refused, status)

                    !response.isSuccessful -> throw SiloException(SiloFailure.Other, status)
                }
                val text = response.body.string()
                try {
                    (
                        if (text.isBlank()) {
                            null
                        } else {
                            Json.parseToJsonElement(
                                text,
                            ) as? JsonObject
                        }
                        ) ?: JsonObject(emptyMap())
                } catch (e: IllegalArgumentException) {
                    throw SiloException(SiloFailure.Unreachable, status, cause = e)
                }
            }
        } catch (e: IOException) {
            throw SiloException(SiloFailure.Unreachable, cause = e)
        }
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf {
        it.isString
    }?.contentOrNull
    private fun JsonObject.number(name: String): Int? = (this[name] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.flag(name: String): Boolean = (this[name] as? JsonPrimitive)?.booleanOrNull == true

    private companion object {
        val JSON = "application/json".toMediaType()
        const val UNAUTHORIZED = 401
        const val TOO_MANY = 429
        const val UNAVAILABLE = 503
        const val DEFAULT_EXPIRES = 900
        const val DEFAULT_INTERVAL = 5
        const val MOST_SECONDS = 60
    }
}

/** Makes a [SiloApi] per sign-in attempt, with a Silo device id of its own (like Jellyfin's per-attempt device id). */
@Singleton
class SiloApiFactory(private val deviceName: String) {
    /** The device name the Jellyfin path sends, so the one TV is one device to the server. */
    @Inject
    constructor(jellyfin: org.jellyfin.sdk.Jellyfin) : this(jellyfin.deviceFor(null).name)

    private val http = OkHttpClient.Builder()
        .callTimeout(CALL_SECONDS, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    fun create(address: String): SiloApi = SiloApi(http, address, DeviceIds.fresh(), deviceName)

    /** The address typed in as Silo's own base address: http for a host with a port or an IP address, else https. */
    fun baseAddress(input: String): String? {
        val text = input.trim().trimEnd('/')
        if (text.isEmpty()) return null
        if (text.startsWith("http://", true) || text.startsWith("https://", true)) return text
        val host = text.substringBefore('/').substringBefore(':')
        val plain = ':' in text.substringBefore(
            '/',
        ) || host.equals("localhost", true) || host.all { it.isDigit() || it == '.' }
        return (if (plain) "http://" else "https://") + text
    }

    private companion object {
        const val CALL_SECONDS = 15L
    }
}

/** What to do with the address Silo says its Jellyfin layer is at (its `public_url` is "as configured; not validated"). */
sealed interface HintCheck {
    /** Same scheme and host as the address typed: used without asking. */
    data class Same(val url: String) : HintCheck

    /** A well-formed http(s) address that differs: shown plainly, and used only if the viewer says so. */
    data class Ask(val url: String) : HintCheck

    /** Not an address to use: user-info, another scheme, no host. */
    data object Rejected : HintCheck
}

object PublicUrl {
    fun judge(typedSilo: String, hint: String): HintCheck {
        val url = parse(hint) ?: return HintCheck.Rejected
        val typed = parse(typedSilo) ?: return HintCheck.Ask(url.first)
        val same = url.second.scheme == typed.second.scheme && url.second.host.equals(
            typed.second.host,
            ignoreCase = true,
        )
        return if (same) HintCheck.Same(url.first) else HintCheck.Ask(url.first)
    }

    /** The cleaned address and its parts; null for anything that is not a plain http(s) address with a host and no user-info. */
    private fun parse(text: String): Pair<String, java.net.URI>? {
        val uri = try {
            java.net.URI(text.trim())
        } catch (e: java.net.URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase()
        val plain = scheme == "http" || scheme == "https"
        val named = !uri.host.isNullOrEmpty() && uri.userInfo == null
        if (!plain || !named) return null
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        return "$scheme://${uri.host}$port${uri.path.orEmpty().trimEnd('/')}" to uri
    }
}

/** Failures that say nothing about what is at an address (a pause was asked for, a timeout, a TLS problem): no second look at it. */
object InconclusiveFailure {
    fun of(e: Throwable?): Boolean = generateSequence(e) { it.cause }.take(DEPTH).any {
        it is java.net.SocketTimeoutException || it is javax.net.ssl.SSLException ||
            it is java.util.concurrent.TimeoutException ||
            (
                it is org.jellyfin.sdk.api.client.exception.InvalidStatusException &&
                    (it.status == 429 || it.status == 503)
                ) ||
            it.javaClass.simpleName.contains("Timeout")
    }

    private const val DEPTH = 6
}
