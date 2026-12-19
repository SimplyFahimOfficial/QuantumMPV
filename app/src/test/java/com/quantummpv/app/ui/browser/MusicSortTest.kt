package com.quantummpv.app.ui.browser

import com.quantummpv.app.ui.browser.music.sortedByLowercase
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicSortTest {
  @Test
  fun sortsCaseInsensitivelyAndKeepsTiesInOrder() {
    val names = listOf("beta", "Alpha", "alpha", "Gamma")
    assertEquals(names.sortedBy { it.lowercase() }, names.sortedByLowercase { it })
  }
}
