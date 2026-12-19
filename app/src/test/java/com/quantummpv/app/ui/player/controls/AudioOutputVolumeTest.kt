package com.quantummpv.app.ui.player.controls

import com.quantummpv.app.ui.player.controls.components.sheets.MediaVolume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AudioOutputVolumeTest {
  @Test
  fun sliderMapsToStreamStepsAndFixedVolumeIsNotAdjustable() {
    val v = MediaVolume(level = 5, min = 1, max = 15, fixed = false)
    assertEquals(4f / 14f, v.fraction)
    assertEquals(1, v.levelAt(0f))
    assertEquals(15, v.levelAt(1f))
    assertEquals(8, v.levelAt(0.5f))
    assertFalse(MediaVolume(3, 0, 15, fixed = true).adjustable)
    assertFalse(MediaVolume(0, 0, 0, fixed = false).adjustable)
  }
}
