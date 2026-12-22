package com.quantummpv.app.ui.player.controls

import com.quantummpv.app.ui.player.SingleActionGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TapClassifierTest {
  private fun waits(
    region: TapRegion,
    left: SingleActionGesture = SingleActionGesture.Seek,
    center: SingleActionGesture = SingleActionGesture.PlayPause,
    right: SingleActionGesture = SingleActionGesture.Seek,
    locked: Boolean = false,
  ) = TapClassifier.waitsForDoubleTap(region, locked, left, center, right)

  @Test
  fun defaultsWaitOnlyWhereDoubleTapDoesSomething() {
    assertTrue(waits(TapRegion.LEFT))
    assertTrue(waits(TapRegion.CENTER))
    assertTrue(waits(TapRegion.RIGHT))
  }

  @Test
  fun regionsWithoutDoubleTapActActImmediately() {
    assertFalse(waits(TapRegion.CENTER, center = SingleActionGesture.None))
    assertFalse(waits(TapRegion.LEFT, left = SingleActionGesture.None))
    assertTrue(waits(TapRegion.RIGHT, left = SingleActionGesture.None))
    // Seek is not a centre action, so the centre never waits for it.
    assertFalse(waits(TapRegion.CENTER, center = SingleActionGesture.Seek))
  }

  @Test
  fun lockedControlsNeverWait() {
    assertFalse(waits(TapRegion.RIGHT, locked = true))
    assertFalse(waits(TapRegion.CENTER, locked = true))
  }

  @Test
  fun regionsFollowTheSeekAreaWidth() {
    assertEquals(TapRegion.LEFT, TapClassifier.region(x = 100f, width = 1000f, seekAreaPercent = 35))
    assertEquals(TapRegion.CENTER, TapClassifier.region(x = 500f, width = 1000f, seekAreaPercent = 35))
    assertEquals(TapRegion.RIGHT, TapClassifier.region(x = 700f, width = 1000f, seekAreaPercent = 35))
    assertEquals(TapRegion.CENTER, TapClassifier.region(x = 100f, width = 1000f, seekAreaPercent = 0))
  }

  @Test
  fun seekSensitivityMeansTheSamePhysicalDistanceOnEveryScreen() {
    // Unchanged on the reference density.
    assertEquals(0.05f, TapClassifier.seekSecondsPerPixel(0.05f, 2.75f), 1e-6f)
    // A denser screen has more pixels per centimetre, so each pixel is worth less time.
    val dense = TapClassifier.seekSecondsPerPixel(0.05f, 3.5f)
    val sparse = TapClassifier.seekSecondsPerPixel(0.05f, 2f)
    assertEquals(0.05f * 2.75f, dense * 3.5f, 1e-5f)
    assertEquals(dense * 3.5f, sparse * 2f, 1e-5f)
  }

  @Test
  fun edgeDeadZonesOnlyApplyWhereTheSystemClaimsTheEdge() {
    assertTrue(TapClassifier.isInSideEdgeDeadZone(x = 10f, width = 1000f, leftEdgePx = 66f, rightEdgePx = 66f))
    assertTrue(TapClassifier.isInSideEdgeDeadZone(x = 990f, width = 1000f, leftEdgePx = 66f, rightEdgePx = 66f))
    assertFalse(TapClassifier.isInSideEdgeDeadZone(x = 500f, width = 1000f, leftEdgePx = 66f, rightEdgePx = 66f))
    // Three-button navigation reports no gesture insets.
    assertFalse(TapClassifier.isInSideEdgeDeadZone(x = 1f, width = 1000f, leftEdgePx = 0f, rightEdgePx = 0f))
  }

  @Test
  fun swipeUpOnlyStartsInTheBottomBand() {
    assertTrue(TapClassifier.isInSwipeUpBand(y = 900f, height = 1000f))
    assertTrue(TapClassifier.isInSwipeUpBand(y = 600f, height = 1000f))
    assertFalse(TapClassifier.isInSwipeUpBand(y = 300f, height = 1000f))
  }

  @Test
  fun slopCheckUsesTheDistanceFromTheDownPosition() {
    assertTrue(TapClassifier.withinSlop(dx = 3f, dy = 4f, slopPx = 6f))
    assertFalse(TapClassifier.withinSlop(dx = 6f, dy = 8f, slopPx = 10f))
  }

  @Test
  fun theCenterSingleTapBandIsTheMiddleThirtyPercent() {
    org.junit.Assert.assertFalse(TapClassifier.inCenterBand(340f, 1000f))
    org.junit.Assert.assertTrue(TapClassifier.inCenterBand(350f, 1000f))
    org.junit.Assert.assertTrue(TapClassifier.inCenterBand(649f, 1000f))
    org.junit.Assert.assertFalse(TapClassifier.inCenterBand(650f, 1000f))
  }

  @Test
  fun playlistSwipeTakesTheLowerMiddleThirdAndOnlyClearUpwardDrags() {
    assertTrue(TapClassifier.isInPlaylistSwipeArea(x = 500f, y = 900f, width = 1000f, height = 1000f))
    assertTrue(TapClassifier.isInPlaylistSwipeArea(x = 334f, y = 600f, width = 1000f, height = 1000f))
    assertFalse(TapClassifier.isInPlaylistSwipeArea(x = 300f, y = 900f, width = 1000f, height = 1000f))
    assertFalse(TapClassifier.isInPlaylistSwipeArea(x = 500f, y = 500f, width = 1000f, height = 1000f))

    assertEquals(1, TapClassifier.playlistSwipeDirection(dx = 5f, dy = -30f, slop = 10f))
    assertEquals(0, TapClassifier.playlistSwipeDirection(dx = 4f, dy = -6f, slop = 10f))
    assertEquals(0, TapClassifier.playlistSwipeDirection(dx = 9f, dy = -12f, slop = 10f))
    assertEquals(-1, TapClassifier.playlistSwipeDirection(dx = 0f, dy = 12f, slop = 10f))
    assertEquals(-1, TapClassifier.playlistSwipeDirection(dx = 20f, dy = -15f, slop = 10f))
  }
}

class GestureArbitrationPolicyTest {
  private fun policy(
    repeat: Boolean = true,
    immediateSide: Boolean = false,
    seekDuration: Int = 10,
  ) = GestureArbitrationPolicy(
    seekDurationSeconds = seekDuration,
    repeatOnRapidTaps = repeat,
    immediateSideSingleTap = immediateSide,
  )

  @Test
  fun firstTapWaitsAndTimesOutIntoASingleTap() {
    val p = policy()
    assertEquals(
      TapDecision.WaitForSecondTap,
      p.onTap(TapRegion.CENTER, 500f, 500f, 1000f, nowMs = 0L, slopPx = 40f, lockedControls = false),
    )
    assertFalse(p.shouldFirePendingSingleTap(100L))
    assertTrue(p.shouldFirePendingSingleTap(300L))
    val single = p.takePendingSingleTap()!!
    assertEquals(TapRegion.CENTER, single.region)
    assertEquals(com.quantummpv.app.ui.player.SingleActionGesture.PlayPause, single.action)
    assertNull(p.takePendingSingleTap())
  }

  @Test
  fun doubleTapSeeksAndRapidTapsAccumulateInRepeatMode() {
    val p = policy(repeat = true)
    p.onTap(TapRegion.RIGHT, 900f, 500f, 1000f, 0L, 40f, false)
    val second = p.onTap(TapRegion.RIGHT, 905f, 500f, 1000f, 120L, 40f, false) as TapDecision.DoubleTapSeek
    assertEquals(1, second.direction)
    assertEquals(10, second.accumulatedSeconds)
    assertFalse(second.continuing)
    val third = p.onTap(TapRegion.RIGHT, 902f, 502f, 1000f, 400L, 40f, false) as TapDecision.DoubleTapSeek
    assertEquals(20, third.accumulatedSeconds)
    assertTrue(third.continuing)
    val left = p.onTap(TapRegion.LEFT, 100f, 500f, 1000f, 500L, 40f, false) as TapDecision.SingleTap
    // A tap in another region fires the pending region's tap first.
    assertEquals(TapRegion.RIGHT, left.region)
  }

  @Test
  fun freshPairModeStartsOverAfterEachDoubleTap() {
    val p = policy(repeat = false)
    p.onTap(TapRegion.LEFT, 100f, 500f, 1000f, 0L, 40f, false)
    val second = p.onTap(TapRegion.LEFT, 105f, 500f, 1000f, 100L, 40f, false) as TapDecision.DoubleTapSeek
    assertEquals(-10, second.accumulatedSeconds)
    p.onDoubleTapFinished()
    val next = p.onTap(TapRegion.LEFT, 105f, 500f, 1000f, 300L, 40f, false)
    assertEquals(TapDecision.WaitForSecondTap, next)
  }

  @Test
  fun longPressAndMultiTouchCancelPendingTaps() {
    val p = policy()
    p.onTap(TapRegion.CENTER, 500f, 500f, 1000f, 0L, 40f, false)
    p.cancel()
    assertNull(p.takePendingSingleTap())
    assertFalse(p.shouldFirePendingSingleTap(1000L))
  }

  @Test
  fun centerTapOutsideMiddleBandAndLockedControlsAreIgnored() {
    val p = policy()
    assertEquals(TapDecision.Ignore, p.onTap(TapRegion.CENTER, 500f, 50f, 1000f, 0L, 40f, false))
    assertEquals(TapDecision.Ignore, p.onTap(TapRegion.CENTER, 500f, 500f, 1000f, 0L, 40f, true))
    assertEquals(TapDecision.Ignore, p.onTap(TapRegion.LEFT, 100f, 500f, 1000f, 0L, 40f, true))
  }

  @Test
  fun immediateSideSingleTapActsWithoutWaiting() {
    val p = policy(immediateSide = true)
    val decision = p.onTap(TapRegion.RIGHT, 900f, 500f, 1000f, 0L, 40f, false) as TapDecision.SingleTap
    assertEquals(TapRegion.RIGHT, decision.region)
    assertEquals(com.quantummpv.app.ui.player.SingleActionGesture.Seek, decision.action)
  }

  @Test
  fun bufferedTargetsPreviewLocallyAndUnbufferedTargetsNeedRemoteSeek() {
    assertEquals(SeekPreviewMode.LOCAL_PREVIEW, seekPreviewMode(listOf(0..30, 90..120), 100))
    assertEquals(SeekPreviewMode.REMOTE_SEEK, seekPreviewMode(listOf(0..30, 90..120), 60))
  }

  @Test
  fun feedbackLabelsKeepDirectionAndMinuteFormatting() {
    assertEquals("+10", seekFeedbackLabel(10))
    assertEquals("-1:05", seekFeedbackLabel(-65))
  }
}
