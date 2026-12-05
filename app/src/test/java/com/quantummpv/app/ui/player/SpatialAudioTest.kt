package com.quantummpv.app.ui.player

import com.quantummpv.app.preferences.AudioChannels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stereo widening (mpvRx 883f2acc) must never touch anything but a plain stereo source. */
class SpatialAudioTest {
  private fun applies(
    enabled: Boolean = true,
    channels: AudioChannels = AudioChannels.AutoSafe,
    sourceChannelCount: Int? = 2,
    audioChannelsOption: String? = "auto-safe",
    formats: List<String?> = listOf("floatp", "s16"),
  ) = SpatialAudio.applies(enabled, channels, sourceChannelCount, audioChannelsOption, formats)

  @Test
  fun appliesToAStereoSourceOnly() {
    assertTrue(applies())
    assertFalse(applies(enabled = false))
    // The filter keeps two channels; on 5.1 it would drop the centre, which carries the dialogue.
    assertFalse(applies(sourceChannelCount = 6))
    assertFalse(applies(sourceChannelCount = 1))
    // Between files the channel count is unknown.
    assertFalse(applies(sourceChannelCount = null))
  }

  @Test
  fun neverChangesAMonoMixOrAPassthroughBitstream() {
    assertFalse(applies(channels = AudioChannels.Mono))
    assertFalse(applies(audioChannelsOption = "mono"))
    assertFalse(applies(formats = listOf("spdif-ac3", null)))
    assertFalse(applies(formats = listOf("floatp", "spdif-eac3")))
    assertTrue(applies(channels = AudioChannels.ReverseStereo, formats = listOf(null, null)))
  }

  @Test
  fun theFilterRidesAtTheEndOfTheChainThePlayerWrites() {
    assertEquals(SpatialAudio.FILTER, SpatialAudio.withFilter("", applies = true))
    assertEquals("dynaudnorm,${SpatialAudio.FILTER}", SpatialAudio.withFilter("dynaudnorm", applies = true))
    assertEquals("dynaudnorm", SpatialAudio.withFilter("dynaudnorm", applies = false))
    // Never twice.
    val once = SpatialAudio.withFilter("dynaudnorm", applies = true)
    assertEquals(once, SpatialAudio.withFilter(once, applies = true))
    assertTrue(SpatialAudio.isIn(once))
    assertFalse(SpatialAudio.isIn("dynaudnorm"))
    assertFalse(SpatialAudio.isIn(null))
  }
}
