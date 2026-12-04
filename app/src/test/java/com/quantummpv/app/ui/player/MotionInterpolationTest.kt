package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** GPU motion interpolation target and thermal guard (mpvRx 76fe0bce, 1da59efd; guard is QuantumMPV's). */
class MotionInterpolationTest {
  @Test
  fun autoTargetFollowsTheDisplayAndFixedTargetsAreUsedAsStored() {
    assertEquals(120, MotionInterpolation.mpvTargetFps(MotionInterpolation.AUTO_TARGET, 119.88f))
    assertEquals(60, MotionInterpolation.mpvTargetFps(MotionInterpolation.AUTO_TARGET, null))
    assertEquals(30, MotionInterpolation.mpvTargetFps(30, 120f))
    // A rate the choices no longer offer reads as Auto, never as an arbitrary target.
    assertEquals(90, MotionInterpolation.mpvTargetFps(48, 90f))
    // mpv accepts 15 to 240.
    assertEquals(240, MotionInterpolation.mpvTargetFps(MotionInterpolation.AUTO_TARGET, 360f))
    assertEquals(15, MotionInterpolation.mpvTargetFps(MotionInterpolation.AUTO_TARGET, 1f))
  }

  @Test
  fun everyOfferedTargetSurvivesARoundTrip() {
    MotionInterpolation.TARGET_CHOICES.forEach { assertEquals(it, MotionInterpolation.targetChoice(it)) }
    assertEquals(MotionInterpolation.AUTO_TARGET, MotionInterpolation.targetChoice(-5))
  }

  @Test
  fun surfaceKeepsTheVideoRateWhenTheTargetAddsNoFrames() {
    // 24 fps video, 60 fps target: the display should run at the target.
    assertEquals(60f, MotionInterpolation.surfaceFrameRate(60, 23.976), 0.001f)
    // 60 fps video, 60 or 30 fps target: nothing is generated, keep the video's own rate.
    assertEquals(59.94f, MotionInterpolation.surfaceFrameRate(60, 59.94), 0.001f)
    assertEquals(60f, MotionInterpolation.surfaceFrameRate(30, 60.0), 0.001f)
    assertEquals(60f, MotionInterpolation.surfaceFrameRate(60, null), 0.001f)
  }

  @Test
  fun thermalGuardPausesNearThrottlingAndResumesOnlyAfterCooling() {
    // Warm from normal playback: keep running.
    assertFalse(ThermalMonitor.shouldPauseMotionInterpolation(paused = false, headroom = 0.40f))
    assertFalse(ThermalMonitor.shouldPauseMotionInterpolation(paused = false, headroom = 0.15f))
    // Within about 4.5 °C of severe throttling: stop.
    assertTrue(ThermalMonitor.shouldPauseMotionInterpolation(paused = false, headroom = 0.14f))
    assertTrue(ThermalMonitor.shouldPauseMotionInterpolation(paused = false, headroom = 0f))
    // Once paused it stays paused through the band in between, so it cannot flap.
    assertTrue(ThermalMonitor.shouldPauseMotionInterpolation(paused = true, headroom = 0.20f))
    assertTrue(ThermalMonitor.shouldPauseMotionInterpolation(paused = true, headroom = 0.29f))
    assertFalse(ThermalMonitor.shouldPauseMotionInterpolation(paused = true, headroom = 0.30f))
    // A device that reports no headroom (1.0 from ThermalMonitor.getHeadroom) is never paused.
    assertFalse(ThermalMonitor.shouldPauseMotionInterpolation(paused = false, headroom = 1.0f))
  }

  @Test
  fun onlyTheHardRequirementsKeepTheSwitchOff() {
    assertEquals(
      setOf(MotionAvailability.UNSUPPORTED_BUILD, MotionAvailability.UNSUPPORTED_DEVICE, MotionAvailability.NEEDS_RENDERER),
      MotionAvailability.entries.filter { it.blocksEnabling }.toSet(),
    )
  }
}
