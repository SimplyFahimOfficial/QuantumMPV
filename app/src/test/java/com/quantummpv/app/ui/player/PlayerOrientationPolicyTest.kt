package com.quantummpv.app.ui.player

import android.content.pm.ActivityInfo
import com.quantummpv.app.preferences.PlayerOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerOrientationPolicyTest {
  @Test
  fun startupOrientationHandlesRotationAndMissingAspect() {
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, PlayerOrientationPolicy.videoOrientationFor(1920, 1080, 0))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, PlayerOrientationPolicy.videoOrientationFor(1920, 1080, 90))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, PlayerOrientationPolicy.videoOrientationFor(1080, 1920, 270))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, PlayerOrientationPolicy.videoOrientationFor(1080, 1920, -90))
    assertNull(PlayerOrientationPolicy.orientationForVideoAspect(null))
    assertNull(PlayerOrientationPolicy.orientationForVideoAspect(Double.NaN))
    assertNull(PlayerOrientationPolicy.orientationForVideoAspect(0.0))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, PlayerOrientationPolicy.orientationForVideoAspect(16.0 / 9.0))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, PlayerOrientationPolicy.orientationForVideoAspect(9.0 / 16.0))
  }

  @Test
  fun manualOrientationPreservesExplicitChoices() {
    assertNull(PlayerOrientationPolicy.manualOrientation(PlayerOrientation.Video))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, PlayerOrientationPolicy.manualOrientation(PlayerOrientation.Portrait))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, PlayerOrientationPolicy.manualOrientation(PlayerOrientation.Landscape))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR, PlayerOrientationPolicy.manualOrientation(PlayerOrientation.Free))
  }
}
