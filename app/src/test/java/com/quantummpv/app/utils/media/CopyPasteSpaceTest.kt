package com.quantummpv.app.utils.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyPasteSpaceTest {
  @Test
  fun fitsWhenFreeSpaceCoversTheCopyOrIsUnknown() {
    assertTrue(CopyPasteOps.SpaceRequirement(100, 100).fits)
    assertTrue(CopyPasteOps.SpaceRequirement(100, null).fits)
    assertFalse(CopyPasteOps.SpaceRequirement(101, 100).fits)
  }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest = org.robolectric.annotation.Config.NONE, sdk = [34])
class TransferBatchTest {
  @Test
  fun aFailedOrCancelledBatchStopsTheFolderTransfer() =
    kotlinx.coroutines.runBlocking {
      var ran = 0
      CopyPasteOps.beginTransfer()
      assertTrue(CopyPasteOps.runBatch { ran++; Result.success(Unit) })
      assertFalse(CopyPasteOps.runBatch { ran++; Result.failure(java.io.IOException("disk full")) })
      // A cancel between batches survives the next batch's resetOperation(), so nothing more runs.
      CopyPasteOps.cancelOperation()
      CopyPasteOps.resetOperation()
      assertFalse(CopyPasteOps.runBatch { ran++; Result.success(Unit) })
      org.junit.Assert.assertEquals(2, ran)

      // The dialog must read cancelled, not the earlier batch's completion.
      assertTrue(CopyPasteOps.operationProgress.value.isCancelled)
      assertFalse(CopyPasteOps.operationProgress.value.isComplete)

      CopyPasteOps.beginTransfer()
      assertTrue(CopyPasteOps.runBatch { Result.success(Unit) })
      // A folder level with nothing left to transfer is skipped, not a failure.
      assertTrue(CopyPasteOps.runBatch { Result.failure(IllegalArgumentException("No valid files to copy")) })
      // Done appears only once the whole transfer ends, not after each batch.
      CopyPasteOps.resetOperation()
      assertTrue(CopyPasteOps.runBatch { Result.success(Unit) })
      assertFalse(CopyPasteOps.operationProgress.value.isComplete)
      CopyPasteOps.finishTransfer()
      assertTrue(CopyPasteOps.operationProgress.value.isComplete)

      // A failure that set no error of its own (a folder not created) still shows one, and finishing keeps it.
      CopyPasteOps.beginTransfer()
      assertFalse(CopyPasteOps.runBatch { Result.failure(java.io.IOException("not created")) })
      CopyPasteOps.finishTransfer()
      org.junit.Assert.assertEquals("not created", CopyPasteOps.operationProgress.value.error)
      assertFalse(CopyPasteOps.operationProgress.value.isComplete)
    }
}
