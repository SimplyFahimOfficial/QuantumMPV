/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.player

/** UI motion preferences that every transition must honor. */
data class MotionPreference(
  val animationsEnabled: Boolean = true,
  val systemAnimatorScale: Float = 1f,
  val parallaxEnabled: Boolean = true,
  val videoZoomAnimationsEnabled: Boolean = true,
) {
  val reducedMotion: Boolean
    get() = !animationsEnabled || systemAnimatorScale <= 0f

  val effectiveScale: Float
    get() = if (!animationsEnabled) 0f else systemAnimatorScale.coerceIn(0f, 1f)
}

/** Resolved transition parameters after applying reduced motion and the system animator scale. */
data class MotionSpec(
  val durationMs: Int,
  val allowParallax: Boolean,
  val allowScale: Boolean,
  val allowSharedElement: Boolean,
) {
  val isInstant: Boolean get() = durationMs == 0
}

object MotionPolicy {
  const val STANDARD_DURATION_MS = 220
  const val QUICK_DURATION_MS = 120

  fun resolve(
    requestedDurationMs: Int,
    preference: MotionPreference,
    allowsSharedElement: Boolean = true,
  ): MotionSpec {
    val clamped = requestedDurationMs.coerceIn(0, 600)
    if (preference.reducedMotion) {
      return MotionSpec(
        durationMs = 0,
        allowParallax = false,
        allowScale = false,
        allowSharedElement = false,
      )
    }
    return MotionSpec(
      durationMs = (clamped * preference.effectiveScale).toInt().coerceAtLeast(1),
      allowParallax = preference.parallaxEnabled,
      allowScale = preference.videoZoomAnimationsEnabled,
      allowSharedElement = allowsSharedElement,
    )
  }

  /** Staggered list entrance offsets: zero for all items under reduced motion. */
  fun staggerDelaysMs(itemCount: Int, stepMs: Int, preference: MotionPreference): List<Int> {
    if (itemCount <= 0) return emptyList()
    if (preference.reducedMotion) return List(itemCount) { 0 }
    val cappedStep = stepMs.coerceIn(0, 40)
    return List(itemCount) { index -> (index * cappedStep * preference.effectiveScale).toInt() }
  }

  /** Adaptive grid columns for phone/tablet/TV widths in landscape and portrait. */
  fun gridColumns(widthDp: Int, minItemWidthDp: Int = 120): Int {
    if (widthDp <= 0 || minItemWidthDp <= 0) return 1
    return (widthDp / minItemWidthDp).coerceIn(1, 8)
  }
}
