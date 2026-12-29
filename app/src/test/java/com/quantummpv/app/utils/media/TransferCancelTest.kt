package com.quantummpv.app.utils.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferCancelTest {
  @Test
  fun aCancelDuringATransferSurvivesTheNextBatchReset() {
    CopyPasteOps.beginTransfer()
    CopyPasteOps.cancelOperation()
    CopyPasteOps.resetOperation()
    assertTrue(CopyPasteOps.isTransferCancelled)

    CopyPasteOps.endTransfer()
    CopyPasteOps.cancelOperation()
    assertFalse("a single operation's cancel is not remembered", CopyPasteOps.isTransferCancelled)
    CopyPasteOps.resetOperation()
  }
}
