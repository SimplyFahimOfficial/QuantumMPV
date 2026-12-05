/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

/** Audio focus decisions of the background service (mpvRx 56a7deff), kept free of Android types. */
internal object AudioFocusPolicy {
  /**
   * Whether a focus request the service already made answers a new one without asking Android
   * again. While another app only borrows focus the service still owns its request and waits; a
   * play action by the user ([reclaim]) asks again instead, so playing here pauses that app.
   */
  fun answersWithoutAsking(
    ownsFocus: Boolean,
    hasFocus: Boolean,
    reclaim: Boolean,
  ): Boolean = ownsFocus && (hasFocus || !reclaim)

  /** Playback that starts while the service is the only owner must hold focus, however it started. */
  fun mustTakeFocusToPlay(
    paused: Boolean,
    detached: Boolean,
    hasFocus: Boolean,
  ): Boolean = !paused && detached && !hasFocus
}
