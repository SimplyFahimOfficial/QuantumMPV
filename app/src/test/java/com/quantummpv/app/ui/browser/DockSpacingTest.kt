/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.browser

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockSpacingTest {
  private fun tabWidth(
    screen: Dp,
    tabs: Int,
  ): Dp {
    val spacing = dockSpacing(screen, tabs, buttonCount = 2)
    return (screen - spacing.margin * 2 - dockActionsWidth(menu = true, search = true, spacing.gap)) / tabs
  }

  @Test
  fun `every tab keeps a 48dp target on a 360dp phone`() {
    (1..5).forEach { assertTrue("$it tabs", tabWidth(360.dp, it) >= 48.dp) }
  }

  @Test
  fun `spacing only tightens when the tabs would not fit`() {
    val regular = DockSpacing(NavigationBarState.floatingBarSpacing, DockActionGap)
    assertEquals(regular, dockSpacing(360.dp, tabCount = 4, buttonCount = 2))
    assertEquals(regular, dockSpacing(411.dp, tabCount = 5, buttonCount = 2))
    assertEquals(DockSpacing(8.dp, 4.dp), dockSpacing(360.dp, tabCount = 5, buttonCount = 2))
  }
}
