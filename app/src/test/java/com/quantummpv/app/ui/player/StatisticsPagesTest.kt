package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Statistics pages stay in step with mpv's stats overlay (mpvRx 37b87218, 881aef15). */
class StatisticsPagesTest {
  private val toggle = "script-binding stats/display-stats-toggle"

  private fun commands(
    overlayPage: Int,
    page: Int,
    consoleOpen: Boolean = false,
  ) = StatisticsPages.commands(overlayPage, consoleOpen, page).map { it.joinToString(" ") }

  @Test
  fun aPageOnAHiddenOverlayRaisesItFirst() {
    // display-page-N alone on a hidden overlay is a four second one-shot that then clears itself.
    assertEquals(listOf(toggle, "script-binding stats/display-page-3"), commands(overlayPage = 0, page = 3))
  }

  @Test
  fun switchingPagesNeverTogglesAndRepeatingASelectionDoesNothing() {
    assertEquals(listOf("script-binding stats/display-page-2"), commands(overlayPage = 3, page = 2))
    assertEquals(emptyList<String>(), commands(overlayPage = 3, page = 3))
    assertEquals(emptyList<String>(), commands(overlayPage = 0, page = 0))
  }

  @Test
  fun offOnlyTogglesAnOverlayThatIsUp() {
    assertEquals(listOf(toggle), commands(overlayPage = 4, page = 0))
    // The saved setting can say "page 4" on a fresh core whose overlay is down: Off must not raise it.
    assertEquals(emptyList<String>(), commands(overlayPage = 0, page = 0))
    assertEquals(listOf(toggle), commands(overlayPage = 4, page = StatisticsPages.APP_OVERLAY))
  }

  @Test
  fun theConsoleAndTheOverlayNeverStayUpTogether() {
    assertEquals(
      listOf(toggle, "script-message-to console enable"),
      commands(overlayPage = 2, page = StatisticsPages.CONSOLE),
    )
    assertEquals(emptyList<String>(), commands(overlayPage = 0, page = StatisticsPages.CONSOLE, consoleOpen = true))
    assertEquals(
      listOf("script-message-to console disable", toggle, "script-binding stats/display-page-1"),
      commands(overlayPage = 0, page = 1, consoleOpen = true),
    )
    // A script opened the console over page 2; Off must close both.
    assertEquals(listOf("script-message-to console disable", toggle), commands(overlayPage = 2, page = 0, consoleOpen = true))
  }

  @Test
  fun everySelectionEndsWithTheRecordMatchingTheScreen() {
    for (start in 0..5) {
      for (page in StatisticsPages.all) {
        val toggles = commands(start, page).count { it == toggle }
        val upAfter = (start in StatisticsPages.overlayPages) xor (toggles % 2 == 1)
        assertEquals("from $start to $page", StatisticsPages.overlayPage(page) != 0, upAfter)
      }
    }
  }
}
