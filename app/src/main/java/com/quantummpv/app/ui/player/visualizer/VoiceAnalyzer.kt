/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.visualizer

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Voice-band tracking for visualizers. Pure Kotlin so synthetic tones, speech-shaped input and
 * silence can be compared independently of sample rate, frame rate or Android's Visualizer.
 */
object VoiceAnalyzer {
  const val VOICE_LOW_HZ = 300f
  const val VOICE_HIGH_HZ = 3400f
  private const val LOG_MIN_HZ = 20f
  private const val LOG_MAX_HZ = 20000f
  private const val ATTACK_SECONDS = 0.04f
  private const val RELEASE_SECONDS = 0.18f
  private const val ACTIVITY_ON_THRESHOLD = 0.32f
  private const val ACTIVITY_OFF_THRESHOLD = 0.18f

  data class State(
    /** Smoothed voice-band level in 0..1. */
    val voiceLevel: Float,
    /** Hysteresis voice activity flag. */
    val voiceActive: Boolean,
    /** Smoothed full-spectrum level in 0..1. */
    val totalLevel: Float,
    /** Share of spectral energy inside the voice band, 0..1. */
    val voiceRatio: Float,
  ) {
    companion object {
      val IDLE = State(voiceLevel = 0f, voiceActive = false, totalLevel = 0f, voiceRatio = 0f)
    }
  }

  /** Frame-rate independent smoothing factor for an exponential time constant. */
  fun smoothingAlpha(dtSeconds: Float, timeConstantSeconds: Float): Float =
    if (dtSeconds <= 0f || timeConstantSeconds <= 0f) {
      0f
    } else {
      (1f - exp(-dtSeconds / timeConstantSeconds)).coerceIn(0f, 1f)
    }

  /** Indices of the logarithmic band array that span [VOICE_LOW_HZ]..[VOICE_HIGH_HZ]. */
  fun voiceBandRange(
    bandCount: Int,
    sampleRateHz: Float,
  ): IntRange {
    if (bandCount <= 0) return IntRange.EMPTY
    val maxHz = (sampleRateHz / 2f).coerceAtMost(LOG_MAX_HZ).coerceAtLeast(LOG_MIN_HZ * 2f)
    val ratio = maxHz / LOG_MIN_HZ
    fun indexOf(hz: Float): Int {
      val fraction = (ln(hz.coerceIn(LOG_MIN_HZ, maxHz) / LOG_MIN_HZ) / ln(ratio)).coerceIn(0f, 1f)
      return (fraction * bandCount).toInt().coerceIn(0, bandCount - 1)
    }
    val start = indexOf(VOICE_LOW_HZ)
    val end = indexOf(VOICE_HIGH_HZ)
    return start..end.coerceAtLeast(start)
  }

  fun update(
    previous: State,
    logSpectrum: FloatArray,
    sampleRateHz: Float,
    dtSeconds: Float,
  ): State {
    if (logSpectrum.isEmpty() || dtSeconds <= 0f) return previous
    val range = voiceBandRange(logSpectrum.size, sampleRateHz)
    var voiceSum = 0f
    var totalSum = 0f
    var totalCount = 0
    var voiceCount = 0
    for (i in logSpectrum.indices) {
      val v = logSpectrum[i].coerceIn(0f, 1f)
      totalSum += v
      totalCount++
      if (i in range) {
        voiceSum += v
        voiceCount++
      }
    }
    val totalLevel = if (totalCount == 0) 0f else totalSum / totalCount
    val voiceRaw = if (voiceCount == 0) 0f else (voiceSum / voiceCount).coerceIn(0f, 1f)
    val ratio =
      if (voiceSum + totalSum <= 0f) {
        0f
      } else {
        // The band average must beat the overall average for voiced content to read high.
        ((voiceRaw * 2f) / (voiceRaw + totalLevel + 1e-4f)).coerceIn(0f, 1f) *
          if (voiceRaw > totalLevel) 1f else voiceRaw / (totalLevel + 1e-4f)
      }
    val tau = if (voiceRaw > previous.voiceLevel) ATTACK_SECONDS else RELEASE_SECONDS
    val alpha = smoothingAlpha(dtSeconds, tau)
    val level = previous.voiceLevel + (voiceRaw - previous.voiceLevel) * alpha
    val active =
      when {
        level >= ACTIVITY_ON_THRESHOLD -> true
        level <= ACTIVITY_OFF_THRESHOLD -> false
        else -> previous.voiceActive && voiceRaw >= ACTIVITY_OFF_THRESHOLD * (1f - alpha)
      }
    return State(
      voiceLevel = level.coerceIn(0f, 1f),
      voiceActive = active,
      totalLevel = (previous.totalLevel + (totalLevel - previous.totalLevel) * alpha).coerceIn(0f, 1f),
      voiceRatio = ratio,
    )
  }

  /** Motion weight for a frame, with per-frame decay so a dropped frame does not freeze motion. */
  fun decayedMotion(
    motion: Float,
    dtSeconds: Float,
    decayPerSecond: Float,
  ): Float = (motion * decayPerSecond.coerceIn(0f, 1f).pow(dtSeconds)).coerceIn(0f, 1f)
}
