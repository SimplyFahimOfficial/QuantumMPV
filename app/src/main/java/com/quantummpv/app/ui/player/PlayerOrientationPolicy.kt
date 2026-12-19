/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import android.content.pm.ActivityInfo
import com.quantummpv.app.preferences.AudioPlayerOrientation

internal object PlayerOrientationPolicy {
  /** Startup orientation from intrinsic size and container rotation; 90/270 swap the axes. */
  fun videoOrientationFor(
    width: Int,
    height: Int,
    rotation: Int,
  ): Int {
    val normalizedRotation = ((rotation % 360) + 360) % 360
    val swapsDimensions = normalizedRotation == 90 || normalizedRotation == 270
    return if ((width > height) != swapsDimensions) {
      ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    } else {
      ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }
  }

  /** Aspect-driven orientation; null keeps the launch orientation until mpv reports a valid aspect. */
  fun orientationForVideoAspect(aspect: Double?): Int? {
    if (aspect == null || !aspect.isFinite() || aspect <= 0.0) return null
    return if (aspect > 1.0) {
      ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    } else {
      ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }
  }

  fun manualOrientation(orientation: PlayerOrientation): Int? =
    when (orientation) {
      PlayerOrientation.Free -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
      PlayerOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
      PlayerOrientation.ReversePortrait -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
      PlayerOrientation.SensorPortrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
      PlayerOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
      PlayerOrientation.ReverseLandscape -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
      PlayerOrientation.SensorLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      PlayerOrientation.Video -> null
    }

  fun audioOrientation(orientation: AudioPlayerOrientation): Int =
    when (orientation) {
      // USER follows Android's rotation lock; SENSOR ignored it (mpvRx 47720b192).
      AudioPlayerOrientation.Auto -> ActivityInfo.SCREEN_ORIENTATION_USER
      AudioPlayerOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
      AudioPlayerOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
}
