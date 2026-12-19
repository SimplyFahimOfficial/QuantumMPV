package com.quantummpv.app.ui.player.controls

import com.quantummpv.app.ui.player.controls.components.isSeekbarJump
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekbarJumpTest {
  @Test
  fun playbackTicksAnimateAndJumpsSnap() {
    assertFalse(isSeekbarJump(10f, 10.5f))
    assertFalse(isSeekbarJump(10f, 12f))
    assertTrue(isSeekbarJump(0f, 1250f))
    assertTrue(isSeekbarJump(500f, 30f))
    assertTrue(isSeekbarJump(42f, 0f))
  }
}
