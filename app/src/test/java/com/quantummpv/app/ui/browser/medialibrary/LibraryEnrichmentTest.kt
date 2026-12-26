/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.browser.medialibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryEnrichmentTest {
  data class Row(
    val path: String,
    val duration: Long = 0L,
    val width: Int = 0,
  )

  private fun merge(
    existing: List<Row>,
    enriched: List<Row>,
    scanGeneration: Long,
    activeGeneration: Long,
  ) = LibraryEnrichmentPlanner.mergeBatch(existing, enriched, Row::path, scanGeneration, activeGeneration)

  @Test
  fun batchesAreBoundedAndKeepInputOrder() {
    val rows = (0 until 50).map { Row("/v$it.mp4") }

    val batches = LibraryEnrichmentPlanner.batches(rows, batchSize = 24)

    assertEquals(listOf(24, 24, 2), batches.map { it.size })
    assertEquals(rows, batches.flatten())
  }

  @Test
  fun mergeBatchReplacesRowsInPlaceAndKeepsDeletedRowsDeleted() {
    val first = Row("/a.mp4")
    val second = Row("/b.mp4")
    val current = listOf(first, second)

    val merged =
      merge(
        existing = current,
        enriched = listOf(first.copy(duration = 1200L, width = 1920), Row("/deleted.mp4")),
        scanGeneration = 3L,
        activeGeneration = 3L,
      )!!

    assertEquals(listOf("/a.mp4", "/b.mp4"), merged.map { it.path })
    assertEquals(1200L, merged[0].duration)
    assertEquals(1920, merged[0].width)
    assertEquals(second, merged[1])
  }

  @Test
  fun staleScanGenerationIsRejected() {
    assertNull(
      merge(
        existing = listOf(Row("/a.mp4")),
        enriched = listOf(Row("/a.mp4", duration = 10L)),
        scanGeneration = 1L,
        activeGeneration = 2L,
      ),
    )
  }

  @Test
  fun generationTrackerRejectsEarlierScans() {
    val tracker = ScanGenerationTracker()
    val first = tracker.begin()
    val second = tracker.begin()

    assertTrue(!tracker.isCurrent(first))
    assertTrue(tracker.isCurrent(second))
    assertEquals(second, tracker.current())
  }
}
