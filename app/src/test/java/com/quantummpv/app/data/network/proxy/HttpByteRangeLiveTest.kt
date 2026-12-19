package com.quantummpv.app.data.network.proxy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpByteRangeLiveTest {
  @Test
  fun onlyARangeFromTheStartCanServeAStreamOfUnknownLength() {
    assertTrue(HttpByteRange.startsAtZero("bytes=0-"))
    assertTrue(HttpByteRange.startsAtZero(" bytes=0-1023 "))
    assertFalse(HttpByteRange.startsAtZero("bytes=10-"))
    assertFalse(HttpByteRange.startsAtZero("bytes=-500"))
    assertFalse(HttpByteRange.startsAtZero("items=0-"))
  }
}
