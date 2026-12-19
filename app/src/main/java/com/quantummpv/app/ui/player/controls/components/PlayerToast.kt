/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.controls.components

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** One message for the in-player toast; [id] makes a repeated message show again. */
data class PlayerToast(
  val message: String,
  val id: Long,
)

/**
 * Posts [message] when the player is drawing toasts (mpvRx 87243a5b, adapted without Sonner). Returns false when
 * nothing collects them, because the player is stopped or in picture-in-picture, so the caller uses Android's toast.
 */
internal fun MutableStateFlow<PlayerToast?>.offer(message: String): Boolean {
  if (subscriptionCount.value == 0) return false
  value = PlayerToast(message, (value?.id ?: 0) + 1)
  return true
}

/** Animated glass toast near the bottom of the player. Tap or swipe it away; TalkBack reads it like a system toast. */
@Composable
fun PlayerToastHost(
  toasts: MutableStateFlow<PlayerToast?>,
  reduceMotion: Boolean,
) {
  val activity = LocalActivity.current as? ComponentActivity
  var inPip by remember { mutableStateOf(activity?.isInPictureInPictureMode == true) }
  DisposableEffect(activity) {
    val listener = Consumer<PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
    activity?.addOnPictureInPictureModeChangedListener(listener)
    onDispose { activity?.removeOnPictureInPictureModeChangedListener(listener) }
  }
  // Not collecting in PiP leaves the subscription count at zero, so messages fall back to Android's toast.
  if (inPip) return

  val toast by toasts.collectAsStateWithLifecycle()
  var shown by remember { mutableStateOf<PlayerToast?>(null) }
  val timeout =
    LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(2500L, containsText = true) ?: 2500L
  LaunchedEffect(toast) {
    val current = toast ?: return@LaunchedEffect
    shown = current
    delay(timeout)
    toasts.compareAndSet(current, null)
  }

  Box(
    modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 112.dp),
    contentAlignment = Alignment.BottomCenter,
  ) {
    AnimatedVisibility(
      visible = toast != null,
      enter = if (reduceMotion) fadeIn() else fadeIn() + slideInVertically { it / 2 },
      exit = if (reduceMotion) fadeOut() else fadeOut() + slideOutVertically { it / 2 },
    ) {
      val dismiss = { toasts.value = null }
      PlayerGlassSurface(
        onClick = dismiss,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.7f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier =
          Modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 480.dp)
            .pointerInput(Unit) { detectVerticalDragGestures { _, dragAmount -> if (dragAmount > 8f) dismiss() } }
            .semantics { liveRegion = LiveRegionMode.Polite },
      ) {
        Text(
          text = shown?.message.orEmpty(),
          style = MaterialTheme.typography.bodyMedium,
          textAlign = TextAlign.Center,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
      }
    }
  }
}
