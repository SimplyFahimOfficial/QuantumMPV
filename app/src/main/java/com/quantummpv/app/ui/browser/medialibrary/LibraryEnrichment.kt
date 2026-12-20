/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.browser.medialibrary

internal object LibraryEnrichmentPlanner {
  const val BATCH_SIZE = 24

  fun <T> batches(
    videos: List<T>,
    batchSize: Int = BATCH_SIZE,
  ): List<List<T>> = videos.chunked(batchSize.coerceAtLeast(1))

  /**
   * Merges a completed enrichment batch into the rows currently published by the library.
   * Returns null for a stale scan generation; rows deleted from [existing] stay deleted and
   * rows from another refresh are never overwritten by an older scan.
   */
  fun <T> mergeBatch(
    existing: List<T>,
    enriched: List<T>,
    key: (T) -> String,
    scanGeneration: Long,
    activeGeneration: Long,
  ): List<T>? {
    if (scanGeneration != activeGeneration) return null
    if (existing.isEmpty() || enriched.isEmpty()) return existing
    val byKey = enriched.associateBy(key)
    return existing.map { current -> byKey[key(current)] ?: current }
  }
}

internal class ScanGenerationTracker {
  private var generation = 0L

  @Synchronized
  fun begin(): Long = ++generation

  @Synchronized
  fun isCurrent(value: Long): Boolean = value == generation

  @Synchronized
  fun current(): Long = generation
}
