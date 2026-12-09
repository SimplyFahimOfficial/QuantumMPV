package com.quantummpv.app.ui.player.controls

import com.quantummpv.app.preferences.PlayerButton
import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutSwitchButtonTest {
  private val configured = listOf(PlayerButton.SUBTITLES, PlayerButton.MORE_OPTIONS)

  @Test
  fun anAudioFileInTheVideoLayoutAlwaysHasAWayBack() {
    assertEquals(
      listOf(PlayerButton.SWITCH_PLAYER_LAYOUT) + configured,
      withWayBackToMusic(configured, configured.toSet(), isAudioMedia = true),
    )
  }

  @Test
  fun videosAndLayoutsThatAlreadyHaveTheButtonAreUnchanged() {
    assertEquals(configured, withWayBackToMusic(configured, configured.toSet(), isAudioMedia = false))
    val used = configured.toSet() + PlayerButton.SWITCH_PLAYER_LAYOUT
    assertEquals(configured, withWayBackToMusic(configured, used, isAudioMedia = true))
  }
}
