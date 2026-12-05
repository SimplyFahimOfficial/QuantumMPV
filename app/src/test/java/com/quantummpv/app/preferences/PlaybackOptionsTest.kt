/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackOptionsTest {
  @Test
  fun explicitAudioOutputsKeepFallbackDrivers() {
    assertEquals("", AudioOutput.Auto.mpvValue)
    assertEquals("audiotrack,", AudioOutput.AudioTrack.mpvValue)
    assertEquals("aaudio,", AudioOutput.AAudio.mpvValue)
    assertEquals("opensles,", AudioOutput.OpenSles.mpvValue)
  }

  @Test
  fun passthroughAlwaysUsesAudioTrackWithoutOverwritingTheStoredOutput() {
    for (output in AudioOutput.entries) {
      assertEquals(output.mpvValue, AudioPassthrough.Off.audioOutput(output))
      for (passthrough in AudioPassthrough.entries.filter { it != AudioPassthrough.Off }) {
        assertEquals("audiotrack,", passthrough.audioOutput(output))
      }
    }
    assertTrue(AudioPassthrough.Off.codecs.isEmpty())
    assertEquals("ac3,eac3,dts,dts-hd,truehd", AudioPassthrough.All.codecs)
  }

  @Test
  fun automaticProfile7KeepsQuantumMpvDefaultsForBothRenderers() {
    assertEquals("preserve", DolbyVisionProfile7.Automatic.mpvValueFor(directOutput = false))
    assertEquals("p81", DolbyVisionProfile7.Automatic.mpvValueFor(directOutput = true))
  }

  @Test
  fun explicitProfile7PolicyDoesNotChangeWithOutput() {
    val modes = mapOf(DolbyVisionProfile7.Preserve to "preserve", DolbyVisionProfile7.Hdr10 to "hdr10", DolbyVisionProfile7.Profile81 to "p81")
    for ((mode, value) in modes) {
      assertEquals(value, mode.mpvValueFor(directOutput = false))
      assertEquals(value, mode.mpvValueFor(directOutput = true))
    }
    assertEquals("auto", VulkanFrameImport.Auto.mpvValue)
  }

  @Test
  fun everyNewNativeOptionCanRemainOwnedByMpvConf() {
    for (option in listOf("ao", "audio-spdif", "android-vulkan-aimagereader-backend", "demuxer-dovi-profile7", "edition")) {
      assertEquals(setOf(option), MpvConfigOverride.resolveOptionNames(setOf(option)))
    }
    assertTrue(MpvConfigOverride.resolveOptionNames(setOf("audio_output")).containsAll(listOf("ao", "audio-spdif")))
    assertTrue("android-vulkan-aimagereader-backend" in MpvConfigOverride.resolveOptionNames(setOf("decoder")))
  }
}
