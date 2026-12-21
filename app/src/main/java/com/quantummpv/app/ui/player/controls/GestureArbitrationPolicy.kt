/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.controls

import com.quantummpv.app.ui.player.SingleActionGesture
import kotlin.math.abs

/** What a player surface tap should do after arbitration. */
internal sealed interface TapDecision {
  data object Ignore : TapDecision

  data class SingleTap(
    val region: TapRegion,
    val action: SingleActionGesture,
  ) : TapDecision

  data class DoubleTapSeek(
    val region: TapRegion,
    val direction: Int,
    val accumulatedSeconds: Int,
    val continuing: Boolean,
  ) : TapDecision

  data object WaitForSecondTap : TapDecision
}

/** Seek feedback mode: cached targets can preview locally, uncached targets need a network seek. */
internal enum class SeekPreviewMode { LOCAL_PREVIEW, REMOTE_SEEK }

/** Whether the target position is already buffered, so the seek can preview without a network round trip. */
internal fun seekPreviewMode(
  bufferedRanges: List<IntRange>,
  targetSeconds: Int,
): SeekPreviewMode =
  if (bufferedRanges.any { targetSeconds >= it.first && targetSeconds <= it.last }) {
    SeekPreviewMode.LOCAL_PREVIEW
  } else {
    SeekPreviewMode.REMOTE_SEEK
  }

/**
 * Pure state machine for the player surface tap gestures. It keeps the existing tap/double-tap/multi-tap
 * semantics and adds fresh-pair vs repeat control, middle-only center taps, directional feedback and
 * cancellation when a long press or multi-touch interrupts the sequence.
 */
internal class GestureArbitrationPolicy(
  private val leftGesture: SingleActionGesture = SingleActionGesture.Seek,
  private val centerGesture: SingleActionGesture = SingleActionGesture.PlayPause,
  private val rightGesture: SingleActionGesture = SingleActionGesture.Seek,
  private val seekDurationSeconds: Int = 10,
  private val doubleTapTimeoutMs: Long = TapClassifier.DOUBLE_TAP_TIMEOUT_MS,
  private val repeatWindowMs: Long = TapClassifier.MULTI_TAP_CONTINUE_WINDOW_MS,
  /** When true, rapid taps after a double tap keep extending it; when false the next tap starts a fresh pair. */
  private val repeatOnRapidTaps: Boolean = true,
  /** When true, a center single tap only acts inside [TapClassifier.inCenterBand]. */
  private val middleOnlyCenterTap: Boolean = true,
  /** Single taps on a side configured for single-tap action act at once rather than waiting. */
  private val immediateSideSingleTap: Boolean = false,
  private val immediateLeftSingleTap: Boolean = false,
  private val immediateRightSingleTap: Boolean = false,
) {
  private var lastTapTimeMs: Long = Long.MIN_VALUE
  private var lastTapX: Float = 0f
  private var lastTapY: Float = 0f
  private var tapCount: Int = 0
  private var pendingRegion: TapRegion? = null
  private var accumulatedSeconds: Int = 0

  private fun gestureFor(region: TapRegion): SingleActionGesture =
    when (region) {
      TapRegion.LEFT -> leftGesture
      TapRegion.CENTER -> centerGesture
      TapRegion.RIGHT -> rightGesture
    }

  fun waitsForDoubleTap(region: TapRegion): Boolean {
    val action = gestureFor(region)
    return action != SingleActionGesture.None && !(region == TapRegion.CENTER && action == SingleActionGesture.Seek)
  }

  fun isImmediateSideSingleTap(region: TapRegion): Boolean =
    when (region) {
      TapRegion.LEFT -> immediateSideSingleTap || immediateLeftSingleTap
      TapRegion.RIGHT -> immediateSideSingleTap || immediateRightSingleTap
      TapRegion.CENTER -> false
    }

  /** Clear any pending sequence; long presses, multi-touch and panel opens call this. */
  fun cancel() {
    tapCount = 0
    pendingRegion = null
    accumulatedSeconds = 0
    lastTapTimeMs = Long.MIN_VALUE
  }

  /** True when a pending single tap has outlived the double-tap window and should fire. */
  fun shouldFirePendingSingleTap(nowMs: Long): Boolean =
    tapCount == 1 && pendingRegion != null && nowMs - lastTapTimeMs >= doubleTapTimeoutMs

  /** Fire the pending single tap and clear the sequence. Returns null when nothing is pending. */
  fun takePendingSingleTap(): TapDecision.SingleTap? {
    val region = pendingRegion ?: return null
    val action = gestureFor(region)
    cancel()
    return TapDecision.SingleTap(region, action)
  }

  fun onTap(
    region: TapRegion,
    x: Float,
    y: Float,
    surfaceHeight: Float,
    nowMs: Long,
    slopPx: Float,
    lockedControls: Boolean,
  ): TapDecision {
    if (lockedControls) {
      cancel()
      return TapDecision.Ignore
    }
    if (region == TapRegion.CENTER && middleOnlyCenterTap && surfaceHeight > 0f &&
      !TapClassifier.inCenterBand(y, surfaceHeight)
    ) {
      cancel()
      return TapDecision.Ignore
    }
    val configuredAction = gestureFor(region)
    if (!waitsForDoubleTap(region)) {
      cancel()
      return if (configuredAction == SingleActionGesture.None) {
        TapDecision.Ignore
      } else {
        TapDecision.SingleTap(region, configuredAction)
      }
    }
    if (isImmediateSideSingleTap(region) && configuredAction != SingleActionGesture.None) {
      cancel()
      return TapDecision.SingleTap(region, configuredAction)
    }

    val dx = x - lastTapX
    val dy = y - lastTapY
    val withinSlop = dx * dx + dy * dy < slopPx * slopPx
    val sinceLast = nowMs - lastTapTimeMs
    val direction = if (region == TapRegion.LEFT) -1 else 1

    val continuing =
      repeatOnRapidTaps && tapCount >= 2 && sinceLast < repeatWindowMs && withinSlop &&
        pendingRegion == region && configuredAction == SingleActionGesture.Seek
    if (continuing) {
      accumulatedSeconds += direction * seekDurationSeconds
      tapCount++
      lastTapTimeMs = nowMs
      lastTapX = x
      lastTapY = y
      return TapDecision.DoubleTapSeek(region, direction, accumulatedSeconds, continuing = true)
    }

    val isDouble =
      tapCount == 1 && sinceLast < doubleTapTimeoutMs && withinSlop &&
        pendingRegion == region && configuredAction == SingleActionGesture.Seek
    if (isDouble) {
      accumulatedSeconds = direction * seekDurationSeconds
      tapCount = 2
      pendingRegion = region
      lastTapTimeMs = nowMs
      lastTapX = x
      lastTapY = y
      return TapDecision.DoubleTapSeek(region, direction, accumulatedSeconds, continuing = false)
    }

    val pending = pendingRegion
    if (tapCount >= 1 && pending != null && pending != region) {
      // A tap in another region fires the pending tap first and starts a new sequence for this one.
      val firstAction = gestureFor(pending)
      accumulatedSeconds = 0
      tapCount = 1
      pendingRegion = region
      lastTapTimeMs = nowMs
      lastTapX = x
      lastTapY = y
      return if (firstAction == SingleActionGesture.None) {
        TapDecision.Ignore
      } else {
        TapDecision.SingleTap(pending, firstAction)
      }
    }

    tapCount = 1
    pendingRegion = region
    lastTapTimeMs = nowMs
    lastTapX = x
    lastTapY = y
    accumulatedSeconds = 0
    return TapDecision.WaitForSecondTap
  }

  /** Fresh-pair mode ends the multi-tap sequence after each double tap. */
  fun onDoubleTapFinished() {
    if (!repeatOnRapidTaps) cancel()
  }
}

/** Formats the accumulated directional feedback shown for a double-tap seek. */
internal fun seekFeedbackLabel(deltaSeconds: Int): String {
  val sign = if (deltaSeconds >= 0) "+" else "-"
  val total = abs(deltaSeconds)
  val minutes = total / 60
  val seconds = total % 60
  val body = if (minutes > 0) "%d:%02d".format(minutes, seconds) else "%d".format(seconds)
  return "$sign$body"
}
