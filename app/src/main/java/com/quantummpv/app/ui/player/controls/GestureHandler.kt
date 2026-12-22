/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

@file:Suppress("LocalContextGetResourceValueCall")

package com.quantummpv.app.ui.player.controls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quantummpv.app.R
import com.quantummpv.app.preferences.AudioPreferences
import com.quantummpv.app.preferences.GesturePreferences
import com.quantummpv.app.preferences.MpvConfigOverridePolicy
import com.quantummpv.app.preferences.PlayerPreferences
import com.quantummpv.app.preferences.SubtitlesPreferences
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.presentation.components.LeftSideOvalShape
import com.quantummpv.app.presentation.components.RightSideOvalShape
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.player.Panels
import com.quantummpv.app.ui.player.PlaybackSession
import com.quantummpv.app.ui.player.PlayerUpdates
import com.quantummpv.app.ui.player.PlayerViewModel
import com.quantummpv.app.ui.player.Sheets
import com.quantummpv.app.ui.player.SingleActionGesture
import com.quantummpv.app.ui.player.getSubtitleHitboxBounds
import com.quantummpv.app.ui.player.getTrackSelectionId
import com.quantummpv.app.ui.theme.AppMotion
import com.quantummpv.app.ui.theme.playerRippleConfiguration
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val holdSpeedPresets =
  listOf(0.5f, 1f, 1.5f, 2f, 2.5f, 3f, 3.5f, 4f, 4.5f, 5f, 5.5f, 6f, 6.5f, 7f, 7.5f, 8f)
private const val SPEED_HOLD_INTENT_THRESHOLD_MS = 250L

private enum class GestureOwner {
  SPEED,
  VERTICAL,
  SUBTITLE_VERTICAL,
  PINCH,
  HORIZONTAL_SEEK,
  SUBTITLE_SEEK,
}

private const val SWIPE_SPEED_STEP = 0.25f
private const val SWIPE_SPEED_MIN = 0.5f
private const val SWIPE_SPEED_MAX = 4f
private const val SWIPE_SPEED_FEEDBACK_MS = 1_000L
private val SWIPE_SPEED_STEP_DISTANCE = 20.dp

/** Next 0.25x step; 1.1x lands on 1.25x or 1x, and a speed outside 0.5x-4x never moves further out. */
internal fun swipeSpeedStep(
  speed: Float,
  up: Boolean,
): Float {
  val grid = speed / SWIPE_SPEED_STEP
  return if (up) {
    ((floor(grid + 0.001f) + 1f) * SWIPE_SPEED_STEP).coerceAtMost(maxOf(SWIPE_SPEED_MAX, speed))
  } else {
    ((ceil(grid - 0.001f) - 1f) * SWIPE_SPEED_STEP).coerceAtLeast(minOf(SWIPE_SPEED_MIN, speed))
  }
}

internal fun swipeSpeedAfter(
  start: Float,
  steps: Int,
): Float {
  var speed = start
  repeat(abs(steps)) { speed = swipeSpeedStep(speed, up = steps > 0) }
  return speed
}

internal fun clearOwnedSpeedSwipeUpdate(
  current: PlayerUpdates,
  shownSpeed: PlayerUpdates.DynamicSpeedControl?,
): PlayerUpdates =
  if (shownSpeed != null && current === shownSpeed) PlayerUpdates.None else current

private fun nearestHoldSpeedPreset(speed: Float): Float =
  holdSpeedPresets.minByOrNull { abs(it - speed) } ?: holdSpeedPresets.first()

@Suppress("CyclomaticComplexMethod", "MultipleEmitters")
@Composable
fun GestureHandler(
  viewModel: PlayerViewModel,
  interactionSource: MutableInteractionSource,
  modifier: Modifier = Modifier,
  externalPanelShown: Boolean = false,
  onDismissExternalPanel: () -> Unit = {},
  onLockedTouchSideChanged: (isLeft: Boolean) -> Unit = {},
) {
  val playerPreferences = koinInject<PlayerPreferences>()
  val audioPreferences = koinInject<AudioPreferences>()
  val gesturePreferences = koinInject<GesturePreferences>()
  val subtitlesPreferences = koinInject<SubtitlesPreferences>()
  val context = LocalContext.current
  val currentOnLockedTouchSideChanged by rememberUpdatedState(onLockedTouchSideChanged)
  val subtitleTracks by viewModel.subtitleTracks.collectAsState(emptyList())
  val videoAspectState by PlaybackSession.propDouble["video-params/aspect"].collectAsState()
  val videoZoomState by PlaybackSession.propDouble["video-zoom"].collectAsState()
  val videoPanYState by PlaybackSession.propDouble["video-pan-y"].collectAsState()
  val subUseMarginsState by PlaybackSession.propString["sub-use-margins"].collectAsState()

  fun getSubtitleScreenY(
    subPos: Int,
    width: Float,
    height: Float,
  ): Float {
    val activeSid = getTrackSelectionId("sid")
    val activeSubTrack = subtitleTracks.find { it.id == activeSid }
    val isActiveSubAss =
      activeSubTrack?.codec?.contains("ass", ignoreCase = true) == true ||
        activeSubTrack?.codec?.contains("ssa", ignoreCase = true) == true
    val overrideAss = subtitlesPreferences.overrideAssSubs.get()
    val subUseMargins = subUseMarginsState != "no"
    val renderInVideoFrame = (isActiveSubAss && !overrideAss) || !subUseMargins

    if (renderInVideoFrame) {
      val va = videoAspectState?.toFloat()
      if (va != null && va > 0f) {
        val sa = width / height
        val videoHeight =
          if (va >= sa) {
            width / va
          } else {
            height
          }
        val zoom = videoZoomState?.toFloat() ?: 0f
        val videoScale = 2f.pow(zoom)
        val videoPanY = videoPanYState?.toFloat() ?: 0f
        val screenCenterY = height / 2f
        val subtitleScreenY = screenCenterY + (subPos / 100f - 0.5f + videoPanY) * videoHeight * videoScale
        return subtitleScreenY.coerceIn(0f, height)
      }
    }
    return (height * (subPos / 100f)).coerceIn(0f, height)
  }

  val panelShown by viewModel.panelShown.collectAsState()
  val anyPanelShown = panelShown != Panels.None || externalPanelShown
  val allowGesturesInPanels by playerPreferences.allowGesturesInPanels.collectAsState()
  // The tap pointer block outlives compositions; it must read the panel state of the moment.
  val currentAnyPanelShown by rememberUpdatedState(anyPanelShown)
  val currentAllowGesturesInPanels by rememberUpdatedState(allowGesturesInPanels)
  val currentExternalPanelShown by rememberUpdatedState(externalPanelShown)
  val currentOnDismissExternalPanel by rememberUpdatedState(onDismissExternalPanel)
  // Subtitle tuning leaves the uncovered video seekable, so the change can be checked against other lines
  // (mpvRx 0a53cf61). A tap still closes the panel unless the preference allows gestures in panels.
  val subtitlePanelShown = panelShown == Panels.SubtitleDelay || panelShown == Panels.SubtitleSettings
  val seekBesidePanel = allowGesturesInPanels || (subtitlePanelShown && !externalPanelShown)
  val paused by PlaybackSession.propBoolean["pause"].collectAsState()
  val duration by PlaybackSession.propInt["duration"].collectAsState()
  val position by PlaybackSession.propInt["time-pos"].collectAsState()
  val playbackSpeed by PlaybackSession.propFloat["speed"].collectAsState()
  val controlsShown by viewModel.controlsShown.collectAsState()
  val areControlsLocked by viewModel.areControlsLocked.collectAsState()
  val seekState by viewModel.seekState.collectAsState()
  val seekAmount = seekState.amount
  val useSingleTapForLeft by gesturePreferences.useSingleTapForLeft.collectAsState()
  val useSingleTapForCenter by gesturePreferences.useSingleTapForCenter.collectAsState()
  val useSingleTapForRight by gesturePreferences.useSingleTapForRight.collectAsState()
  val doubleTapSeekAreaWidth by gesturePreferences.doubleTapSeekAreaWidth.collectAsState()
  val centerVerticalSubtitlePositionGesture by gesturePreferences.centerVerticalSubtitlePositionGesture.collectAsState()
  val enableCenterSwipeUpGesture by gesturePreferences.enableCenterSwipeUpGesture.collectAsState()
  val pinchToZoomSubtitles by gesturePreferences.pinchToZoomSubtitles.collectAsState()
  val twoFingerSpeedSwipe by gesturePreferences.twoFingerSpeedSwipe.collectAsState()
  var speedSwipeFeedbackJob by remember(viewModel) { mutableStateOf<Job?>(null) }
  var ownedSpeedSwipeUpdate by remember(viewModel) { mutableStateOf<PlayerUpdates.DynamicSpeedControl?>(null) }
  var speedSwipeHandlerDisposed by remember(viewModel) { mutableStateOf(false) }
  fun showSpeedSwipeFeedback(speed: Float): PlayerUpdates.DynamicSpeedControl? {
    if (speedSwipeHandlerDisposed) return null
    val update = PlayerUpdates.DynamicSpeedControl(speed)
    ownedSpeedSwipeUpdate = update
    viewModel.playerUpdate.update { update }
    return update
  }
  DisposableEffect(viewModel) {
    onDispose {
      speedSwipeHandlerDisposed = true
      speedSwipeFeedbackJob?.cancel()
      viewModel.playerUpdate.update { clearOwnedSpeedSwipeUpdate(it, ownedSpeedSwipeUpdate) }
      ownedSpeedSwipeUpdate = null
    }
  }
  val swipeSubtitlesToSeekDialog by gesturePreferences.swipeSubtitlesToSeekDialog.collectAsState()
  val waitForDoubleTapEverywhere by gesturePreferences.waitForDoubleTapEverywhere.collectAsState()
  val leftDoubleTapAction by gesturePreferences.leftSingleActionGesture.collectAsState()
  val centerDoubleTapAction by gesturePreferences.centerSingleActionGesture.collectAsState()
  val rightDoubleTapAction by gesturePreferences.rightSingleActionGesture.collectAsState()
  val gestureArbitrationPolicy =
    remember(
      leftDoubleTapAction,
      centerDoubleTapAction,
      rightDoubleTapAction,
      useSingleTapForLeft,
      useSingleTapForRight,
    ) {
      GestureArbitrationPolicy(
        leftGesture = leftDoubleTapAction,
        centerGesture = centerDoubleTapAction,
        rightGesture = rightDoubleTapAction,
        immediateLeftSingleTap = useSingleTapForLeft,
        immediateRightSingleTap = useSingleTapForRight,
      )
    }
  val isSwipeSubtitlesInverted by gesturePreferences.swipeSubtitlesInvertDirection.collectAsState()
  var isDoubleTapSeeking by remember { mutableStateOf(false) }
  var lastSeekRegion by remember { mutableStateOf<String?>(null) }
  var lastSeekTime by remember { mutableStateOf<Long?>(null) }
  LaunchedEffect(seekAmount) {
    delay(800)
    isDoubleTapSeeking = false
    lastSeekRegion = null
    lastSeekTime = null
    viewModel.updateSeekAmount(0)
    viewModel.updateSeekText(null)
    delay(100)
    viewModel.hideSeekBar()
  }
  val multipleSpeedGesture by playerPreferences.holdForMultipleSpeed.collectAsState()
  val rememberHoldSpeed by playerPreferences.rememberHoldSpeed.collectAsState()
  val brightnessGesture by playerPreferences.brightnessGesture.collectAsState()
  val volumeGesture by playerPreferences.volumeGesture.collectAsState()
  val swapVolumeAndBrightness by playerPreferences.swapVolumeAndBrightness.collectAsState()
  val pinchToZoomGesture by playerPreferences.pinchToZoomGesture.collectAsState()
  val panAndZoomEnabled by playerPreferences.panAndZoomEnabled.collectAsState()
  val horizontalSwipeToSeek by playerPreferences.horizontalSwipeToSeek.collectAsState()
  val horizontalSwipeSensitivity by playerPreferences.horizontalSwipeSensitivity.collectAsState()
  var isLongPressing by remember { mutableStateOf(false) }
  var isDynamicSpeedControlActive by remember { mutableStateOf(false) }
  var dynamicSpeedStartX by remember { mutableStateOf(0f) }
  var dynamicSpeedStartValue by remember { mutableStateOf(2f) }
  var lastAppliedSpeed by remember { mutableStateOf(2f) }
  var hasSwipedEnough by remember { mutableStateOf(false) }
  var isSpeedLocked by remember { mutableStateOf(false) }
  var longPressTriggeredDuringTouch by remember { mutableStateOf(false) }
  var isVerticalGestureActive by remember { mutableStateOf(false) }
  var gestureOwner by remember { mutableStateOf<GestureOwner?>(null) }
  var gesturePointerId by remember { mutableStateOf<Long?>(null) }
  var gestureDownTimeMillis by remember { mutableStateOf<Long?>(null) }
  var gestureClaimedForPointer by remember { mutableStateOf(false) }
  var speedHoldPending by remember { mutableStateOf(false) }
  var suppressHorizontalSeekForPointer by remember { mutableStateOf(false) }

  fun beginGesture(
    pointerId: Long,
    downTimeMillis: Long,
  ) {
    if (gesturePointerId == pointerId && gestureDownTimeMillis == downTimeMillis) return
    gesturePointerId = pointerId
    gestureDownTimeMillis = downTimeMillis
    gestureOwner = null
    gestureClaimedForPointer = false
    speedHoldPending = false
    suppressHorizontalSeekForPointer = false
  }

  fun claimGesture(owner: GestureOwner): Boolean {
    if (gestureOwner != null && gestureOwner != owner) return false
    gestureOwner = owner
    gestureClaimedForPointer = true
    return true
  }

  fun releaseGesture(owner: GestureOwner) {
    if (gestureOwner == owner) gestureOwner = null
  }

  val currentVolumePercent by viewModel.currentVolumePercent.collectAsState()
  val currentMPVVolume by PlaybackSession.propInt["volume"].collectAsState()
  val currentBrightness by viewModel.currentBrightness.collectAsState()
  val volumeBoostingCap = audioPreferences.volumeBoostCap.get()
  val haptics = LocalHapticFeedback.current
  val coroutineScope = rememberCoroutineScope()
  val density = LocalDensity.current
  val topStatusBarInsetPx = WindowInsets.statusBars.getTop(density).toFloat()
  val bottomNavigationInsetPx = WindowInsets.navigationBars.getBottom(density).toFloat()
  val layoutDirection = LocalLayoutDirection.current
  val systemGestureLeftPx = WindowInsets.systemGestures.getLeft(density, layoutDirection).toFloat()
  val systemGestureRightPx = WindowInsets.systemGestures.getRight(density, layoutDirection).toFloat()
  // Only with gesture navigation: horizontal drags from these edges are the system back gesture.
  val minimumEdgeDeadZonePx = with(density) { TapClassifier.SideEdgeDeadZone.toPx() }
  val leftEdgeDeadZonePx = if (systemGestureLeftPx > 0f) max(systemGestureLeftPx, minimumEdgeDeadZonePx) else 0f
  val rightEdgeDeadZonePx = if (systemGestureRightPx > 0f) max(systemGestureRightPx, minimumEdgeDeadZonePx) else 0f
  // Gesture sensitivities below were tuned in pixels on a ~440 dpi phone; scale them so the same physical
  // drag does the same thing on every screen.
  val pixelScale = TapClassifier.SEEK_REFERENCE_DENSITY / density.density
  val topGestureDeadZonePx =
    remember(density, topStatusBarInsetPx) {
      max(
        topStatusBarInsetPx + with(density) { 12.dp.toPx() },
        with(density) { 44.dp.toPx() },
      )
    }
  val bottomGestureDeadZonePx =
    remember(density, bottomNavigationInsetPx) {
      max(
        bottomNavigationInsetPx + with(density) { 12.dp.toPx() },
        with(density) { 36.dp.toPx() },
      )
    }

  // Isolated double-tap state tracking
  var tapCount by remember { mutableStateOf(0) }
  var lastTapTime by remember { mutableStateOf(0L) }
  var lastTapPosition by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
  var lastTapRegion by remember { mutableStateOf<String?>(null) }
  var pendingSingleTapRegion by remember { mutableStateOf<String?>(null) }
  var pendingSingleTapPosition by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
  val doubleTapTimeout = TapClassifier.DOUBLE_TAP_TIMEOUT_MS
  val multiTapContinueWindow = TapClassifier.MULTI_TAP_CONTINUE_WINDOW_MS

  // Height of the tap area, so a center single-tap action can be kept to its middle band.
  var tapAreaHeightPx by remember { mutableStateOf(0f) }

  fun performSingleTap(
    region: String,
    y: Float? = null,
  ) {
    // With a panel up and gestures in panels off, any tap (center single-tap action included) only closes it.
    if (currentAnyPanelShown && !currentAllowGesturesInPanels) {
      if (viewModel.panelShown.value != Panels.None) viewModel.panelShown.update { Panels.None }
      if (currentExternalPanelShown) currentOnDismissExternalPanel()
      // The controls stay hidden behind it.
      if (!areControlsLocked) return
    }
    // The center single-tap action uses only the middle 30% of the height; taps above or below it toggle
    // the controls, so the controls stay reachable from the center (mpvRx cbaae405).
    val inCenterBand = y == null || tapAreaHeightPx <= 0f || TapClassifier.inCenterBand(y, tapAreaHeightPx)
    if (useSingleTapForCenter && region == "center" && inCenterBand) {
      viewModel.handleCenterSingleTap()
    } else {
      if (areControlsLocked) {
        viewModel.showControls()
      } else if (controlsShown) {
        viewModel.hideControls()
      } else {
        viewModel.showControls()
      }
    }
  }

  fun String.toTapRegion(): TapRegion =
    when (this) {
      "left" -> TapRegion.LEFT
      "right" -> TapRegion.RIGHT
      else -> TapRegion.CENTER
    }

  fun waitsForDoubleTap(region: String): Boolean =
    waitForDoubleTapEverywhere ||
      (!areControlsLocked && gestureArbitrationPolicy.waitsForDoubleTap(region.toTapRegion()))

  // Auto-reset tap count on timeout and execute single tap if no double tap detected
  LaunchedEffect(tapCount, longPressTriggeredDuringTouch) {
    if (tapCount == 1 && pendingSingleTapRegion != null) {
      delay(doubleTapTimeout)
      // Timeout occurred, execute single tap action only if not double-tap seeking and not triggered by long press
      if (tapCount == 1 && pendingSingleTapRegion != null && !isDoubleTapSeeking && !longPressTriggeredDuringTouch) {
        performSingleTap(pendingSingleTapRegion!!, pendingSingleTapPosition?.y)
        pendingSingleTapRegion = null
        pendingSingleTapPosition = null
      }
      tapCount = 0
      lastTapRegion = null
      if (!isDoubleTapSeeking) {
        viewModel.updateSeekAmount(0)
      }
    }
  }

  // Reset double-tap seek state when seeking stops
  LaunchedEffect(seekAmount) {
    if (seekAmount == 0) {
      delay(100)
      isDoubleTapSeeking = false
      lastSeekRegion = null
      lastSeekTime = null
    }
  }

  val surfaceDescription = stringResource(R.string.player_video_surface_description)
  val toggleControlsLabel =
    stringResource(if (controlsShown) R.string.player_hide_controls else R.string.player_show_controls)
  Box(
    modifier =
      modifier
        .fillMaxSize()
        // Touch exploration never reaches the pointer handlers below; give TalkBack a named action
        // that brings the controls back (or hides them) on the video itself.
        .semantics {
          contentDescription = surfaceDescription
          onClick(label = toggleControlsLabel) {
            if (controlsShown && !areControlsLocked) viewModel.hideControls() else viewModel.showControls()
            true
          }
        }.pointerInput(
          areControlsLocked,
          doubleTapSeekAreaWidth,
          gesturePreferences,
          isVerticalGestureActive,
          waitForDoubleTapEverywhere,
          leftDoubleTapAction,
          centerDoubleTapAction,
          rightDoubleTapAction,
          useSingleTapForLeft,
          useSingleTapForRight,
        ) {
          // Isolated double-tap detection that doesn't interfere with other gestures
          if (isVerticalGestureActive) return@pointerInput
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            beginGesture(down.id.value, down.uptimeMillis)
            val downPosition = down.position
            val downTime = System.currentTimeMillis()

            if (areControlsLocked) {
              currentOnLockedTouchSideChanged(downPosition.x < size.width / 2f)
            }

            // Calculate regions
            tapAreaHeightPx = size.height.toFloat()
            val seekAreaFraction = doubleTapSeekAreaWidth / 100f
            val leftBoundary = size.width * seekAreaFraction
            val rightBoundary = size.width * (1f - seekAreaFraction)
            val region =
              when {
                downPosition.x > rightBoundary -> "right"
                downPosition.x < leftBoundary -> "left"
                else -> "center"
              }

            val doubleTapSlopPx = TapClassifier.DoubleTapSlop.toPx()

            // Track for potential drag
            var isDrag = false
            var wasConsumedByTapGesture = false
            var wasOwnedByAnotherGesture = gestureOwner != null

            do {
              val event = awaitPointerEvent()
              val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
              if (gestureOwner != null) wasOwnedByAnotherGesture = true

              // Check if this is a drag (not a tap)
              val distance =
                sqrt(
                  (pointer.position.x - downPosition.x) * (pointer.position.x - downPosition.x) +
                    (pointer.position.y - downPosition.y) * (pointer.position.y - downPosition.y),
                )

              if (distance > viewConfiguration.touchSlop) {
                isDrag = true
                // Don't consume - let other pointer inputs handle drag gestures
              }

              if (!pointer.pressed) {
                // Pointer lifted - this is a tap if it wasn't a drag
                if (
                  !isDrag &&
                  !wasConsumedByTapGesture &&
                  !wasOwnedByAnotherGesture &&
                  !gestureClaimedForPointer
                ) {
                  // A tap while volume/brightness feedback is up only clears it and shows the controls (mpvRx 75f85d71).
                  if (viewModel.dismissAdjustmentOverlays()) {
                    tapCount = 0
                    isDoubleTapSeeking = false
                    lastSeekRegion = null
                    lastTapRegion = null
                    pendingSingleTapRegion = null
                    pendingSingleTapPosition = null
                    viewModel.showControls()
                    pointer.consume()
                    break
                  }
                  val timeSinceLastTap = downTime - lastTapTime
                  val positionChange =
                    sqrt(
                      (downPosition.x - lastTapPosition.x) * (downPosition.x - lastTapPosition.x) +
                        (downPosition.y - lastTapPosition.y) * (downPosition.y - lastTapPosition.y),
                    )

                  // Check if this is a continuation of multi-tap sequence
                  val isMultiTapContinuation =
                    lastTapRegion == region &&
                      timeSinceLastTap < multiTapContinueWindow &&
                      positionChange < doubleTapSlopPx &&
                      tapCount >= 2 &&
                      isDoubleTapSeeking

                  // Check if this is a valid double-tap
                  val isDoubleTap =
                    timeSinceLastTap < doubleTapTimeout &&
                      lastTapRegion == region &&
                      positionChange < doubleTapSlopPx &&
                      tapCount == 1

                  // A side set to single tap acts on the first tap, and keeps acting on each tap after it
                  // (mpvRx f1896790). Controls are then toggled from the center.
                  // With a panel up and gestures in panels off, the tap only closes the panel, as any tap does.
                  val singleTapActs =
                    gestureArbitrationPolicy.isImmediateSideSingleTap(region.toTapRegion()) &&
                      (!currentAnyPanelShown || currentAllowGesturesInPanels)
                  if ((isDoubleTap || singleTapActs) && !areControlsLocked) {
                    // Valid double-tap (or single-tap side) detected
                    if (!isDoubleTap) {
                      // A tap still waiting in another region gets its own action first.
                      pendingSingleTapRegion?.takeIf { it != region }?.let { performSingleTap(it, pendingSingleTapPosition?.y) }
                    }
                    // An immediate side action is not a double-tap sequence, so a center tap right after it counts.
                    tapCount = if (isDoubleTap) 2 else 0
                    lastTapTime = downTime
                    lastTapPosition = downPosition
                    pendingSingleTapRegion = null // Cancel pending single tap
                    pendingSingleTapPosition = null
                    wasConsumedByTapGesture = true
                    pointer.consume()

                    when (region) {
                      "right" -> {
                        val rightGesture = gesturePreferences.rightSingleActionGesture.get()
                        if (rightGesture == SingleActionGesture.Seek) {
                          isDoubleTapSeeking = true
                          lastSeekTime = System.currentTimeMillis()
                          if (lastSeekRegion != null && lastSeekRegion != "right") {
                            viewModel.updateSeekAmount(0)
                          }
                          lastSeekRegion = "right"
                        }
                        viewModel.handleRightDoubleTap()
                      }
                      "left" -> {
                        val leftGesture = gesturePreferences.leftSingleActionGesture.get()
                        if (leftGesture == SingleActionGesture.Seek) {
                          isDoubleTapSeeking = true
                          lastSeekTime = System.currentTimeMillis()
                          if (lastSeekRegion != null && lastSeekRegion != "left") {
                            viewModel.updateSeekAmount(0)
                          }
                          lastSeekRegion = "left"
                        }
                        viewModel.handleLeftDoubleTap()
                      }
                      "center" -> {
                        viewModel.handleCenterDoubleTap()
                      }
                    }
                    // An immediate side seek is not a double-tap sequence; leaving the flag set would
                    // swallow a center tap made while its feedback is still on screen.
                    if (!isDoubleTap) isDoubleTapSeeking = false
                  } else if (isMultiTapContinuation && isDoubleTapSeeking) {
                    // Continue multi-tap seeking
                    tapCount++
                    wasConsumedByTapGesture = true
                    pointer.consume()
                    lastSeekTime = System.currentTimeMillis()
                    lastTapTime = downTime
                    lastTapPosition = downPosition

                    when (region) {
                      "right" -> {
                        val rightGesture = gesturePreferences.rightSingleActionGesture.get()
                        if (rightGesture == SingleActionGesture.Seek) {
                          if (lastSeekRegion != null && lastSeekRegion != "right") {
                            viewModel.updateSeekAmount(0)
                          }
                          lastSeekRegion = "right"
                        }
                        viewModel.handleRightDoubleTap()
                      }
                      "left" -> {
                        val leftGesture = gesturePreferences.leftSingleActionGesture.get()
                        if (leftGesture == SingleActionGesture.Seek) {
                          if (lastSeekRegion != null && lastSeekRegion != "left") {
                            viewModel.updateSeekAmount(0)
                          }
                          lastSeekRegion = "left"
                        }
                        viewModel.handleLeftDoubleTap()
                      }
                      "center" -> {
                        viewModel.handleCenterDoubleTap()
                      }
                    }
                  } else if (!waitsForDoubleTap(region)) {
                    // Nothing happens on a double tap here, so there is nothing to wait for.
                    tapCount = 0
                    lastTapRegion = null
                    pendingSingleTapRegion = null
                    pendingSingleTapPosition = null
                    wasConsumedByTapGesture = true
                    pointer.consume()
                    if (!isDoubleTapSeeking) performSingleTap(region, downPosition.y)
                  } else if (tapCount == 0 || timeSinceLastTap >= doubleTapTimeout) {
                    // Single tap or timed out - start new tap sequence
                    tapCount = 1
                    lastTapTime = downTime
                    lastTapPosition = downPosition
                    lastTapRegion = region
                    pendingSingleTapRegion = region
                    pendingSingleTapPosition = downPosition
                    wasConsumedByTapGesture = true
                    pointer.consume()
                    // Don't execute single tap action yet - wait to see if second tap comes
                  }
                }
                break
              }
            } while (event.changes.any { it.pressed })
          }
        }.pointerInput(
          areControlsLocked,
          multipleSpeedGesture,
          brightnessGesture,
          volumeGesture,
          centerVerticalSubtitlePositionGesture,
          enableCenterSwipeUpGesture,
          externalPanelShown,
        ) {
          if (
            (
              !brightnessGesture &&
                !volumeGesture &&
                !centerVerticalSubtitlePositionGesture &&
                multipleSpeedGesture <= 0f
            ) ||
            areControlsLocked
          ) {
            return@pointerInput
          }

          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            beginGesture(down.id.value, down.uptimeMillis)
            val startPosition = down.position
            val isVerticalGestureDeadZone =
              startPosition.y <= topGestureDeadZonePx ||
                startPosition.y >= size.height - bottomGestureDeadZonePx
            val hasActiveSubtitle =
              getTrackSelectionId("sid") > 0 ||
                getTrackSelectionId("secondary-sid") > 0
            // Moving subtitles is an explicit mode: hold on the subtitle itself, not anywhere in the centre.
            val isCenterSubtitleTouch =
              centerVerticalSubtitlePositionGesture &&
                !isVerticalGestureDeadZone &&
                hasActiveSubtitle &&
                startPosition.x in (size.width / 3f)..(size.width * 2f / 3f) &&
                run {
                  val width = size.width.toFloat()
                  val height = size.height.toFloat()
                  val subPos = PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
                  val (lowerBound, upperBound) = getSubtitleHitboxBounds(width, height)
                  (getSubtitleScreenY(subPos, width, height) - startPosition.y) in lowerBound..upperBound
                }
            val touchSlop = viewConfiguration.touchSlop
            var latestPosition = startPosition
            speedHoldPending = paused == false && multipleSpeedGesture > 0f && !isCenterSubtitleTouch

            // Reset long press tracking at the start of each gesture
            longPressTriggeredDuringTouch = false

            // State for vertical gestures (volume/brightness)
            var startingY = 0f
            var mpvVolumeStartingY = 0f
            var prevDragY = 0f
            var originalVolumePercent = currentVolumePercent
            var originalMPVVolume = currentMPVVolume
            var originalBrightness = currentBrightness
            var lastVolumePercentValue = currentVolumePercent
            var lastMPVVolumeValue = currentMPVVolume ?: 100
            var lastBrightnessValue = currentBrightness
            var originalSubtitlePosition = PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
            var lastSubtitlePosition = PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
            val brightnessGestureSens = 0.001f * pixelScale
            // Match the anime4k gesture feel, but snap to whole-number volume steps.
            val volumeGestureSens = 0.1f * pixelScale
            val mpvVolumeGestureSens = 0.1f * pixelScale
            val subtitlePositionGestureSens = 0.08f * pixelScale

            // Original speed for long press
            var originalSpeed = playbackSpeed ?: 1f

            // Track long press separately
            var longPressTriggered = false
            var isSubtitleHoldActive = false
            // Honour a longer system "touch & hold delay" (accessibility), never shorter than before.
            val longPressDelay = max(500L, viewConfiguration.longPressTimeoutMillis)
            var longPressJob =
              coroutineScope.launch {
                delay(longPressDelay)
                if (!longPressTriggered) {
                  // Only trigger if the finger is still where it went down.
                  if (
                    TapClassifier.withinSlop(
                      latestPosition.x - startPosition.x,
                      latestPosition.y - startPosition.y,
                      touchSlop,
                    )
                  ) {
                    if (isCenterSubtitleTouch && claimGesture(GestureOwner.SUBTITLE_VERTICAL)) {
                      longPressTriggered = true
                      isSubtitleHoldActive = true
                      longPressTriggeredDuringTouch = true
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      originalSubtitlePosition = PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
                      lastSubtitlePosition = originalSubtitlePosition
                      viewModel.playerUpdate.update {
                        PlayerUpdates.ShowText(
                          context.getString(R.string.player_move_subtitles_hint),
                        )
                      }
                    } else if (
                      paused == false &&
                      multipleSpeedGesture > 0f &&
                      claimGesture(GestureOwner.SPEED)
                    ) {
                      speedHoldPending = false
                      longPressTriggered = true
                      isLongPressing = true
                      longPressTriggeredDuringTouch = true
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      originalSpeed = playbackSpeed ?: 1f
                      // Ramp speed up incrementally to avoid audio filter stutter
                      val startSpeed = originalSpeed
                      val targetSpeed = nearestHoldSpeedPreset(multipleSpeedGesture)
                      val steps = 5
                      val stepDelay = 16L // ~one frame per step
                      for (i in 1..steps) {
                        val t = i.toFloat() / steps
                        val intermediateSpeed = startSpeed + (targetSpeed - startSpeed) * t
                        PlaybackSession.setPropertyFloat("speed", intermediateSpeed)
                        if (i < steps) delay(stepDelay)
                      }

                      isDynamicSpeedControlActive = true
                      hasSwipedEnough = false
                      dynamicSpeedStartX = startPosition.x
                      dynamicSpeedStartValue = targetSpeed
                      lastAppliedSpeed = targetSpeed
                      viewModel.playerUpdate.update { PlayerUpdates.DynamicSpeedControl(targetSpeed) }
                    }
                  }
                }
              }

            var gestureType: String? = null

            do {
              val event = awaitPointerEvent()
              val pointerCount = event.changes.count { it.pressed }
              if (viewModel.isPlaylistSwipeActive.value) {
                speedHoldPending = false
                longPressJob.cancel()
                continue
              }

              if (pointerCount == 1) {
                event.changes.forEach { change ->
                  if (change.pressed) {
                    val currentPosition = change.position
                    if (change.id == down.id) latestPosition = currentPosition
                    val deltaX = currentPosition.x - startPosition.x
                    val deltaY = currentPosition.y - startPosition.y

                    // Determine gesture type based on initial drag direction
                    if (gestureType == null && (abs(deltaX) > touchSlop || abs(deltaY) > touchSlop)) {
                      val isHorizontalDrag = abs(deltaX) > abs(deltaY) * 1.5f
                      val isVerticalDrag = abs(deltaY) > abs(deltaX) * 1.5f

                      if (isSubtitleHoldActive) {
                        if (isVerticalDrag && !isVerticalGestureDeadZone) {
                          gestureType = "subtitle_vertical"
                        } else {
                          return@forEach
                        }
                      } else {
                        if (
                          speedHoldPending &&
                          isHorizontalDrag &&
                          change.uptimeMillis - down.uptimeMillis >= SPEED_HOLD_INTENT_THRESHOLD_MS
                        ) {
                          suppressHorizontalSeekForPointer = true
                        }
                        speedHoldPending = false
                        val isCenterTouch =
                          enableCenterSwipeUpGesture &&
                            TapClassifier.isInPlaylistSwipeArea(startPosition.x, startPosition.y, size.width.toFloat(), size.height.toFloat())
                        if (
                          isLongPressing &&
                            isDynamicSpeedControlActive &&
                            gestureOwner == GestureOwner.SPEED &&
                            (abs(deltaX) > touchSlop / 2f || abs(deltaY) > touchSlop / 2f)
                        ) {
                          longPressJob.cancel()
                          gestureType = "speed_control"
                        } else if (isCenterTouch && isVerticalDrag) {
                          // Modifier.playlistSwipeUp on the controls' root owns vertical drags here.
                          longPressJob.cancel()
                          return@forEach
                        } else {
                          if (isCenterSubtitleTouch && isVerticalDrag) {
                            longPressJob.cancel()
                            return@forEach
                          }

                          // Cancel long press if drag started
                          longPressJob.cancel()

                          // Check if we're in long press mode with dynamic speed control
                          if (
                            isLongPressing &&
                            isDynamicSpeedControlActive &&
                            gestureOwner == GestureOwner.SPEED &&
                            abs(deltaX) > touchSlop / 2f
                          ) {
                            gestureType = "speed_control"
                          } else {
                            gestureType =
                              if (isHorizontalDrag) {
                                "horizontal"
                              } else if (
                                isVerticalDrag &&
                                !isVerticalGestureDeadZone &&
                                claimGesture(GestureOwner.VERTICAL)
                              ) {
                                "vertical"
                              } else {
                                null
                              }
                          }
                        }
                      }

                      // Initialize gesture-specific state
                      when (gestureType) {
                        "speed_control" -> {
                          dynamicSpeedStartX = currentPosition.x
                          dynamicSpeedStartValue = PlaybackSession.getPropertyFloat("speed") ?: multipleSpeedGesture
                        }
                        "vertical" -> {
                          if ((brightnessGesture || volumeGesture) && !isLongPressing) {
                            isVerticalGestureActive = true
                            startingY = 0f
                            mpvVolumeStartingY = 0f
                            originalVolumePercent = currentVolumePercent
                            originalMPVVolume = currentMPVVolume
                            originalBrightness = currentBrightness
                            lastVolumePercentValue = currentVolumePercent
                            lastMPVVolumeValue = currentMPVVolume ?: 100
                            lastBrightnessValue = currentBrightness
                            originalSubtitlePosition =
                              PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
                            lastSubtitlePosition = PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
                          }
                        }
                        "subtitle_vertical" -> {
                          isVerticalGestureActive = true
                          startingY = 0f
                          originalSubtitlePosition =
                            PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
                          lastSubtitlePosition = originalSubtitlePosition
                        }
                      }
                    }

                    // Handle the appropriate gesture
                    when (gestureType) {
                      "speed_control" -> {
                        if (isLongPressing && isDynamicSpeedControlActive && paused == false) {
                          change.consume()

                          val speedPresets = holdSpeedPresets
                          val screenWidth = size.width.toFloat()

                          val deltaX = currentPosition.x - dynamicSpeedStartX
                          val deltaY = currentPosition.y - startPosition.y
                          val swipeDetectionThreshold = 10.dp.toPx()
                          val speedLockThreshold = 60.dp.toPx()

                          if (deltaY < -speedLockThreshold && !isSpeedLocked) {
                            isSpeedLocked = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.playerUpdate.update {
                              PlayerUpdates.ShowText(context.getString(R.string.player_speed_gesture_locked))
                            }
                          } else if (deltaY > speedLockThreshold && isSpeedLocked) {
                            isSpeedLocked = false
                            isDynamicSpeedControlActive = false
                            originalSpeed = playerPreferences.defaultSpeed.get()
                            PlaybackSession.setPropertyFloat("speed", originalSpeed)
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.playerUpdate.update {
                              PlayerUpdates.ShowText(context.getString(R.string.player_speed_gesture_restored))
                            }
                            return@forEach
                          }

                          if (!hasSwipedEnough && abs(deltaX) >= swipeDetectionThreshold) {
                            hasSwipedEnough = true
                            viewModel.playerUpdate.update { PlayerUpdates.DynamicSpeedControl(lastAppliedSpeed) }
                          }

                          if (hasSwipedEnough) {
                            val presetsRange = speedPresets.size - 1
                            val indexDelta = (deltaX / screenWidth) * presetsRange * 3.5f

                            val startIndex =
                              speedPresets
                                .indexOfFirst {
                                  abs(it - dynamicSpeedStartValue) < 0.01f
                                }.takeIf { it >= 0 } ?: speedPresets
                                .indexOfFirst {
                                  it >= dynamicSpeedStartValue
                                }.takeIf { it >= 0 } ?: speedPresets.lastIndex

                            val newIndex = (startIndex + indexDelta.toInt()).coerceIn(0, speedPresets.size - 1)
                            val newSpeed = speedPresets[newIndex]

                            if (abs(lastAppliedSpeed - newSpeed) > 0.01f) {
                              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                              lastAppliedSpeed = newSpeed
                              PlaybackSession.setPropertyFloat("speed", newSpeed)
                              viewModel.playerUpdate.update { PlayerUpdates.DynamicSpeedControl(newSpeed) }
                            }
                          }
                        }
                      }
                      "subtitle_vertical" -> {
                        if (isSubtitleHoldActive) {
                          if (startingY == 0f) startingY = currentPosition.y
                          val newSubtitlePosition =
                            (
                              originalSubtitlePosition -
                                ((startingY - currentPosition.y) * subtitlePositionGestureSens).toInt()
                            ).coerceIn(0, 150)

                          if (newSubtitlePosition != lastSubtitlePosition) {
                            viewModel.changeSubtitlePositionTo(newSubtitlePosition)
                            lastSubtitlePosition = newSubtitlePosition
                          }

                          change.consume()
                        }
                      }
                      "vertical" -> {
                        if ((brightnessGesture || volumeGesture) && !isLongPressing) {
                          val amount = currentPosition.y - startPosition.y

                          val changeVolume: () -> Unit = {
                            val isIncreasingVolumeBoost: (Float) -> Boolean = {
                              volumeBoostingCap > 0 &&
                                currentVolumePercent == 100 &&
                                (currentMPVVolume ?: 100) - 100 < volumeBoostingCap &&
                                amount < 0
                            }
                            val isDecreasingVolumeBoost: (Float) -> Boolean = {
                              volumeBoostingCap > 0 &&
                                currentVolumePercent == 100 &&
                                (currentMPVVolume ?: 100) - 100 in 1..volumeBoostingCap &&
                                amount > 0
                            }

                            if (isIncreasingVolumeBoost(amount) || isDecreasingVolumeBoost(amount)) {
                              if (mpvVolumeStartingY == 0f) {
                                startingY = 0f
                                originalVolumePercent = currentVolumePercent
                                mpvVolumeStartingY = currentPosition.y
                              }
                              val newMPVVolume =
                                calculateNewVerticalGestureValue(
                                  originalMPVVolume ?: 100,
                                  mpvVolumeStartingY,
                                  currentPosition.y,
                                  mpvVolumeGestureSens,
                                ).coerceIn(100..volumeBoostingCap + 100)

                              if (newMPVVolume != lastMPVVolumeValue) {
                                // One tick on arriving at the boost cap: the drag keeps going but the value can't.
                                if (newMPVVolume == volumeBoostingCap + 100) {
                                  haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                                viewModel.changeMPVVolumeTo(newMPVVolume)
                                lastMPVVolumeValue = newMPVVolume
                              }
                            } else {
                              if (startingY == 0f) {
                                mpvVolumeStartingY = 0f
                                originalMPVVolume = currentMPVVolume
                                startingY = currentPosition.y
                              }
                              val newVolumePercent =
                                calculateNewVerticalGestureValue(
                                  originalVolumePercent,
                                  startingY,
                                  currentPosition.y,
                                  volumeGestureSens,
                                ).coerceIn(0, 100)

                              if (newVolumePercent != lastVolumePercentValue) {
                                // One tick on arriving at mute or full volume, the limits a finger can't see.
                                if (newVolumePercent == 0 || newVolumePercent == 100) {
                                  haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                                viewModel.changeVolumePercentTo(newVolumePercent)
                                lastVolumePercentValue = newVolumePercent
                              }
                            }

                            viewModel.displayVolumeSlider()
                          }
                          val changeBrightness: () -> Unit = {
                            if (startingY == 0f) startingY = currentPosition.y
                            val newBrightness =
                              calculateNewVerticalGestureValue(
                                originalBrightness,
                                startingY,
                                currentPosition.y,
                                brightnessGestureSens,
                              )

                            if (abs(newBrightness - lastBrightnessValue) > 0.001f) {
                              viewModel.changeBrightnessTo(newBrightness)
                              lastBrightnessValue = newBrightness
                            }

                            viewModel.displayBrightnessSlider()
                          }
                          when {
                            volumeGesture && brightnessGesture -> {
                              if (swapVolumeAndBrightness) {
                                if (currentPosition.x > size.width / 2) changeBrightness() else changeVolume()
                              } else {
                                if (currentPosition.x < size.width / 2) changeBrightness() else changeVolume()
                              }
                            }
                            brightnessGesture -> changeBrightness()
                            volumeGesture -> changeVolume()
                            else -> {}
                          }

                          change.consume()
                        }
                      }
                    }
                  }
                }
              } else if (pointerCount > 1) {
                // Multi-finger gesture detected
                speedHoldPending = false
                longPressJob.cancel()
                if (gestureType != null) {
                  when (gestureType) {
                    "vertical",
                    "subtitle_vertical",
                    -> {
                      if (brightnessGesture || volumeGesture || isSubtitleHoldActive) {
                        isVerticalGestureActive = false
                        startingY = 0f
                        lastVolumePercentValue = currentVolumePercent
                        lastMPVVolumeValue = currentMPVVolume ?: 100
                        lastBrightnessValue = currentBrightness
                      }
                    }
                  }
                  gestureType = null
                }
                when (gestureOwner) {
                  GestureOwner.SPEED,
                  GestureOwner.VERTICAL,
                  GestureOwner.SUBTITLE_VERTICAL,
                  -> gestureOwner = null
                  else -> Unit
                }
                break
              }
            } while (event.changes.any { it.pressed })

            // Handle gesture end
            speedHoldPending = false
            longPressJob.cancel()

            if (isLongPressing) {
              isLongPressing = false
              isDynamicSpeedControlActive = false
              hasSwipedEnough = false
              if (rememberHoldSpeed) {
                // Remember the speed reached during this hold so the next long-press
                // starts from there instead of always resetting to the configured value.
                playerPreferences.holdForMultipleSpeed.set(lastAppliedSpeed)
              }
              if (!isSpeedLocked) {
                // Ramp speed back down incrementally to avoid audio filter stutter
                val currentSpeed = PlaybackSession.getPropertyFloat("speed") ?: multipleSpeedGesture
                val targetSpeed = originalSpeed
                val steps = 5
                val stepDelay = 16L
                coroutineScope.launch {
                  for (i in 1..steps) {
                    val t = i.toFloat() / steps
                    val intermediateSpeed = currentSpeed + (targetSpeed - currentSpeed) * t
                    PlaybackSession.setPropertyFloat("speed", intermediateSpeed)
                    if (i < steps) delay(stepDelay)
                  }
                }
              }
              viewModel.playerUpdate.update { PlayerUpdates.None }
            }

            if (isSubtitleHoldActive) {
              isSubtitleHoldActive = false
              viewModel.playerUpdate.update { PlayerUpdates.None }
            }

            when (gestureType) {
              "vertical",
              "subtitle_vertical",
              -> {
                if (brightnessGesture || volumeGesture || isVerticalGestureActive) {
                  isVerticalGestureActive = false
                  startingY = 0f
                  lastVolumePercentValue = currentVolumePercent
                  lastMPVVolumeValue = currentMPVVolume ?: 100
                  lastBrightnessValue = currentBrightness
                }
              }
            }

            when (gestureOwner) {
              GestureOwner.SPEED,
              GestureOwner.VERTICAL,
              GestureOwner.SUBTITLE_VERTICAL,
              -> gestureOwner = null
              else -> Unit
            }
          }
        }.pointerInput(
          pinchToZoomGesture,
          pinchToZoomSubtitles,
          panAndZoomEnabled,
          areControlsLocked,
          isVerticalGestureActive,
          twoFingerSpeedSwipe,
        ) {
          if ((!pinchToZoomGesture && !pinchToZoomSubtitles && !panAndZoomEnabled && !twoFingerSpeedSwipe) ||
            areControlsLocked ||
            isVerticalGestureActive
          ) {
            return@pointerInput
          }

          awaitEachGesture {
            var zoom = 0f
            var gestureStarted = false
            var prevDist = 0f
            var prevMidX = 0f
            var prevMidY = 0f
            var startDist = 0f
            var startMidX = 0f
            var startMidY = 0f
            var speedSwipeRuledOut = true
            var speedSwipeMode = false
            var swipedSpeed = 1f
            var swipeStartSpeed = 1f
            var swipeFirstStep = 0
            var swipeExtraSteps = 0
            var swipeAnchorY = 0f

            var isSubZoomMode = false
            var initialSubScale = 1.0f
            var initialDist = 1.0f
            var lastCalculatedSubScale = 1.0f

            var currentPanX = 0f
            var currentPanY = 0f
            var sw = 0f
            var sh = 0f

            val down = awaitFirstDown(requireUnconsumed = false)
            beginGesture(down.id.value, down.uptimeMillis)

            try {
              do {
              val event = awaitPointerEvent()
              val pressed = event.changes.filter { it.pressed }

              if (pressed.size == 2) {
                if (!claimGesture(GestureOwner.PINCH)) continue
                val p1 = pressed[0].position
                val p2 = pressed[1].position
                val dx = p2.x - p1.x
                val dy = p2.y - p1.y
                val dist = sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                val midX = (p1.x + p2.x) / 2f
                val midY = (p1.y + p2.y) / 2f

                if (prevDist == 0f) {
                  // First frame — capture baseline
                  prevDist = dist
                  prevMidX = midX
                  prevMidY = midY

                  sw = size.width.toFloat()
                  sh = size.height.toFloat()

                  currentPanX = viewModel.videoPanX.value
                  currentPanY = viewModel.videoPanY.value

                  val hasActiveSub = getTrackSelectionId("sid") > 0 || getTrackSelectionId("secondary-sid") > 0
                  val subPos = PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
                  val subtitleScreenY = getSubtitleScreenY(subPos, sw, sh)
                  val isCenterPinchX = midX in (sw * 0.2f)..(sw * 0.8f)
                  val (lowerBound, upperBound) = getSubtitleHitboxBounds(sw, sh)
                  val isSubtitlePinch = isCenterPinchX && (subtitleScreenY - midY) in lowerBound..upperBound

                  if (pinchToZoomSubtitles && hasActiveSub && isSubtitlePinch) {
                    isSubZoomMode = true
                    initialSubScale = PlaybackSession.getPropertyFloat("sub-scale") ?: subtitlesPreferences.subScale.get()
                    initialDist = dist
                    lastCalculatedSubScale = initialSubScale
                  } else if (pinchToZoomGesture || panAndZoomEnabled) {
                    isSubZoomMode = false
                    zoom = viewModel.videoZoom.value
                  } else {
                    isSubZoomMode = false
                  }
                  startDist = dist
                  startMidX = midX
                  startMidY = midY
                  // Pinch and pan wait until this cannot be a speed swipe; zoomed-in video keeps two-finger panning.
                  speedSwipeRuledOut =
                    !twoFingerSpeedSwipe ||
                      isSubZoomMode ||
                      MpvConfigOverridePolicy.isOwnedByMpvConf("speed") ||
                      (panAndZoomEnabled && viewModel.videoZoom.value > 0f)
                } else {
                  if (!speedSwipeRuledOut && !speedSwipeMode) {
                    val travelX = midX - startMidX
                    val travelY = midY - startMidY
                    val spread = abs(dist - startDist)
                    if ((spread > 12.dp.toPx() && spread >= abs(travelY) / 2f) ||
                      (abs(travelX) > 24.dp.toPx() && abs(travelX) > abs(travelY))
                    ) {
                      speedSwipeRuledOut = true
                    } else if (abs(travelY) > 40.dp.toPx() && spread < abs(travelY) / 2f) {
                      speedSwipeMode = true
                      speedSwipeFeedbackJob?.cancel()
                      swipeStartSpeed = PlaybackSession.getPropertyFloat("speed") ?: 1f
                      swipeFirstStep = if (travelY < 0f) 1 else -1
                      swipeExtraSteps = 0
                      swipeAnchorY = midY
                      swipedSpeed = swipeSpeedAfter(swipeStartSpeed, swipeFirstStep)
                      if (abs(swipedSpeed - swipeStartSpeed) > 0.001f) {
                        PlaybackSession.setPropertyFloat("speed", swipedSpeed)
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                      } else {
                        // Already at 0.5x or 4x: a step that changed nothing must not count when reversing.
                        swipeFirstStep = 0
                      }
                      showSpeedSwipeFeedback(swipedSpeed)
                    }
                  } else if (speedSwipeMode) {
                    val stepPx = SWIPE_SPEED_STEP_DISTANCE.toPx()
                    val travelledSteps = (swipeAnchorY - midY) / stepPx
                    // The extra 0.2 step of travel keeps a finger resting on a boundary from flickering.
                    if (abs(travelledSteps - swipeExtraSteps) > 0.7f) {
                      val nextExtraSteps = travelledSteps.roundToInt()
                      val nextSpeed = swipeSpeedAfter(swipeStartSpeed, swipeFirstStep + nextExtraSteps)
                      if (abs(nextSpeed - swipedSpeed) > 0.001f) {
                        swipeExtraSteps = nextExtraSteps
                        swipedSpeed = nextSpeed
                        PlaybackSession.setPropertyFloat("speed", nextSpeed)
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showSpeedSwipeFeedback(nextSpeed)
                      } else {
                        // Pinned at 0.5x or 4x: move the anchor with the fingers so reversing responds at once.
                        swipeAnchorY = midY + swipeExtraSteps * stepPx
                      }
                    }
                  }
                  if (!speedSwipeRuledOut) {
                    pressed.forEach { it.consume() }
                    continue
                  }

                  if (isSubZoomMode) {
                    if (!gestureStarted && abs(dist - initialDist) > 5f) {
                      gestureStarted = true
                    }

                    if (gestureStarted && initialDist > 0f) {
                      val currentSubScale = (initialSubScale * (dist / initialDist)).coerceIn(0.1f, 5.0f)
                      lastCalculatedSubScale = currentSubScale
                      PlaybackSession.setPropertyFloat("sub-scale", currentSubScale)
                      viewModel.playerUpdate.update { PlayerUpdates.SubtitleZoom(currentSubScale) }
                    }
                  } else if (pinchToZoomGesture || panAndZoomEnabled) {
                    // Activate on significant pinch movement OR mid movement (pan)
                    val distDelta = abs(dist - prevDist)
                    val midDeltaX = abs(midX - prevMidX)
                    val midDeltaY = abs(midY - prevMidY)

                    if (!gestureStarted && (distDelta > 5f || (panAndZoomEnabled && (midDeltaX > 3f || midDeltaY > 3f)))) {
                      gestureStarted = true
                      if (pinchToZoomGesture && distDelta > 5f) {
                        viewModel.playerUpdate.update { PlayerUpdates.VideoZoom }
                      }
                    }

                    if (gestureStarted) {
                      if (pinchToZoomGesture && prevDist > 0f && distDelta > 0.5f) {
                        // Per-frame zoom: ratio of current distance to previous distance
                        val zoomRatio = dist / prevDist
                        val zoomDelta = ln(zoomRatio.toDouble()).toFloat() * 1.2f
                        zoom = (zoom + zoomDelta).coerceIn(-1f, 3f)
                        viewModel.setVideoZoom(zoom)
                      }

                      // Simultaneous pan while pinching or moving two fingers
                      if (panAndZoomEnabled && sw > 0f && sh > 0f) {
                        val currentZoom = viewModel.videoZoom.value
                        val scale = 2f.pow(currentZoom)
                        val extraWidth = (scale - 1f) * sw
                        val extraHeight = (scale - 1f) * sh
                        val maxX = (extraWidth / 2f).coerceAtLeast(0f)
                        val maxY = (extraHeight / 2f).coerceAtLeast(0f)

                        val panDx = midX - prevMidX
                        val panDy = midY - prevMidY
                        currentPanX = (currentPanX + panDx).coerceIn(-maxX, maxX)
                        currentPanY = (currentPanY + panDy).coerceIn(-maxY, maxY)
                        viewModel.setVideoPan(currentPanX, currentPanY)
                      }
                    }
                  }

                  prevDist = dist
                  prevMidX = midX
                  prevMidY = midY
                }

                pressed.forEach { it.consume() }
              } else if (pressed.size < 2 && prevDist != 0f) {
                break
              }
            } while (event.changes.any { it.pressed })
            } finally {
              if (isSubZoomMode && gestureStarted) {
                subtitlesPreferences.subScale.set(lastCalculatedSubScale)
              }

              releaseGesture(GestureOwner.PINCH)
              if (speedSwipeMode) {
                // Keep the final speed on screen for a moment, unless something else has replaced it.
                speedSwipeFeedbackJob?.cancel()
                val shownSpeed = showSpeedSwipeFeedback(swipedSpeed)
                speedSwipeFeedbackJob =
                  shownSpeed?.let { feedback ->
                    coroutineScope.launch {
                      delay(SWIPE_SPEED_FEEDBACK_MS)
                      viewModel.playerUpdate.update { clearOwnedSpeedSwipeUpdate(it, feedback) }
                      if (ownedSpeedSwipeUpdate === feedback) ownedSpeedSwipeUpdate = null
                    }
                  }
              } else {
                viewModel.playerUpdate.update { PlayerUpdates.None }
              }
            }
          }
        }.pointerInput(
          horizontalSwipeToSeek,
          areControlsLocked,
          gesturePreferences,
          isVerticalGestureActive,
          swipeSubtitlesToSeekDialog,
          isSwipeSubtitlesInverted,
          anyPanelShown,
          seekBesidePanel,
          leftEdgeDeadZonePx,
          rightEdgeDeadZonePx,
        ) {
          if ((!horizontalSwipeToSeek && !swipeSubtitlesToSeekDialog) ||
            areControlsLocked ||
            isVerticalGestureActive
          ) {
            return@pointerInput
          }

          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            beginGesture(down.id.value, down.uptimeMillis)
            val startPosition = down.position
            val startTime = System.currentTimeMillis()

            val hasActiveSubtitle = getTrackSelectionId("sid") > 0 || getTrackSelectionId("secondary-sid") > 0
            val subPos = PlaybackSession.getPropertyInt("sub-pos") ?: subtitlesPreferences.subPos.get()
            val subtitleScreenY = getSubtitleScreenY(subPos, size.width.toFloat(), size.height.toFloat())

            val isCenterTouchX = startPosition.x in (size.width * 0.2f)..(size.width * 0.8f)
            val (lowerBound, upperBound) = getSubtitleHitboxBounds(size.width.toFloat(), size.height.toFloat())
            val isSubtitleTouchY = (subtitleScreenY - startPosition.y) in lowerBound..upperBound

            val isSubtitleTouch = swipeSubtitlesToSeekDialog && hasActiveSubtitle && isCenterTouchX && isSubtitleTouchY

            var gestureType: String? = null
            var hasStartedSeeking = false
            var initialVideoPosition = 0f
            var pendingSeekPosition: Float? = null
            // Finger travel already spent crossing the activation slop. Measuring the seek from here
            // keeps the preview at +0:00 when seeking engages instead of jumping by the slop distance.
            var seekActivationDeltaX = 0f
            // Stored as seconds per reference pixel; scaled so a drag covers the same media time everywhere.
            val seekSensitivity = TapClassifier.seekSecondsPerPixel(horizontalSwipeSensitivity, density.density)
            val startsInEdgeDeadZone =
              TapClassifier.isInSideEdgeDeadZone(
                startPosition.x,
                size.width.toFloat(),
                leftEdgeDeadZonePx,
                rightEdgeDeadZonePx,
              )
            val touchSlop = viewConfiguration.touchSlop

            do {
              val event = awaitPointerEvent()
              val pointerCount = event.changes.count { it.pressed }

              if (pointerCount == 1) {
                event.changes.forEach { change ->
                  if (change.pressed) {
                    val currentPosition = change.position
                    val deltaX = currentPosition.x - startPosition.x
                    val deltaY = currentPosition.y - startPosition.y
                    val timeSinceStart = System.currentTimeMillis() - startTime

                    if (
                      gestureType == null &&
                      isSubtitleTouch &&
                      abs(deltaX) > touchSlop * 2f &&
                      abs(deltaX) > abs(deltaY) * 2f &&
                      claimGesture(GestureOwner.SUBTITLE_SEEK)
                    ) {
                      gestureType = "subtitle_dialog_seek"
                      hasStartedSeeking = true
                      val isForward = if (isSwipeSubtitlesInverted) deltaX < 0 else deltaX > 0
                      val direction = if (isForward) "1" else "-1"
                      PlaybackSession.command("sub-seek", direction)
                      haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                      viewModel.playerUpdate.update {
                        PlayerUpdates.ShowText(
                          context.getString(
                            if (isForward) R.string.player_next_dialog else R.string.player_previous_dialog,
                          ),
                        )
                      }
                      change.consume()
                    }

                    if (gestureType == "subtitle_dialog_seek") {
                      change.consume()
                    }

                    // Only activate if this is clearly a horizontal gesture
                    // and not conflicting with other gestures
                    if (gestureType == null &&
                      gestureOwner == null &&
                      !speedHoldPending &&
                      !suppressHorizontalSeekForPointer &&
                      !viewModel.isPlaylistSwipeActive.value &&
                      horizontalSwipeToSeek &&
                      !isSubtitleTouch &&
                      !startsInEdgeDeadZone &&
                      abs(deltaX) > touchSlop * 1.5f &&
                      abs(deltaX) > abs(deltaY) * 2f &&
                      // Must be strongly horizontal
                      timeSinceStart > 100L &&
                      // Avoid conflicts with double-tap
                      !isLongPressing &&
                      // Don't conflict with long press
                      !isDynamicSpeedControlActive &&
                      // Don't conflict with speed control
                      (!anyPanelShown || seekBesidePanel) &&
                      // Without a duration (a live stream) the target would clamp to 0 (mpvRx 00ef73c7).
                      (duration ?: 0) > 0
                    ) { // Only when no panels are shown
                      if (claimGesture(GestureOwner.HORIZONTAL_SEEK)) {
                        gestureType = "horizontal_seek"
                        hasStartedSeeking = true
                        initialVideoPosition = position?.toFloat() ?: 0f
                        pendingSeekPosition = initialVideoPosition
                        seekActivationDeltaX = deltaX

                        // Show seekbar and start seeking mode (same as seekbar scrubbing)
                        viewModel.showSeekBar()
                        change.consume()
                      }
                    }

                    if (gestureType == "horizontal_seek" && hasStartedSeeking) {
                      // Calculate seek amount based on horizontal movement
                      val seekAmount = (deltaX - seekActivationDeltaX) * seekSensitivity
                      val targetPosition = (initialVideoPosition + seekAmount).coerceAtLeast(0f)
                      val maxDuration = duration?.toFloat() ?: 0f
                      val clampedPosition = targetPosition.coerceAtMost(maxDuration)
                      pendingSeekPosition = clampedPosition
                      viewModel.seekPreviewTo(clampedPosition)

                      // Format and display time position updates
                      val currentPos = clampedPosition.toInt()
                      val seekDelta = (clampedPosition - initialVideoPosition).toInt()

                      val currentTimeStr = formatSeekTime(currentPos)

                      // Format seek delta with +/- prefix
                      val deltaStr =
                        if (seekDelta >= 0) {
                          "+${formatSeekTime(seekDelta)}"
                        } else {
                          "-${formatSeekTime(-seekDelta)}"
                        }

                      // Use PlayerUpdates system like zoom updates
                      viewModel.playerUpdate.update {
                        PlayerUpdates.HorizontalSeek(currentTimeStr, deltaStr)
                      }

                      change.consume()
                    }
                  }
                }
              } else if (pointerCount > 1) {
                // Multi-finger detected, cancel horizontal seek
                if (hasStartedSeeking) {
                  hasStartedSeeking = false
                  // Clean up seeking state without showing controls
                  viewModel.playerUpdate.update { PlayerUpdates.None }
                  if (gestureType == "horizontal_seek") {
                    viewModel.hideSeekBar()
                  }
                }
                releaseGesture(GestureOwner.HORIZONTAL_SEEK)
                releaseGesture(GestureOwner.SUBTITLE_SEEK)
                break
              }
            } while (event.changes.any { it.pressed })

            // Apply the final seek when gesture ends
            if (hasStartedSeeking) {
              pendingSeekPosition?.let { viewModel.seekTo(it.toInt(), scrubReleased = true) }
              if (gestureType == "subtitle_dialog_seek") {
                coroutineScope.launch {
                  delay(300)
                  viewModel.playerUpdate.update { PlayerUpdates.None }
                }
              } else {
                // Clear the horizontal seek update and hide seekbar after a short delay
                coroutineScope.launch {
                  delay(300)
                  viewModel.playerUpdate.update { PlayerUpdates.None }
                  viewModel.hideSeekBar()
                }
              }
            }
            releaseGesture(GestureOwner.HORIZONTAL_SEEK)
            releaseGesture(GestureOwner.SUBTITLE_SEEK)
          }
        },
  )
}

/**
 * Swipe up in the lower center opens the queue. It sits on the controls' root, an ancestor of the buttons, the title
 * and the seekbar, so a swipe that starts on one of them works too (mpvRx 1a590cfd). Nothing is consumed until the drag
 * is clearly upward, so taps, sideways seeks and holds still reach the controls and the other gestures; a sheet or
 * panel on screen keeps its own drags.
 */
internal fun Modifier.playlistSwipeUp(
  viewModel: PlayerViewModel,
  enabled: Boolean,
  blocked: () -> Boolean,
): Modifier =
  if (!enabled) {
    this
  } else {
    pointerInput(viewModel) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (blocked() ||
          !TapClassifier.isInPlaylistSwipeArea(down.position.x, down.position.y, size.width.toFloat(), size.height.toFloat()) ||
          !viewModel.hasPlaylistSupport()
        ) {
          return@awaitEachGesture
        }
        val slop = viewConfiguration.touchSlop
        var started = false
        var moved = false
        try {
          do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } > 1) break
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            val drag = change.position - down.position
            if (!started) {
              // A hold that never left the slop belongs to the speed or subtitle hold.
              if (!change.pressed || blocked() ||
                (!moved && change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis)
              ) {
                break
              }
              moved = moved || drag.getDistance() > slop
              when (TapClassifier.playlistSwipeDirection(drag.x, drag.y, slop)) {
                -1 -> break
                0 -> continue
              }
              started = true
              viewModel.isPlaylistSwipeActive.value = true
              viewModel.sheetShown.update { Sheets.Playlist }
              viewModel.hideControls()
            }
            viewModel.playlistSwipeOffset.value = drag.y
            change.consume()
          } while (change.pressed)
        } finally {
          if (started) viewModel.isPlaylistSwipeActive.value = false
        }
      }
    }
  }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DoubleTapToSeekOvals(
  amount: Int,
  text: String?,
  showOvals: Boolean,
  showSeekIcon: Boolean,
  showSeekTime: Boolean,
  interactionSource: MutableInteractionSource,
  modifier: Modifier = Modifier,
) {
  val gesturePreferences = koinInject<GesturePreferences>()
  val doubleTapSeekAreaWidth by gesturePreferences.doubleTapSeekAreaWidth.collectAsState()
  val seekAreaFraction = doubleTapSeekAreaWidth / 100f
  val seekOverlayTextStyle =
    MaterialTheme.typography.headlineSmall.copy(
      fontSize = 22.sp,
      fontWeight = FontWeight.Bold,
      fontFeatureSettings = "tnum",
    )

  val alpha by animateFloatAsState(if (amount == 0) 0f else 0.2f, label = "double_tap_animation_alpha")

  // Scale animation for text
  var scaleTarget by remember { mutableStateOf(1f) }
  val scale by animateFloatAsState(
    targetValue = scaleTarget,
    animationSpec =
      spring(
        dampingRatio = AppMotion.Spatial.Expressive.dampingRatio,
        stiffness = AppMotion.Spatial.Expressive.stiffness,
      ),
    label = "text_scale",
  )

  LaunchedEffect(amount) {
    if (amount != 0) {
      scaleTarget = 1.2f
      delay(100)
      scaleTarget = 1f
    } else {
      scaleTarget = 1f
    }
  }

  Box(
    modifier = modifier.fillMaxSize(),
    contentAlignment = if (amount > 0) Alignment.CenterEnd else Alignment.CenterStart,
  ) {
    CompositionLocalProvider(
      LocalRippleConfiguration provides playerRippleConfiguration,
    ) {
      if (amount != 0) {
        Box(
          modifier =
            Modifier
              .fillMaxHeight()
              .fillMaxWidth(seekAreaFraction),
          contentAlignment = Alignment.Center,
        ) {
          if (showOvals) {
            Box(
              modifier =
                Modifier
                  .fillMaxSize()
                  .clip(if (amount > 0) RightSideOvalShape else LeftSideOvalShape)
                  .background(Color.White.copy(alpha))
                  .indication(interactionSource, ripple()),
            )
          }
          if (showSeekIcon || showSeekTime) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
            ) {
              if (amount < 0) {
                CombiningChevronsAnimation(isRight = false, trigger = amount)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                  text = String.format("%+3d", amount),
                  style = seekOverlayTextStyle,
                  textAlign = TextAlign.Center,
                  color = Color.White,
                  modifier = Modifier.scale(scale),
                )
              } else {
                Text(
                  text = String.format("%+3d", amount),
                  style = seekOverlayTextStyle,
                  textAlign = TextAlign.Center,
                  color = Color.White,
                  modifier = Modifier.scale(scale),
                )
                Spacer(modifier = Modifier.width(8.dp))
                CombiningChevronsAnimation(isRight = true, trigger = amount)
              }
            }
          }
        }
      }
    }
  }
}

fun calculateNewVerticalGestureValue(
  originalValue: Int,
  startingY: Float,
  newY: Float,
  sensitivity: Float,
): Int = originalValue + ((startingY - newY) * sensitivity).roundToInt()

fun calculateNewVerticalGestureValue(
  originalValue: Float,
  startingY: Float,
  newY: Float,
  sensitivity: Float,
): Float = originalValue + ((startingY - newY) * sensitivity)

private fun formatSeekTime(seconds: Int): String {
  val absSeconds = kotlin.math.abs(seconds)
  val hours = absSeconds / 3600
  val minutes = (absSeconds % 3600) / 60
  val secs = absSeconds % 60
  return if (hours > 0) {
    String.format("%d:%02d:%02d", hours, minutes, secs)
  } else {
    String.format("%02d:%02d", minutes, secs)
  }
}

@Composable
fun CombiningChevronsAnimation(
  isRight: Boolean,
  trigger: Int,
  modifier: Modifier = Modifier,
) {
  // List of active animations (unique IDs)
  val animations = remember { mutableStateListOf<Long>() }

  // Fire a new animation whenever trigger changes
  LaunchedEffect(trigger) {
    animations.add(System.nanoTime())
  }

  Row(
    modifier =
      if (isRight) {
        modifier
      } else {
        modifier.scale(scaleX = -1f, scaleY = 1f)
      },
  ) {
    Box {
      // Static Chevron
      Icon(
        imageVector = Icons.RoundedFilled.KeyboardArrowRight,
        contentDescription = null,
        tint = Color.White,
        modifier = Modifier.size(48.dp),
      )

      // Render active moving chevrons
      animations.forEach { animId ->
        key(animId) {
          MovingChevron(
            onFinished = { animations.remove(animId) },
          )
        }
      }
    }
  }
}

@Composable
fun MovingChevron(onFinished: () -> Unit) {
  val progress = remember { Animatable(0f) }

  LaunchedEffect(Unit) {
    progress.animateTo(
      targetValue = 1f,
      animationSpec =
        spring(
          dampingRatio = AppMotion.Spatial.Standard.dampingRatio,
          stiffness = AppMotion.Spatial.Standard.stiffness,
        ),
    )
    onFinished()
  }

  val startOffsetDp = -15.dp
  Icon(
    imageVector = Icons.RoundedFilled.KeyboardArrowRight,
    contentDescription = null,
    tint = Color.White,
    modifier =
      Modifier
        .size(48.dp)
        .graphicsLayer {
          val p = 1f - progress.value
          alpha = p
          translationX = startOffsetDp.toPx() * p
        },
  )
}
