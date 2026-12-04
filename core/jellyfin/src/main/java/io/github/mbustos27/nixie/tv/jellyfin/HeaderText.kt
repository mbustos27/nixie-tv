// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.jellyfin

import java.text.Normalizer

/**
 * TV 1.1 (S0, the review's Major 2): text for an HTTP header value. OkHttp refuses any character outside printable
 * ASCII in a header (IllegalArgumentException), and the TV's own name ("Küche", "客厅") goes in Silo's
 * `X-Silo-Device-Name`. Accents are dropped ("Küche" is "Kuche"), anything else outside printable ASCII is left out,
 * and a name with nothing left is [fallback]. JSON bodies keep the full name.
 */
object HeaderText {
    private const val FIRST = 0x20
    private const val LAST = 0x7E

    fun ascii(text: String, fallback: String = "Nixie for TV"): String {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFD).filter { it.code in FIRST..LAST }
        return plain.replace(SPACES, " ").trim().ifEmpty { fallback }
    }

    private val SPACES = Regex(" {2,}")
}
