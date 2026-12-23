/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong

/**
 * Native callbacks must never block their backend event thread on the app's native lock. Every
 * backend serializes Java-owned event values in order; events queued for a core already destroyed
 * or replaced are rejected.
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
