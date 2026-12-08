package com.quantummpv.app.utils.media

import org.junit.Assert.assertEquals
import org.junit.Test

class ProbedFpsTest {
  @Test
  fun aMissingProbeValueKeepsTheKnownFrameRate() {
    assertEquals(23.976f, probedFps(23.976f, 30f), 0f)
    assertEquals(30f, probedFps(Float.NaN, 30f), 0f)
    assertEquals(30f, probedFps(0f, 30f), 0f)
    assertEquals(0f, probedFps(Float.NaN, Float.NaN), 0f)
    assertEquals(0f, probedFps(-1f, 0f), 0f)
  }
}
