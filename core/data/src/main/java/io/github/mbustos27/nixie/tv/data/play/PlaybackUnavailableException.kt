// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

/**
 * TV 1.0.2 (Silo): the server refused to start a stream because the account's bitrate limit rules out every source it
 * could offer (HTTP 400, `PlaybackUnavailable`). The original file is over that limit too, so there is nothing to fall
 * back to; a smaller ask refused this way keeps the answer before it (see PlaybackRepository.askAgain). From the
 * contract, not yet a live Silo: whether it comes as a 400 or as a 200 with an ErrorCode a live server must settle.
 */
class PlaybackUnavailableException(cause: Throwable? = null) :
    RuntimeException("The server will not play this at the account's limit", cause)
