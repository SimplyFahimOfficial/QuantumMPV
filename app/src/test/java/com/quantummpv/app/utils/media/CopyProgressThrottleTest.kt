package com.quantummpv.app.utils.media

import org.junit.Assert.assertEquals
import org.junit.Test

class CopyProgressThrottleTest {
  @Test
  fun bufferUpdatesAreThrottledButNewAndFinishedFilesShowAtOnce() {
    // Explicit clock values far from any earlier publish, so neither wall time nor test order matters.
    val t = Long.MAX_VALUE / 2
    CopyPasteOps.updateProgress("a", 7, 9, 0.1f, 10, 100, now = t)
    CopyPasteOps.updateProgress("a", 7, 9, 0.2f, 20, 100, now = t + 10_000_000)
    assertEquals(0.1f, CopyPasteOps.operationProgress.value.currentFileProgress)
    CopyPasteOps.updateProgress("a", 7, 9, 0.3f, 30, 100, now = t + 60_000_000)
    assertEquals(0.3f, CopyPasteOps.operationProgress.value.currentFileProgress)
    CopyPasteOps.updateProgress("a", 7, 9, 1f, 40, 100, now = t + 61_000_000)
    assertEquals(1f, CopyPasteOps.operationProgress.value.currentFileProgress)
    CopyPasteOps.updateProgress("b", 8, 9, 0.05f, 41, 100, now = t + 62_000_000)
    assertEquals("b", CopyPasteOps.operationProgress.value.currentFile)
  }
}
