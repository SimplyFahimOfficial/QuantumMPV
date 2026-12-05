package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalMonitorTest {
  private fun headroom(usedEnvelope: Float): Float = ThermalMonitor.remainingHeadroom(usedEnvelope)!!

  @Test
  fun androidReportsTheEnvelopeInUseNotTheMarginLeft() {
    assertEquals(1.0f, headroom(0.0f), 0f)
    assertEquals(0.25f, headroom(0.75f), 1e-6f)
    assertEquals(0.0f, headroom(1.0f), 0f)
  }

  @Test
  fun valuesPastTheSevereThresholdAreNoHeadroomAtAll() {
    assertEquals(0.0f, headroom(1.4f), 0f)
    assertEquals(1.0f, headroom(-0.2f), 0f)
  }

  @Test
  fun unsupportedOrRateLimitedReadingsAreNotAHeadroom() {
    assertNull(ThermalMonitor.remainingHeadroom(Float.NaN))
  }

  @Test
  fun aCoolOrWarmDeviceKeepsTheConfiguredAmbientBudget() {
    // 0.5 and 0.7 of the envelope are an idle phone and one warm from ordinary playback.
    assertEquals(24, ThermalMonitor.clampAmbientSampleBudget(24, headroom(0.5f)))
    assertEquals(24, ThermalMonitor.clampAmbientSampleBudget(24, headroom(0.7f)))
  }

  @Test
  fun theAmbientBudgetShrinksAsTheDeviceNearsSevereThrottling() {
    assertEquals(12, ThermalMonitor.clampAmbientSampleBudget(24, headroom(0.8f)))
    assertEquals(8, ThermalMonitor.clampAmbientSampleBudget(24, headroom(0.9f)))
    assertEquals(4, ThermalMonitor.clampAmbientSampleBudget(24, headroom(0.97f)))
    assertEquals(4, ThermalMonitor.clampAmbientSampleBudget(24, headroom(1.3f)))
  }

  @Test
  fun theCapNeverRaisesASmallerConfiguredBudget() {
    assertEquals(6, ThermalMonitor.clampAmbientSampleBudget(6, headroom(0.8f)))
    assertEquals(4, ThermalMonitor.clampAmbientSampleBudget(6, headroom(1.0f)))
  }

  @Test
  fun anime4kIsThrottledOnlyNearSevereThrottling() {
    assertFalse(ThermalMonitor.shouldThrottleAnime4K(headroom(0.5f)))
    assertFalse(ThermalMonitor.shouldThrottleAnime4K(headroom(0.75f)))
    assertTrue(ThermalMonitor.shouldThrottleAnime4K(headroom(0.85f)))
    assertTrue(ThermalMonitor.shouldThrottleAnime4K(headroom(1.0f)))
  }
}
