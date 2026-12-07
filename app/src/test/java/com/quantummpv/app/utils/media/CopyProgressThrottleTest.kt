package com.quantummpv.app.utils.media

import org.junit.Assert.assertEquals
import org.junit.Test

class CopyProgressThrottleTest {
  @Test
  fun bufferUpdatesAreThrottledButNewAndFinishedFilesShowAtOnce() {
    CopyPasteOps.updateProgress("a", 7, 9, 0.1f, 10, 100)
    CopyPasteOps.updateProgress("a", 7, 9, 0.2f, 20, 100)
    assertEquals(0.1f, CopyPasteOps.operationProgress.value.currentFileProgress)
    CopyPasteOps.updateProgress("a", 7, 9, 1f, 30, 100)
    assertEquals(1f, CopyPasteOps.operationProgress.value.currentFileProgress)
    CopyPasteOps.updateProgress("b", 8, 9, 0.05f, 31, 100)
    assertEquals("b", CopyPasteOps.operationProgress.value.currentFile)
  }
}
