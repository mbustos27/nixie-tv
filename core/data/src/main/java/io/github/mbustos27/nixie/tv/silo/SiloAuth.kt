// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MagicNumber")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** A sign-in's or a refresh's token pair. [toString] never shows a token. */
data class SiloTokens(
    val accessToken: String,
    val refreshToken: String?,
    /** How long the access token lives (s); 0 when Silo didn't say. */
    val expiresIn: Long,
    /** The account the tokens authenticate (a sign-in's `user.id`); null on a refresh. */
    val accountId: String? = null,
    val accountName: String? = null,
) {
    override fun toString(): String = "SiloTokens(refresh: ${!refreshToken.isNullOrEmpty()}, expires_in: $expiresIn)"
}

/** `GET /api/v2/system/info`: the API major, the contract's digest and the build. */
data class SiloSystemInfo(
    val apiMajor: Int,
    val contractDigest: String?,
    val serverVersion: String?,
)

data class SiloAccount(
    val id: String,
    val username: String,
    val passwordChangeRequired: Boolean,
)

/** One of the account's household profiles. */
data class SiloProfileInfo(
    val id: String,
    val name: String,
    val hasPin: Boolean,
    val isPrimary: Boolean,
    val avatarUrl: String? = null,
)

data class SiloDeviceStart(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresIn: Int,
    val interval: Int,
) {
    override fun toString(): String = "SiloDeviceStart(expires_in: $expiresIn, interval: $interval)"
}

/** A device-code poll: [status] is pending, approved, denied, consumed, canceled or expired; [tokens] once it carries the session. */
data class SiloDevicePoll(
    val status: String,
    val pollAfter: Int,
    val tokens: SiloTokens?,
    val profileId: String?,
    val profileToken: String?,
) {
    override fun toString(): String = "SiloDevicePoll(status: $status, session: ${tokens != null})"
}

/**
 * TV 1.1 (S0): the Silo contract this Nixie was built against, checked at every native sign-in (`system/info`). Only
 * `api_major` 2 is spoken. The server's `contract_digest` is compared with [BUILT_AGAINST] and a difference is logged
 * (the contract: "diagnostic only"), never refused. A newer major, or a 426 / 410 `client_upgrade_required`, is
 * "update Nixie"; an older one is a server too old for this Nixie.
 */
object SiloContract {
    const val API_MAJOR = 2

    /** The SHA-256 of the OpenAPI artifact TV 1.1 was built against (desktop 1.11's too: the QA server's, 2026-12-01). */
    const val BUILT_AGAINST = "d822beeecdb680ac7bd0b12f17b50bd4ff975de5c94d1c725c78c8150f7f8c87"

    enum class Verdict { Usable, UpdateNixie, ServerTooOld }

    fun check(info: SiloSystemInfo): Verdict {
        if (info.apiMajor > API_MAJOR) {
            Log.w(TAG, "The server speaks api_major ${info.apiMajor}: it needs a newer Nixie")
            return Verdict.UpdateNixie
        }
        if (info.apiMajor < API_MAJOR) {
            Log.w(TAG, "The server's api_major ${info.apiMajor} is older than Nixie's $API_MAJOR")
            return Verdict.ServerTooOld
        }
        if (!info.contractDigest.equals(BUILT_AGAINST, ignoreCase = true)) {
            val build = info.serverVersion ?: "unknown"
            Log.i(TAG, "The server's contract differs from the one Nixie was built against (build $build)")
        }
        return Verdict.Usable
    }

    private const val TAG = "SiloContract"
}

/**
 * TV 1.1 (S0): the sign-in's operations of Silo's own API (the OpenAPI's operation ids named per method). A password
 * or PIN is only ever a request body: never kept, logged or put in a message.
 */
class SiloAuth(val client: SiloClient) {

    /** getSystemInfo. A 426 or 410 `client_upgrade_required` is [SiloFailure.UpgradeRequired] (and raises [SiloUpgrade]). */
    suspend fun systemInfo(): SiloSystemInfo {
        val root = client.send("GET", "/api/v2/system/info").obj()
        return SiloSystemInfo(
            apiMajor = root.long("api_major")?.toInt() ?: throw SiloError(SiloFailure.Malformed, 200),
            contractDigest = root.text("contract_digest"),
            serverVersion = root.text("server_version"),
        )
    }

    /** getServerIdentity: the deployment's own id, the same at every address. */
    suspend fun serverId(): String =
        client.send("GET", "/api/v2/system/identity").obj().text("server_id")?.takeIf { it.isNotBlank() }
            ?: throw SiloError(SiloFailure.Malformed, 200)

    /** login. Never repeated by itself. */
    suspend fun login(username: String, password: String): SiloTokens = pair(
        client.send(
            "POST",
            "/api/v2/auth/login",
            body = buildJsonObject {
                put("username", username)
                put("password", password)
            },
        ).obj(),
    )

    /**
     * refreshSession: the new pair. Each refresh token is used once, so this is never repeated by itself (a refresh
     * answered but not received has spent its token). A 401 (`session_expired`) is the session's end; a 503 keeps it.
     */
    suspend fun refresh(refreshToken: String): SiloTokens = pair(
        client.send(
            "POST",
            "/api/v2/auth/refresh",
            body = buildJsonObject { put("refresh_token", refreshToken) },
        ).obj(),
    )

    /** logout. Never throws: a session that can't be ended is left to expire. */
    suspend fun logout(token: String) {
        try {
            client.send("POST", "/api/v2/auth/logout", token = token)
        } catch (e: SiloError) {
            Log.i(TAG, "Signing out on Silo failed (${e.failure} ${e.status}); the session is left to expire")
        }
    }

    /** getCurrentUser. */
    suspend fun account(token: String): SiloAccount {
        val root = client.send("GET", "/api/v2/account/me", token = token).obj()
        return SiloAccount(
            id = root.text("id")?.takeIf { it.isNotEmpty() } ?: throw SiloError(SiloFailure.Malformed, 200),
            username = root.text("username").orEmpty(),
            passwordChangeRequired = root.flag("password_change_required"),
        )
    }

    /** startDeviceLogin: the code to show and the link to open. */
    suspend fun startDevice(deviceName: String): SiloDeviceStart {
        val root = client.send(
            "POST",
            "/api/v2/auth/device/start",
            body = buildJsonObject {
                put("device_name", deviceName)
                put("device_platform", client.device.platform)
            },
        ).obj()
        return SiloDeviceStart(
            deviceCode = root.text("device_code") ?: throw SiloError(SiloFailure.Malformed, 201),
            userCode = root.text("user_code").orEmpty(),
            verificationUri = root.text("verification_uri").orEmpty(),
            expiresIn = root.long("expires_in")?.toInt() ?: DEFAULT_EXPIRES,
            interval = (root.long("interval")?.toInt() ?: DEFAULT_INTERVAL).coerceIn(1, MOST_SECONDS),
        )
    }

    /** pollDeviceLogin: a settled request carries the session (its token pair and, when approved for one, the profile). */
    suspend fun pollDevice(deviceCode: String): SiloDevicePoll {
        val root = client.send(
            "POST",
            "/api/v2/auth/device/poll",
            body = buildJsonObject { put("device_code", deviceCode) },
            holdPause = false, // a code's "slow down" is its own
        ).obj()
        val tokens = (root["tokens"] as? JsonObject)?.takeIf { it.text("access_token") != null }?.let(::pair)
        return SiloDevicePoll(
            status = root.text("status") ?: "pending",
            pollAfter = (root.long("poll_after")?.toInt() ?: DEFAULT_INTERVAL).coerceIn(1, MOST_SECONDS),
            tokens = tokens,
            profileId = root.text("profile_id")?.takeIf { it.isNotEmpty() },
            profileToken = root.text("profile_token")?.takeIf { it.isNotEmpty() },
        )
    }

    /** cancelDeviceLogin. Never throws: the code expires by itself. */
    suspend fun cancelDevice(deviceCode: String) {
        try {
            client.send("POST", "/api/v2/auth/device/cancel", body = buildJsonObject { put("device_code", deviceCode) })
        } catch (e: SiloError) {
            Log.i(TAG, "Withdrawing the code failed (${e.failure}); it expires by itself")
        }
    }

    /** listProfiles: the household's profiles (a PIN one needs [verifyPin]). */
    suspend fun profiles(token: String): List<SiloProfileInfo> {
        val items = client.send("GET", "/api/v2/profiles", token = token).obj()["items"] as? JsonArray
        return items.orEmpty().mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val id = o.text("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            SiloProfileInfo(id, o.text("name").orEmpty(), o.flag("has_pin"), o.flag("is_primary"), avatarOf(o))
        }
    }

    /**
     * verifyProfilePIN: the profile token, or null for a wrong PIN (200 with `valid: false`). Never repeated by itself,
     * and its 429 (five wrong PINs lock the profile) holds nothing else: every check counts toward the lock.
     */
    suspend fun verifyPin(
        token: String,
        profileId: String,
        pin: String,
    ): String? {
        val root = client.send(
            "POST",
            "/api/v2/profiles/${segment(profileId)}/verify-pin",
            token = token,
            body = buildJsonObject { put("pin", pin) },
            waitBusy = false,
            holdPause = false,
        ).obj()
        return if (root.flag("valid")) root.text("profile_token").orEmpty() else null
    }

    private fun pair(root: JsonObject): SiloTokens {
        val user = root["user"] as? JsonObject
        return SiloTokens(
            accessToken = root.text("access_token").orEmpty().ifEmpty { throw SiloError(SiloFailure.Malformed, 200) },
            refreshToken = root.text("refresh_token")?.takeIf { it.isNotEmpty() },
            expiresIn = root.long("expires_in") ?: 0,
            accountId = user?.text("id")?.takeIf { it.isNotEmpty() },
            accountName = user?.text("username"),
        )
    }

    private companion object {
        const val TAG = "SiloAuth"
        const val DEFAULT_EXPIRES = 900
        const val DEFAULT_INTERVAL = 5
        const val MOST_SECONDS = 60
    }
}

/** [id] as one path segment (ids are opaque: anything but unreserved characters is escaped). */
internal fun segment(id: String): String = java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")

/** Silo's answer as an object; anything else is [SiloFailure.Malformed]. */
internal fun JsonElement.obj(): JsonObject = this as? JsonObject ?: throw SiloError(SiloFailure.Malformed, 200)

internal fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

/**
 * TV 1.1.1: the profile's picture as Silo lists it, an address (absolute, or a root path on Silo): `avatar_url`, else
 * `avatar` unless `avatar_source` says "none". A preset's bare name is no address, and neither is a `//host` path:
 * null, and "Who's watching" shows the initial.
 */
internal fun avatarOf(o: JsonObject): String? {
    val value = (o.text("avatar_url") ?: o.text("avatar").takeUnless { o.text("avatar_source") == "none" })
        ?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val web = value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)
    return value.takeIf { web || (value.startsWith("/") && !value.startsWith("//")) }
}

internal fun JsonObject.flag(name: String): Boolean =
    (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true

/** Rethrows a cancellation; anything else is [block]'s to handle. */
internal inline fun <T> siloCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: SiloError) {
    Result.failure(e)
}
