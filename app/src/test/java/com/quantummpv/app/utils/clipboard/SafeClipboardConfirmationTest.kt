package com.quantummpv.app.utils.clipboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeClipboardConfirmationTest {
  @Test
  fun android13ConfirmsCopiesItselfExceptTruncatedOnes() {
    assertFalse(SafeClipboard.needsOwnConfirmation(truncated = false, sdk = 33))
    assertTrue(SafeClipboard.needsOwnConfirmation(truncated = true, sdk = 34))
    assertTrue(SafeClipboard.needsOwnConfirmation(truncated = false, sdk = 32))
  }
}
