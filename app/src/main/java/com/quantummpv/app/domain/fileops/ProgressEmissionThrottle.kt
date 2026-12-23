/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.fileops

/**
 * Limits progress callbacks to one every [minIntervalMs] while guaranteeing a final emission when
 * the caller marks the update as final. Pure and clock-injected so it can be unit tested.
 */
class ProgressEmissionThrottle(
  private val minIntervalMs: Long = DEFAULT_INTERVAL_MS,
  private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
  private var lastEmissionMs: Long? = null

  fun shouldEmit(
    progress: Float,
    isFinal: Boolean = false,
  ): Boolean {
    val value = progress.coerceIn(0f, 1f)
    val now = clock()
    if (isFinal || value >= 1f) {
      lastEmissionMs = now
      return true
    }
    val last = lastEmissionMs
    if (last != null && now - last < minIntervalMs) return false
    lastEmissionMs = now
    return true
  }

  fun reset() {
    lastEmissionMs = null
  }

  companion object {
    const val DEFAULT_INTERVAL_MS = 50L
  }
}
