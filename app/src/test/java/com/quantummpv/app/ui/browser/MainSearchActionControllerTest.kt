package com.quantummpv.app.ui.browser

import com.quantummpv.app.ui.browser.MainScreen.MainTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainSearchActionControllerTest {
  @Test
  fun `a requested search counts as active until the tab reports its new state`() {
    val controller = MainSearchActionController()
    val owner = Any()
    var opened = 0
    controller.register(MainTab.HOME, owner, isSearchActive = false) { opened++ }

    assertTrue(controller.request(MainTab.HOME))
    assertEquals(1, opened)
    // Same frame as the tap: the dock button must already be gone for the morph.
    assertTrue(controller.isSearchActive(MainTab.HOME))

    controller.register(MainTab.HOME, owner, isSearchActive = false) {}
    assertFalse(controller.isSearchActive(MainTab.HOME))

    controller.request(MainTab.HOME)
    controller.unregister(MainTab.HOME, owner)
    assertFalse(controller.isSearchActive(MainTab.HOME))
    assertFalse(controller.request(MainTab.HOME))
    assertFalse(controller.isSearchActive(MainTab.HOME))
  }
}
