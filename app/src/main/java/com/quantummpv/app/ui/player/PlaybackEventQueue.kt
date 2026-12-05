/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong

/**
 * FongMi acknowledges Surface replacements on its native event thread. That thread must never
 * wait on the app's native lock while a Surface callback holds it waiting for the acknowledgement.
 * Forward Java-owned event values in order; reject queued events from a core already destroyed.
 */
internal class PlaybackEventQueue(
  private val executor: Executor,
) {
  private val epoch = AtomicLong()
  val revision: Long get() = epoch.get()

  fun invalidate() {
    epoch.incrementAndGet()
  }

  fun submit(block: () -> Unit) {
    val submittedEpoch = epoch.get()
    executor.execute {
      if (submittedEpoch == epoch.get()) block()
    }
  }
}
