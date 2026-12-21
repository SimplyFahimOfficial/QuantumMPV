/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.fileops

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressEmissionThrottleTest {
  @Test
  fun emitsFirstThenThrottlesWithinInterval() {
    var now = 0L
    val throttle = ProgressEmissionThrottle(minIntervalMs = 50L) { now }
    assertTrue(throttle.shouldEmit(0.1f))
    now = 10L
    assertFalse(throttle.shouldEmit(0.2f))
    now = 49L
    assertFalse(throttle.shouldEmit(0.3f))
    now = 50L
    assertTrue(throttle.shouldEmit(0.4f))
    now = 60L
    assertFalse(throttle.shouldEmit(0.5f))
  }

  @Test
  fun finalEmissionAlwaysPassesEvenInsideInterval() {
    var now = 0L
    val throttle = ProgressEmissionThrottle(minIntervalMs = 50L) { now }
    assertTrue(throttle.shouldEmit(0.5f))
    now = 1L
    assertFalse(throttle.shouldEmit(0.6f))
    assertTrue(throttle.shouldEmit(0.6f, isFinal = true))
    assertTrue(throttle.shouldEmit(1f))
  }

  @Test
  fun resetStartsANewWindow() {
    var now = 0L
    val throttle = ProgressEmissionThrottle(minIntervalMs = 50L) { now }
    assertTrue(throttle.shouldEmit(0.2f))
    now = 5L
    assertFalse(throttle.shouldEmit(0.3f))
    throttle.reset()
    assertTrue(throttle.shouldEmit(0.3f))
  }

  @Test
  fun progressIsClampedSoCompletionIsAlwaysFinal() {
    var now = 0L
    val throttle = ProgressEmissionThrottle(minIntervalMs = 50L) { now }
    assertTrue(throttle.shouldEmit(0.5f))
    now = 1L
    assertTrue(throttle.shouldEmit(1.5f))
    assertTrue(throttle.shouldEmit(1f))
  }
}
