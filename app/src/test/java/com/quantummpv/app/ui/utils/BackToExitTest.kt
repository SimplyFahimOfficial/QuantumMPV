package com.quantummpv.app.ui.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackToExitTest {
  @Test
  fun aSecondPressWithinTheWindowLeavesAndALateOneArmsAgain() {
    var clock = 10_000L
    val back = BackToExit(windowMs = 2_000L, now = { clock })
    assertFalse(back.press())
    clock += 1_500
    assertTrue(back.press())
    clock += 100
    assertFalse("a press after leaving starts over", back.press())
    clock += 2_500
    assertFalse("too late: arms again", back.press())
    clock += 10
    assertTrue(back.press())
  }

  @Test
  fun wouldLeaveAnswersWithoutRecordingAPress() {
    var clock = 10_000L
    val back = BackToExit(windowMs = 2_000L, now = { clock })
    assertFalse(back.wouldLeave())
    back.press()
    clock += 500
    assertTrue(back.wouldLeave())
    assertTrue("asking did not use up the armed press", back.press())
  }
}
