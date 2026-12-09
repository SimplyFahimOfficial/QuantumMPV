package com.quantummpv.app.ui.player.visualizer

import org.junit.Assert.assertEquals
import org.junit.Test

class TrailStepTest {
  @Test
  fun at60HzTheTunedValuesAreUnchanged() {
    val (decay, emission, diffusion) = trailStep(1f / 60f, 0.88f, 0.004f)
    assertEquals(0.88f, decay, 1e-5f)
    assertEquals(1f, emission, 1e-4f)
    assertEquals(0.004f, diffusion, 1e-6f)
  }

  @Test
  fun twoFramesAt120HzFadeAsMuchAsOneAt60Hz() {
    val (decay) = trailStep(1f / 120f, 0.88f, 0.004f)
    assertEquals(0.88f, decay * decay, 1e-5f)
    val (_, emission) = trailStep(1f / 120f, 0.88f, 0.004f)
    // Each 120 Hz frame emits about half as much, so a steady trail stays as bright.
    assertEquals(0.52f, emission, 0.02f)
  }
}
