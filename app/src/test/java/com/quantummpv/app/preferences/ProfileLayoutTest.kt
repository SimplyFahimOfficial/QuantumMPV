package com.quantummpv.app.preferences

import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileLayoutTest {
  private fun names(raw: String) = parseProfileLayout(raw).map { (if (it.visible) "" else "-") + it.section.name }

  @Test
  fun aFreshInstallKeepsTodaysProfile() {
    assertEquals(listOf("-CONTINUE_WATCHING", "RECENTS", "-RECENTLY_ADDED", "PLAYLISTS", "STATISTICS"), names(""))
  }

  @Test
  fun aSavedOrderIsKeptUnknownNamesDropAndNewShelvesTakeTheirDefaultPlace() {
    assertEquals(
      listOf("-CONTINUE_WATCHING", "PLAYLISTS", "-RECENTS", "-RECENTLY_ADDED", "STATISTICS"),
      names("PLAYLISTS,-RECENTS,GONE,STATISTICS"),
    )
  }

  @Test
  fun movingRoundTripsThroughTheSavedValue() {
    val moved = parseProfileLayout("").move(4, -10)
    assertEquals("STATISTICS", moved.first().section.name)
    assertEquals(moved, parseProfileLayout(moved.encode()))
    assertEquals(moved, moved.move(0, -1))
  }
}
