/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

/**
 * Relative seek taps waiting to be sent as one seek. Taps arrive on the main thread and are sent
 * by a worker; each [add] returns a ticket, and only the worker holding the newest ticket may
 * [take] the offset, so an older worker can neither consume nor clear taps made after it.
 */
internal class SeekCoalescer {
  data class Pending(
    val offset: Int,
    val generation: Long,
  )

  private var offset = 0
  private var generation = 0L
  private var revision = 0L

  /** Adds [delta] for load [loadGeneration]; taps for a previous file are dropped first. */
  @Synchronized
  fun add(
    delta: Int,
    loadGeneration: Long,
  ): Long {
    if (loadGeneration != generation) offset = 0
    generation = loadGeneration
    offset += delta
    return ++revision
  }

  /** The pending seek if [ticket] is still the newest, and empties it; null for an outdated worker. */
  @Synchronized
  fun take(ticket: Long): Pending? {
    if (ticket != revision) return null
    val pending = Pending(offset, generation)
    offset = 0
    return pending.takeIf { it.offset != 0 }
  }

  /** Drops the taps made so far (an absolute seek replaces them); later taps are unaffected. */
  @Synchronized
  fun cancel() {
    offset = 0
    revision++
  }
}
