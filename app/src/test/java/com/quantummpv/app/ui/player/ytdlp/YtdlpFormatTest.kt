package com.quantummpv.app.ui.player.ytdlp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YtdlpFormatTest {
  @Test
  fun savedLimitsKeepApplying() {
    assertEquals(YtdlpOptionsBuilder.FORMAT, YtdlpOptionsBuilder.format("", -1))
    assertEquals("worst", YtdlpOptionsBuilder.format("worst", 720))
    assertTrue(YtdlpOptionsBuilder.format("", 720).startsWith("(bv*[height<=?720])+ba"))
  }
}
