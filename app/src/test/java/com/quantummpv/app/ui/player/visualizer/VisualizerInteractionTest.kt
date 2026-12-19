package com.quantummpv.app.ui.player.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualizerInteractionTest {
  @Test
  fun followsAPressInNormalizedCoordinatesAndReleasesSmoothly() {
    val interaction = VisualizerInteraction()
    interaction.update(1f, 0f, active = true, pressed = true)
    repeat(120) { interaction.advance(1f / 60f) }
    assertEquals(1f, interaction.x, 0.01f)
    assertEquals(1f, interaction.y, 0.01f)
    assertEquals(1f, interaction.strength, 0.01f)

    interaction.release()
    interaction.advance(1f / 60f)
    assertTrue("influence fades, it does not snap", interaction.strength in 0.01f..0.99f)
    repeat(300) { interaction.advance(1f / 60f) }
    assertEquals(0f, interaction.strength, 0.01f)
    assertEquals(0f, interaction.x, 0.01f)
  }

  @Test
  fun hoverIsWeakerThanAPress() {
    val interaction = VisualizerInteraction()
    interaction.update(0.5f, 0.5f, active = true, pressed = false)
    repeat(200) { interaction.advance(1f / 60f) }
    assertEquals(0.65f, interaction.strength, 0.02f)
  }
}
