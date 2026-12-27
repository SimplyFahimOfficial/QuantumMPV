/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

internal object PlaybackResumePolicy {
  /**
   * Saved positions at the start, or with 1 to 5 seconds left, must not resume there. A remaining time of 0
   * means the duration was unknown, so it restores.
   */
  fun shouldRestore(
    lastPositionSeconds: Int,
    timeRemainingSeconds: Int,
  ): Boolean = lastPositionSeconds > RESTORE_MIN_POSITION_SECONDS && timeRemainingSeconds !in 1..END_WINDOW_SECONDS

  /** Fast-load start position passed to mpv. The caller decides whether this load restores at all. */
  fun initialPositionSeconds(lastPositionSeconds: Int?): Double? =
    lastPositionSeconds?.takeIf { it > RESTORE_MIN_POSITION_SECONDS }?.toDouble()

  const val RESTORE_MIN_POSITION_SECONDS = 3
  const val END_WINDOW_SECONDS = 5
}
