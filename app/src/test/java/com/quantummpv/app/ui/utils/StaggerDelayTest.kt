package com.quantummpv.app.ui.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class StaggerDelayTest {
  @Test
  fun `rows start in order and stop growing past the last step`() {
    assertEquals(0L, staggerDelayMillis(0))
    assertEquals(35L, staggerDelayMillis(1))
    assertEquals(280L, staggerDelayMillis(8))
    assertEquals(280L, staggerDelayMillis(400))
  }
}
