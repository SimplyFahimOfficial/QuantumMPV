package com.quantummpv.app.ui.player.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VisualizerTrackballTest {
  @Test
  fun dragRotatesOrientationAndKeepsItNormalized() {
    val trackball = VisualizerTrackball()
    trackball.drag(dxNormalized = 0.1f, dyNormalized = 0f, dtSeconds = 1f / 60f, reducedMotion = false)
    val after = trackball.orientation
    assertTrue(after.angleRadians() > 0.1f)
    val length = kotlin.math.sqrt(after.x * after.x + after.y * after.y + after.z * after.z + after.w * after.w)
    assertEquals(1f, length, 0.001f)
  }

  @Test
  fun dragsComposeAndOppositeDragsPartiallyUndo() {
    val forward = VisualizerTrackball()
    forward.drag(0.1f, 0f, 1f / 60f, false)
    val before = forward.orientation
    forward.drag(-0.1f, 0f, 1f / 60f, false)
    assertTrue(forward.orientation.angleRadians() < before.angleRadians())
  }

  @Test
  fun inertiaDecaysFrameRateIndependently() {
    val a = VisualizerTrackball()
    val b = VisualizerTrackball()
    a.drag(0.05f, 0f, 1f / 60f, false)
    b.drag(0.05f, 0f, 1f / 60f, false)
    val start = a.velocityMagnitude()
    repeat(30) { a.advance(1f / 30f, false) }
    repeat(60) { b.advance(1f / 60f, false) }
    assertEquals(a.velocityMagnitude(), b.velocityMagnitude(), 0.02f)
    assertTrue(a.velocityMagnitude() < start)
  }

  @Test
  fun reducedMotionStopsInertiaAndHoverTilt() {
    val normal = VisualizerTrackball()
    val reduced = VisualizerTrackball()
    for (t in listOf(normal, reduced)) t.drag(0.05f, 0.02f, 1f / 60f, true)
    normal.hover(1f, -1f)
    reduced.hover(1f, -1f)
    val normalAngleBefore = normal.orientation.angleRadians()
    val reducedAngleBefore = reduced.orientation.angleRadians()
    repeat(10) { normal.advance(1f / 60f, false) }
    repeat(10) { reduced.advance(1f / 60f, true) }

    assertEquals(0f, reduced.velocityMagnitude(), 0.0001f)
    assertEquals(reducedAngleBefore, reduced.orientation.angleRadians(), 0.0001f)
    assertTrue(normal.orientation.angleRadians() > normalAngleBefore)
  }

  @Test
  fun hoverAddsSmallBoundedTiltAndResetRestoresIdentity() {
    val trackball = VisualizerTrackball()
    trackball.hover(2f, 2f)
    repeat(120) { trackball.advance(1f / 60f, false) }
    assertTrue(trackball.orientation.angleRadians() > 0f)
    assertTrue(trackball.orientation.angleRadians() < 0.5f)
    trackball.reset()
    assertEquals(VisualizerTrackball.Orientation(), trackball.orientation)
    assertEquals(0f, trackball.velocityMagnitude(), 0f)
  }

  @Test
  fun rejectsNonFiniteDrags() {
    val trackball = VisualizerTrackball()
    trackball.drag(Float.NaN, 0f, 1f / 60f, false)
    trackball.drag(Float.POSITIVE_INFINITY, 1f, 1f / 60f, false)
    assertEquals(0f, trackball.orientation.angleRadians(), 0f)
    assertEquals(0f, trackball.velocityMagnitude(), 0f)
    trackball.hover(Float.NaN, Float.NaN)
    repeat(5) { trackball.advance(1f / 60f, false) }
    assertEquals(0f, trackball.orientation.angleRadians(), 0f)
    assertTrue(abs(trackball.orientation.w - 1f) < 1e-6f)
  }
}
