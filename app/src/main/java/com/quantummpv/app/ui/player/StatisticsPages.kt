/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

/**
 * The statistics selection of the player: 0 is off, 1 to 5 are the pages of mpv's stats overlay,
 * [APP_OVERLAY] is the app's own time and network readout and [CONSOLE] is mpv's console.
 *
 * mpv's stats script only offers a toggle and keeps whether its overlay is up to itself. Toggling
 * by what the saved setting says goes wrong as soon as the two disagree: Off then turns the overlay
 * back on, and a page shown on a hidden overlay clears itself after four seconds (mpvRx 37b87218,
 * 881aef15). [commands] is given what this mpv core was actually told instead.
 */
internal object StatisticsPages {
  const val APP_OVERLAY = 6
  const val CONSOLE = 7
  val all = 0..CONSOLE
  val overlayPages = 1..5

  /** Records, in the mpv core itself, the stats page the app put up (absent: a fresh core, overlay down). */
  const val OVERLAY_PAGE_PROPERTY = "user-data/quantummpv/statistics-page"
  const val CONSOLE_OPEN_PROPERTY = "user-data/mpv/console/open"

  /** The stats page that is up after [page] is selected; 0 when the overlay is down. */
  fun overlayPage(page: Int): Int = if (page in overlayPages) page else 0

  /** mpv commands that bring the overlay and the console from their current state to [page]. */
  fun commands(
    overlayPage: Int,
    consoleOpen: Boolean,
    page: Int,
  ): List<Array<String>> {
    require(page in all) { "Invalid statistics page: $page" }
    val overlayUp = overlayPage in overlayPages
    return buildList {
      if (page != CONSOLE && consoleOpen) add(arrayOf("script-message-to", "console", "disable"))
      if (page in overlayPages) {
        if (!overlayUp) add(arrayOf("script-binding", "stats/display-stats-toggle"))
        if (overlayPage != page) add(arrayOf("script-binding", "stats/display-page-$page"))
      } else if (overlayUp) {
        add(arrayOf("script-binding", "stats/display-stats-toggle"))
      }
      if (page == CONSOLE && !consoleOpen) add(arrayOf("script-message-to", "console", "enable"))
    }
  }
}
