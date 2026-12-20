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
  /** Saved positions at the start, or within five seconds of the end, must not resume there. */
  fun shouldRestore(
    lastPositionSeconds: Int,
    timeRemainingSeconds: Int,
  ): Boolean = lastPositionSeconds > RESTORE_MIN_POSITION_SECONDS && timeRemainingSeconds !in 1..END_WINDOW_SECONDS

  /**
   * Fast-load start position passed to mpv. Only Always mode may start away from zero; audio items
   * never restore a saved video position here.
   */
  fun initialPositionSeconds(
    lastPositionSeconds: Int?,
    savePositionOnQuit: Boolean,
    resumeMode: ResumePlaybackMode,
    audioOnly: Boolean,
  ): Double? =
    lastPositionSeconds
      ?.takeIf {
        savePositionOnQuit &&
          resumeMode == ResumePlaybackMode.Always &&
          !audioOnly &&
          it > RESTORE_MIN_POSITION_SECONDS
      }
      ?.toDouble()

  const val RESTORE_MIN_POSITION_SECONDS = 3
  const val END_WINDOW_SECONDS = 5
}
