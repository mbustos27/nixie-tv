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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * TV 1.0.2 (Silo, native step 2a): the one request that recognises Silo's own address. TV 1.1 (S0): the sign-in and every
 * other request of Silo's own API are `io.github.mbustos27.nixie.tv.silo` (core:data): SiloClient, SiloAuth, SiloSessions.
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

    private fun request(path: String): Request.Builder = Request.Builder().url(base + path)
        .header("Accept", "application/json")
        .header("X-Silo-Device-Id", deviceId)
        .header("X-Silo-Device-Name", HeaderText.ascii(deviceName)) // TV 1.1 (the review's Major 2): "Küche"
        .header("X-Silo-Device-Platform", "AndroidTV")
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
