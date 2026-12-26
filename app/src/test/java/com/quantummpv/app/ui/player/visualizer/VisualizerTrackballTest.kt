package com.quantummpv.app.ui.player.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VisualizerTrackballTest {
  @Test
  fun dragRotatesOrientationAndKeepsItNormalized() {
    val trackball = VisualizerTrackball()
    trackball.drag(dxNormalized = 0.1f, dyNormalized = 0f, dtSeconds = 1f / 60f)
    val after = trackball.orientation
    assertTrue(after.angleRadians() > 0.1f)
    val length = kotlin.math.sqrt(after.x * after.x + after.y * after.y + after.z * after.z + after.w * after.w)
    assertEquals(1f, length, 0.001f)
  }

  @Test
  fun dragsComposeAndOppositeDragsPartiallyUndo() {
    val forward = VisualizerTrackball()
    forward.drag(0.1f, 0f, 1f / 60f)
    val before = forward.orientation
    forward.drag(-0.1f, 0f, 1f / 60f)
    assertTrue(forward.orientation.angleRadians() < before.angleRadians())
  }

  @Test
  fun inertiaDecaysFrameRateIndependently() {
    val a = VisualizerTrackball()
    val b = VisualizerTrackball()
    a.drag(0.05f, 0f, 1f / 60f)
    b.drag(0.05f, 0f, 1f / 60f)
    a.release()
    b.release()
    val start = a.velocityMagnitude()
    repeat(30) { a.advance(1f / 30f, false) }
    repeat(60) { b.advance(1f / 60f, false) }
    assertEquals(a.velocityMagnitude(), b.velocityMagnitude(), 0.02f)
    assertTrue(a.velocityMagnitude() < start)
    assertTrue(a.velocityMagnitude() > 0f)
  }

  @Test
  fun heldBallStaysWithTheFingerAndReleasedBallCoasts() {
    val trackball = VisualizerTrackball()
    trackball.drag(0.05f, 0f, 1f / 60f)
    val dragged = trackball.orientation.angleRadians()
    trackball.advance(1f / 60f, false)
    assertEquals(dragged, trackball.orientation.angleRadians(), 1e-4f)
    val velocity = trackball.velocityMagnitude()
    trackball.release()
    trackball.advance(1f / 60f, false)
    assertEquals(dragged + velocity / 60f, trackball.orientation.angleRadians(), 1e-3f)
  }

  @Test
  fun restingBeforeLiftingDoesNotFling() {
    val trackball = VisualizerTrackball()
    trackball.drag(0.05f, 0f, 1f / 60f)
    val velocity = trackball.velocityMagnitude()
    repeat(18) { trackball.advance(1f / 60f, false) }
    trackball.release()
    assertTrue(trackball.velocityMagnitude() < velocity * 0.05f)
  }

  @Test
  fun reducedMotionStopsInertiaAndHoverTilt() {
    val normal = VisualizerTrackball()
    val reduced = VisualizerTrackball()
    for (t in listOf(normal, reduced)) {
      t.drag(0.05f, 0.02f, 1f / 60f)
      t.release()
    }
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
  fun hoverTiltsTheViewAndLeavesNoTraceWhenItEnds() {
    val trackball = VisualizerTrackball()
    val matrix = FloatArray(16)
    fun settle(x: Float, y: Float) {
      trackball.hover(x, y)
      repeat(120) { trackball.advance(1f / 60f, false) }
      trackball.writeRotationMatrix(matrix)
    }
    settle(1f, 0f)
    assertTrue(abs(matrix[2]) > 0.05f)
    settle(1f, 1f)
    settle(0f, 1f)
    settle(0f, 0f)
    assertEquals(VisualizerTrackball.Orientation(), trackball.orientation)
    for (i in 0 until 16) assertEquals(if (i % 5 == 0) 1f else 0f, matrix[i], 1e-4f)
  }

  @Test
  fun grabStopsACoastingBall() {
    val trackball = VisualizerTrackball()
    trackball.drag(0.05f, 0f, 1f / 60f)
    trackball.release()
    trackball.grab()
    val caught = trackball.orientation
    repeat(10) { trackball.advance(1f / 60f, false) }
    assertEquals(caught, trackball.orientation)
  }

  @Test
  fun rejectsNonFiniteDrags() {
    val trackball = VisualizerTrackball()
    trackball.drag(Float.NaN, 0f, 1f / 60f)
    trackball.drag(Float.POSITIVE_INFINITY, 1f, 1f / 60f)
    assertEquals(0f, trackball.orientation.angleRadians(), 0f)
    assertEquals(0f, trackball.velocityMagnitude(), 0f)
    trackball.hover(Float.NaN, Float.NaN)
    repeat(5) { trackball.advance(1f / 60f, false) }
    assertEquals(0f, trackball.orientation.angleRadians(), 0f)
    assertTrue(abs(trackball.orientation.w - 1f) < 1e-6f)
  }
}

class VisualizerTrackballMatrixTest {
  @Test
  fun identityOrientationWritesIdentityMatrix() {
    val matrix = FloatArray(16)
    VisualizerTrackball().writeRotationMatrix(matrix)
    val expected = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
    for (i in 0 until 16) assertEquals(expected[i], matrix[i], 1e-5f)
  }

  @Test
  fun dragWritesOrthonormalRotationMatrix() {
    val trackball = VisualizerTrackball()
    trackball.drag(dxNormalized = 0.3f, dyNormalized = -0.2f, dtSeconds = 1f / 60f)
    val m = FloatArray(16)
    trackball.writeRotationMatrix(m)
    for (col in 0 until 3) {
      val length = kotlin.math.sqrt(m[col * 4] * m[col * 4] + m[col * 4 + 1] * m[col * 4 + 1] + m[col * 4 + 2] * m[col * 4 + 2])
      assertEquals(1f, length, 1e-4f)
    }
    for (a in 0 until 3) {
      for (b in a + 1 until 3) {
        val dot = m[a * 4] * m[b * 4] + m[a * 4 + 1] * m[b * 4 + 1] + m[a * 4 + 2] * m[b * 4 + 2]
        assertEquals(0f, dot, 1e-4f)
      }
    }
    val det =
      m[0] * (m[5] * m[10] - m[9] * m[6]) -
        m[4] * (m[1] * m[10] - m[9] * m[2]) +
        m[8] * (m[1] * m[6] - m[5] * m[2])
    assertEquals(1f, det, 1e-3f)
  }
}
