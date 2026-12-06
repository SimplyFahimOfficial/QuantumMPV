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
