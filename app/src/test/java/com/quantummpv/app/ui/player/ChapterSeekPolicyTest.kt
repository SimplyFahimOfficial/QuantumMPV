package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterSeekPolicyTest {
  @Test
  fun beginRejectsOutOfRangeChapterIndexes() {
    assertNull(ChapterSeekPolicy.begin(1L, "a", chapterIndex = -1, chapterCount = 5))
    assertNull(ChapterSeekPolicy.begin(1L, "a", chapterIndex = 5, chapterCount = 5))
    assertNull(ChapterSeekPolicy.begin(1L, "a", chapterIndex = 0, chapterCount = 0))
    assertNotNull(ChapterSeekPolicy.begin(1L, "a", chapterIndex = 0, chapterCount = 5))
    assertNotNull(ChapterSeekPolicy.begin(1L, "a", chapterIndex = 4, chapterCount = 5))
  }

  @Test
  fun matchingAcknowledgmentClearsPendingRequest() {
    val pending = ChapterSeekPolicy.begin(7L, "item-1", chapterIndex = 3, chapterCount = 5)!!
    assertNull(ChapterSeekPolicy.afterObservedChapter(pending, 7L, "item-1", observedChapter = 3))
  }

  @Test
  fun lateOrStaleObservationDoesNotClearNewerRequest() {
    val pending = ChapterSeekPolicy.begin(8L, "item-2", chapterIndex = 2, chapterCount = 5)!!
    // Still on the old chapter while the seek is in flight.
    assertEquals(pending, ChapterSeekPolicy.afterObservedChapter(pending, 8L, "item-2", observedChapter = 1))
    // A late event for an older request index on the same item must not satisfy it either.
    assertEquals(pending, ChapterSeekPolicy.afterObservedChapter(pending, 8L, "item-2", observedChapter = 4))
    // Missing property value keeps waiting.
    assertEquals(pending, ChapterSeekPolicy.afterObservedChapter(pending, 8L, "item-2", observedChapter = null))
  }

  @Test
  fun newGenerationDropsPendingRequest() {
    val pending = ChapterSeekPolicy.begin(8L, "item-2", chapterIndex = 2, chapterCount = 5)!!
    assertNull(ChapterSeekPolicy.afterObservedChapter(pending, 9L, "item-2", observedChapter = 2))
    assertNull(ChapterSeekPolicy.afterObservedChapter(pending, 8L, "item-3", observedChapter = null))
    assertNull(ChapterSeekPolicy.afterObservedChapter(null, 8L, "item-2", observedChapter = 2))
  }

  @Test
  fun adjacentChapterStopsAtEdges() {
    assertNull(ChapterSeekPolicy.adjacentChapterIndex(4, 5, forward = true))
    assertNull(ChapterSeekPolicy.adjacentChapterIndex(0, 5, forward = false))
    assertEquals(4, ChapterSeekPolicy.adjacentChapterIndex(3, 5, forward = true))
    assertEquals(1, ChapterSeekPolicy.adjacentChapterIndex(2, 5, forward = false))
    assertNull(ChapterSeekPolicy.adjacentChapterIndex(0, 0, forward = true))
  }

  @Test
  fun chapterStartMillisRoundsWithoutTruncation() {
    assertEquals(0L, ChapterSeekPolicy.chapterStartMillis(-1.0))
    assertEquals(0L, ChapterSeekPolicy.chapterStartMillis(Double.NaN))
    assertEquals(1_234_568L, ChapterSeekPolicy.chapterStartMillis(1234.5678))
    assertEquals(90_000L, ChapterSeekPolicy.chapterStartMillis(90.0))
  }
}
