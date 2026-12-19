package com.quantummpv.app.ui.player.controls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryUsedTest {
  @Test
  fun chargeDrawnIsShownOnlyWhileDischarging() {
    assertEquals("12.5 mAh", batteryUsedText(3_000_000, 2_987_500))
    assertNull(batteryUsedText(3_000_000, 3_100_000))
    assertNull(batteryUsedText(null, 2_000_000))
  }
}
