/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStartGateTest {
  @Test
  fun aFreshAudibleFileWaitsForUnmuteBeforeItStarts() {
    val gate = PlaybackStartGate()
    gate.desiredPaused = false
    assertTrue(gate.start(paused = false, muteRestorePending = true))
    assertTrue(gate.held)
    assertEquals(false, gate.release(canStart = true))
    assertFalse(gate.held)
    assertNull(gate.release(canStart = true))
  }

  @Test
  fun pauseDuringHoldWinsAtRestartOrFailsafe() {
    val gate = PlaybackStartGate()
    gate.desiredPaused = false
    gate.start(paused = false, muteRestorePending = true)
    assertNull(gate.request(paused = true, loading = false))
    assertEquals(true, gate.release(canStart = true))
  }

  @Test
  fun rapidPauseThenPlayUsesTheLatestIntentWithoutOpeningTheHold() {
    val gate = PlaybackStartGate()
    gate.start(paused = false, muteRestorePending = true)
    assertNull(gate.request(paused = true, loading = false))
    assertNull(gate.request(paused = false, loading = false))
    assertTrue(gate.held)
    assertEquals(false, gate.release(canStart = true))
  }

  @Test
  fun savedPositionRestoreDoesNotStartAtZeroButStillGetsTheUnmuteHold() {
    val gate = PlaybackStartGate()
    gate.desiredPaused = false
    assertTrue(gate.start(paused = true, muteRestorePending = true))
    assertFalse(gate.held)
    assertNull(gate.request(paused = false, loading = true))
    assertTrue(gate.start(paused = gate.desiredPaused, muteRestorePending = true))
    assertTrue(gate.held)
    assertEquals(false, gate.release(canStart = true))
  }

  @Test
  fun anAlreadyUnmutedRestoreStartsImmediately() {
    val gate = PlaybackStartGate()
    assertFalse(gate.start(paused = false, muteRestorePending = false))
    assertFalse(gate.held)
    assertNull(gate.release(canStart = true))
  }

  @Test
  fun stopErrorAndTeardownCannotBeUnpausedByTheFailsafe() {
    val gate = PlaybackStartGate()
    gate.desiredPaused = false
    gate.start(paused = false, muteRestorePending = true)
    assertNull(gate.release(canStart = false))
    assertFalse(gate.held)
    gate.start(paused = false, muteRestorePending = true)
    gate.cancel()
    assertNull(gate.release(canStart = true))
  }

  @Test
  fun aNewLoadDoesNotInheritTheOldHold() {
    val gate = PlaybackStartGate()
    gate.start(paused = false, muteRestorePending = true)
    gate.cancel()
    gate.desiredPaused = true
    assertTrue(gate.start(paused = true, muteRestorePending = true))
    assertFalse(gate.held)
    assertNull(gate.release(canStart = true))
  }

  @Test
  fun requestsOutsideLoadingAndTheHoldGoStraightToMpv() {
    val gate = PlaybackStartGate()
    assertEquals(true, gate.request(paused = true, loading = false))
    assertEquals(false, gate.request(paused = false, loading = false))
  }
}
