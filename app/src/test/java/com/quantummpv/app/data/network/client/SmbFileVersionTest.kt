package com.quantummpv.app.data.network.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbFileVersionTest {
  private val first = SmbFileVersion(fileId = 7, size = 1_000)

  @Test
  fun aFileStillBeingWrittenOnlyGrowsAndStaysTheSameFile() {
    assertTrue(first.stillSameFile(SmbFileVersion(7, 1_000)))
    assertTrue(first.stillSameFile(SmbFileVersion(7, 5_000)))
  }

  @Test
  fun aReplacedOrTruncatedFileIsNotServedUnderTheFirstSize() {
    assertFalse("replaced: new file ID", first.stillSameFile(SmbFileVersion(8, 1_000)))
    assertFalse("truncated", first.stillSameFile(SmbFileVersion(7, 999)))
  }
}
