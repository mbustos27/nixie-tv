// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain

/**
 * TV 1.5.4: the end of a test that sets `Dispatchers.Main` and makes view models. A view model's work on IO or Default
 * comes back through Main; one still under way when the test resets Main fails it now and then with "Dispatchers.Main
 * is used concurrently with setting it" (7 of 600 runs of HomeHideTest's tests). So: a view model made in a test is
 * marked with [endsWithTest], and the tear-down calls [resetMainAfterWork] in place of `Dispatchers.resetMain()`.
 */
private val models = mutableListOf<Job>()

/** This view model's work is ended by [resetMainAfterWork]. */
fun <T : ViewModel> T.endsWithTest(): T = also { models += it.viewModelScope.coroutineContext.job }

/**
 * Cancels the marked view models' work, runs [scheduler] (the test Main's; null for an unconfined one) until all of it
 * has come back, and only then resets Main. Work that never ends (a fake that blocks) is given up on after [WAIT_MS].
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun resetMainAfterWork(scheduler: TestCoroutineScheduler? = null) {
    val ending = models.toList()
    models.clear()
    ending.forEach { it.cancel() }
    val until = System.nanoTime() + WAIT_MS * 1_000_000
    scheduler?.runCurrent()
    while (ending.any { !it.isCompleted } && System.nanoTime() < until) {
        Thread.sleep(1)
        scheduler?.runCurrent()
    }
    Dispatchers.resetMain()
}

private const val WAIT_MS = 5_000L
