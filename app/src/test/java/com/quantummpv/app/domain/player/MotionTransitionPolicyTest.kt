package com.quantummpv.app.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTransitionPolicyTest {
  @Test
  fun reducedMotionMakesEveryTransitionInstantAndDisablesParallaxAndScale() {
    val reduced = MotionPreference(animationsEnabled = false)
    assertTrue(reduced.reducedMotion)
    val spec = MotionPolicy.resolve(220, reduced)
    assertTrue(spec.isInstant)
    assertFalse(spec.allowParallax)
    assertFalse(spec.allowScale)
    assertFalse(spec.allowSharedElement)
    assertEquals(listOf(0, 0, 0), MotionPolicy.staggerDelaysMs(3, 30, reduced))
    assertTrue(MotionPreference(systemAnimatorScale = 0f).reducedMotion)
  }

  @Test
  fun systemScaleAdjustsDurationAndClampsRequestedRange() {
    val half = MotionPreference(systemAnimatorScale = 0.5f)
    assertEquals(110, MotionPolicy.resolve(220, half).durationMs)
    assertEquals(600, MotionPolicy.resolve(5_000, MotionPreference()).durationMs)
    assertEquals(1, MotionPolicy.resolve(1, MotionPreference(systemAnimatorScale = 0.25f)).durationMs)
    assertEquals(listOf(0, 15, 30), MotionPolicy.staggerDelaysMs(3, 30, half))
  }

  @Test
  fun parallaxAndZoomFollowTheirOwnToggles() {
    val pref = MotionPreference(parallaxEnabled = false, videoZoomAnimationsEnabled = false)
    val spec = MotionPolicy.resolve(220, pref)
    assertFalse(spec.allowParallax)
    assertFalse(spec.allowScale)
    assertTrue(spec.allowSharedElement)
  }

  @Test
  fun gridColumnsAdaptToPhoneTabletAndTvWidths() {
    assertEquals(2, MotionPolicy.gridColumns(320))
    assertEquals(1, MotionPolicy.gridColumns(100))
    assertEquals(5, MotionPolicy.gridColumns(600))
    assertEquals(4, MotionPolicy.gridColumns(1280, minItemWidthDp = 300))
    assertEquals(8, MotionPolicy.gridColumns(4000, minItemWidthDp = 100))
    assertEquals(0, MotionPolicy.staggerDelaysMs(0, 20, MotionPreference()).size)
  }
}
