/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.network.client

/** Error categories used for bounded connect/list/reconnect decisions. */
enum class NetworkAttemptError {
  Transient,
  Auth,
  NotFound,
  Cancelled,
  Other,
}

/** Bounded exponential backoff for connect, list and reconnect operations. */
class ConnectionAttemptPolicy(
  private val limits: Limits = Limits(),
) {
  data class Limits(
    val maxAttempts: Int = 3,
    val baseDelayMs: Long = 250L,
    val maxDelayMs: Long = 2_000L,
  )

  sealed interface Decision {
    data class Retry(val attempt: Int, val delayMs: Long) : Decision

    data class Stop(val reason: String) : Decision
  }

  fun decide(attemptsUsed: Int, error: NetworkAttemptError, isCancelled: Boolean = false): Decision {
    if (isCancelled || error == NetworkAttemptError.Cancelled) return Decision.Stop("Cancelled")
    if (error == NetworkAttemptError.Auth) return Decision.Stop("Authentication failed")
    if (error == NetworkAttemptError.NotFound) return Decision.Stop("Resource not found")
    if (attemptsUsed >= limits.maxAttempts) return Decision.Stop("Retries exhausted")
    if (error != NetworkAttemptError.Transient && error != NetworkAttemptError.Other) {
      return Decision.Stop("Request failed")
    }
    return Decision.Retry(attempt = attemptsUsed + 1, delayMs = delayFor(attemptsUsed + 1))
  }

  fun delayFor(nextAttempt: Int): Long {
    val exponent = (nextAttempt - 1).coerceIn(0, 10)
    val raw = limits.baseDelayMs shl exponent
    return raw.coerceAtMost(limits.maxDelayMs)
  }
}

/**
 * Sequential read-ahead sizing for SMB streams. Starts small, ramps on consecutive sequential
 * reads to bounded 512 KiB windows, resets on seeks, and respects shared in-flight/slot and memory
 * budgets; it never depends on RPC for read-ahead.
 */
class ReadAheadPolicy(
  private val maxBytes: Int = 512 * 1024,
  private val startBytes: Int = 64 * 1024,
  private val maxInFlight: Int = 3,
  private val memoryBudgetBytes: Long = 8L * 1024 * 1024,
) {
  private var currentBytes = startBytes.coerceIn(4096, maxBytes.coerceAtLeast(4096))
  private var lastEndOffset = -1L
  private var inFlightBytes = 0L
  private var slotsInUse = 0

  fun windowSize(): Int = currentBytes

  fun onReadCompleted(startOffset: Long, bytesRead: Int) {
    val sequential = startOffset == lastEndOffset
    lastEndOffset = startOffset + bytesRead
    if (bytesRead <= 0) return
    currentBytes = if (sequential) {
      (currentBytes * 2).coerceAtMost(maxBytes)
    } else {
      startBytes.coerceIn(4096, maxBytes.coerceAtLeast(4096))
    }
  }

  fun onSeek() {
    lastEndOffset = -1L
    currentBytes = startBytes.coerceIn(4096, maxBytes.coerceAtLeast(4096))
  }

  fun onMemoryPressure(freeBytes: Long) {
    if (freeBytes < memoryBudgetBytes / 2) {
      currentBytes = startBytes.coerceIn(4096, maxBytes.coerceAtLeast(4096))
    }
  }

  fun acquireSlot(bytes: Int): Boolean {
    if (slotsInUse >= maxInFlight) return false
    if (inFlightBytes + bytes > memoryBudgetBytes) return false
    slotsInUse++
    inFlightBytes += bytes
    return true
  }

  fun releaseSlot(bytes: Int) {
    if (slotsInUse > 0) slotsInUse--
    inFlightBytes = (inFlightBytes - bytes).coerceAtLeast(0L)
  }

  fun nextReadLength(remaining: Long, requested: Int): Int {
    if (remaining <= 0L || requested <= 0) return 0
    val target = minOf(currentBytes.toLong(), remaining)
    val capped = minOf(target, requested.toLong(), Int.MAX_VALUE.toLong())
    return capped.toInt().coerceAtLeast(1)
  }
}
