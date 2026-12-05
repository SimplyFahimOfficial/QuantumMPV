/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

/**
 * Pause intent during a load/transition mute. Methods run under PlaybackSession's native lock; the
 * event thread may read [held] without it. Returning null means do not write native pause yet.
 * No timers or native calls live here, so restart/failsafe/user-intent interleavings can be tested.
 */
internal class PlaybackStartGate {
  @Volatile var desiredPaused = true

  @Volatile var held = false
    private set

  fun request(paused: Boolean, loading: Boolean): Boolean? {
    desiredPaused = paused
    return paused.takeUnless { loading || held }
  }

  fun start(paused: Boolean, muteRestorePending: Boolean): Boolean {
    held = !paused && muteRestorePending
    return paused || held
  }

  /** Only a still-loaded file may be started, and the latest pause request always wins. */
  fun release(canStart: Boolean): Boolean? {
    val nativePause = desiredPaused.takeIf { held && canStart }
    cancel()
    return nativePause
  }

  fun cancel() {
    held = false
  }
}
