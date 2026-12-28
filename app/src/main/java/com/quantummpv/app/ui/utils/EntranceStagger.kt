/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.utils

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.quantummpv.app.ui.theme.AppMotion
import kotlinx.coroutines.delay

private const val STEP_MILLIS = 35
private const val MAX_STEPS = 8
private const val SETTLE_MILLIS = 450L
private val RiseDistance = 16.dp

/** Whether the first-open stagger of one list is still running. */
@Stable
internal class EntranceStagger(
  active: Boolean,
) {
  var isActive by mutableStateOf(active)
}

// Main thread only. Keys that already played stay quiet until the process restarts.
private val playedStaggers = mutableSetOf<String>()

/** Active once per process for [key]: never again on back, tab switch, re-sort or scrolling. */
@Composable
internal fun rememberEntranceStagger(
  key: String,
  ready: Boolean,
): EntranceStagger {
  val reduceMotion = AppMotion.shouldReduceMotion()
  val stagger = remember(key) { EntranceStagger(key !in playedStaggers && !reduceMotion) }
  LaunchedEffect(stagger, ready) {
    if (!ready || !stagger.isActive) return@LaunchedEffect
    playedStaggers += key
    delay(staggerDelayMillis(MAX_STEPS) + SETTLE_MILLIS)
    stagger.isActive = false
  }
  return stagger
}

/** Rows past the last step share its delay, so a row never shows before the rows above it. */
internal fun staggerDelayMillis(index: Int): Long = STEP_MILLIS.toLong() * index.coerceIn(0, MAX_STEPS)

/** Fades and lifts row [index] into place while [stagger] runs; otherwise does nothing. */
@Composable
internal fun Modifier.staggeredEntrance(
  index: Int,
  stagger: EntranceStagger,
): Modifier {
  // Captured once, so a row never changes mode halfway through its animation.
  val animate = remember { stagger.isActive }
  if (!animate) return this
  val progress = remember { Animatable(0f) }
  LaunchedEffect(Unit) {
    delay(staggerDelayMillis(index))
    progress.animateTo(1f, AppMotion.Spatial.StandardDefault)
  }
  return graphicsLayer {
    val value = progress.value
    alpha = value.coerceIn(0f, 1f)
    translationY = (1f - value) * RiseDistance.toPx()
  }
}
