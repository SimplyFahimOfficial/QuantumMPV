package com.quantummpv.app.data.network.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbFileVersionTest {
  private val first = SmbFileVersion(fileId = 7, size = 1_000, lastWriteMs = 100)

  @Test
  fun aFileStillBeingWrittenOnlyGrowsAndStaysTheSameFile() {
    assertTrue(first.stillSameFile(SmbFileVersion(7, 1_000, 100)))
    assertTrue(first.stillSameFile(SmbFileVersion(7, 5_000, 900)))
  }

  @Test
  fun aReplacedOrTruncatedFileIsNotServedUnderTheFirstSize() {
    assertFalse("replaced: new file ID", first.stillSameFile(SmbFileVersion(8, 1_000, 100)))
    assertFalse("truncated", first.stillSameFile(SmbFileVersion(7, 999, 100)))
    assertFalse("rewritten in place to the same size", first.stillSameFile(SmbFileVersion(7, 1_000, 200)))
  }
}
