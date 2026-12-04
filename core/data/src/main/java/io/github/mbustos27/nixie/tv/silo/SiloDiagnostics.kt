// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// SwallowedException: an identity Silo didn't answer is said as such, by design.
@file:Suppress("SwallowedException")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.log.Log
import kotlinx.coroutines.CancellationException

/**
 * TV 1.1 (E): Silo's `system/info` and `system/identity` for Settings › System › Server and the log's summary. The
 * server's own id is never written out: the line says only whether it is the id this TV keeps the server under (a
 * server moved over from TV 1.0.2 keeps its old one).
 */
object SiloDiagnostics {
    /** Silo's build, as Settings shows a server's version ("Silo 0a631fb9"); null when Silo didn't answer. */
    suspend fun version(silo: SiloSession): String? = info(silo)?.let { "Silo ${it.serverVersion ?: "unknown"}" }

    /** The log summary's server line. */
    suspend fun line(silo: SiloSession, server: StoredServer): String {
        val info = info(silo) ?: return "Server: Silo (no answer to system/info)"
        val identity = try {
            silo.get("/api/v2/system/identity").obj().text("server_id")
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiloError) {
            null
        }
        return lineOf(info, identity, server.id)
    }

    /** The line for [info] and the identity Silo gave ([identity], null when it didn't), [savedId] being this TV's. */
    fun lineOf(
        info: SiloSystemInfo,
        identity: String?,
        savedId: String,
    ): String {
        val same = info.contractDigest.equals(SiloContract.BUILT_AGAINST, ignoreCase = true)
        val contract = if (same) "as built" else "differs"
        val id = when (identity) {
            null -> "not answered"
            savedId -> "the saved server's"
            else -> "not the saved id (kept from TV 1.0.2)"
        }
        return "Server: Silo ${info.serverVersion ?: "unknown"}, API ${info.apiMajor}, contract $contract, identity $id"
    }

    private suspend fun info(silo: SiloSession): SiloSystemInfo? = try {
        val root = silo.get("/api/v2/system/info").obj()
        SiloSystemInfo(
            apiMajor = root.long("api_major")?.toInt() ?: 0,
            contractDigest = root.text("contract_digest"),
            serverVersion = root.text("server_version"),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiloError) {
        Log.i(TAG, "Silo's system/info couldn't be read (${e.failure} ${e.status})")
        null
    }

    private const val TAG = "SiloDiagnostics"
}
