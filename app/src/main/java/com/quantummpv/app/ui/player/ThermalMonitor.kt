/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * Utility object that wraps Android's [PowerManager.getThermalHeadroom] API
 * (available from Android 11 / API 30 onward) to give the player pipeline a
 * proactive view of the device's thermal margin.
 *
 * Callers sample headroom at a low frequency (e.g. every 10 seconds) and use
 * the result to scale down GPU-intensive workloads — ambient shader sample
 * budgets, Anime4K quality tiers, frame-interpolation complexity — *before*
 * the OS is forced to hard-throttle CPU/GPU clocks.  Preventing thermal
 * throttling also prevents the visible frame-rate hitching and battery drain
 * that follow sustained SoC heat buildup.
 */
object ThermalMonitor {
  private const val TAG = "ThermalMonitor"

  /**
   * Seconds of thermal forecast requested from [PowerManager.getThermalHeadroom].
   * 10 s is a reasonable balance between responsiveness and API cost.
   */
  private const val FORECAST_SECONDS = 10

  // Android answers NaN when asked much more often than once per second, and the ambient loop and
  // the Anime4K check can ask back to back.
  private const val MIN_SAMPLE_INTERVAL_MS = 2_000L
  private const val STALE_SAMPLE_MS = 30_000L

  @Volatile private var lastSampleAtMs = 0L

  @Volatile private var lastHeadroom = 1.0f

  /**
   * Returns the device's remaining thermal headroom as a value in **[0f, 1f]**.
   *
   * - **1.0** – device is cool; full quality is safe.
   * - **0.0** – device is at the severe-throttling threshold; quality should be at minimum.
   *
   * Falls back to **1.0f** (no restriction) on devices below API 30, when the device does not
   * report headroom, or when the API call fails.
   */
  fun getHeadroom(context: Context): Float {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 1.0f
    val now = SystemClock.elapsedRealtime()
    val sampledAt = lastSampleAtMs
    if (sampledAt != 0L && now - sampledAt < MIN_SAMPLE_INTERVAL_MS) return lastHeadroom
    return try {
      val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
      val headroom = remainingHeadroom(pm.getThermalHeadroom(FORECAST_SECONDS))
      when {
        headroom != null -> {
          lastHeadroom = headroom
          lastSampleAtMs = now
          headroom
        }
        sampledAt != 0L && now - sampledAt <= STALE_SAMPLE_MS -> lastHeadroom
        else -> 1.0f
      }
    } catch (e: Exception) {
      Log.w(TAG, "Thermal headroom unavailable: ${e.message}")
      1.0f
    }
  }

  /**
   * Converts the value of [PowerManager.getThermalHeadroom] into remaining headroom.
   *
   * Android reports how much of the thermal envelope is **in use**: `0.0` is cool, `1.0` is the
   * `THERMAL_STATUS_SEVERE` throttling threshold, values above `1.0` are possible, and `NaN` means
   * unsupported or asked too often. Returns `null` for `NaN`.
   */
  internal fun remainingHeadroom(usedEnvelope: Float): Float? =
    if (usedEnvelope.isNaN()) null else (1.0f - usedEnvelope).coerceIn(0f, 1f)

  /**
   * Maps [headroom] to a capped ambient-shader sample budget.
   *
   * Android scales the envelope linearly over the 30 °C below the severe threshold, so 0.1 of
   * headroom is 3 °C of skin temperature. A phone that is merely warm from normal playback sits
   * around 0.3 to 0.5 and must keep its configured budget; the caps start about 9 °C below severe
   * throttling and reach Eco just before it:
   *
   * | Headroom  | Below severe | Severity | Max budget |
   * |-----------|--------------|----------|------------|
   * | ≥ 0.30    | > 9 °C       | None     | uncapped   |
   * | 0.15–0.30 | 4.5–9 °C     | Mild     | 12         |
   * | 0.05–0.15 | 1.5–4.5 °C   | Moderate | 8          |
   * | < 0.05    | < 1.5 °C     | Severe   | 4 (Eco)    |
   *
   * @param baselineBudget The sample budget configured by the user (e.g. 24).
   * @param headroom The remaining thermal headroom from [getHeadroom].
   * @return The effective budget to use, always ≤ [baselineBudget].
   */
  fun clampAmbientSampleBudget(
    baselineBudget: Int,
    headroom: Float,
  ): Int =
    when {
      headroom < 0.05f -> baselineBudget.coerceAtMost(4)
      headroom < 0.15f -> baselineBudget.coerceAtMost(8)
      headroom < 0.30f -> baselineBudget.coerceAtMost(12)
      else -> baselineBudget
    }

  /**
   * Returns **true** when the device is within about 6 °C of severe throttling, where Anime4K
   * should be reduced to avoid pushing it over.
   *
   * Anime4K requires significant GPU shader compute (especially in HQ/UHQ
   * modes) and is one of the largest contributors to thermal load.
   */
  fun shouldThrottleAnime4K(headroom: Float): Boolean = headroom < 0.20f

  /**
   * Whether GPU motion interpolation must be (or stay) off. It synthesizes frames on the GPU for
   * every refresh, the heaviest optional workload in the player, so it stops about 4.5 °C below
   * severe throttling and only comes back 9 °C below it; the gap keeps it from flapping.
   */
  fun shouldPauseMotionInterpolation(
    paused: Boolean,
    headroom: Float,
  ): Boolean = headroom < if (paused) 0.30f else 0.15f
}
