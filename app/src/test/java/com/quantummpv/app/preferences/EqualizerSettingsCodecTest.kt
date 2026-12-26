/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.preferences

import com.quantummpv.app.ui.player.controls.components.sheets.EqualizerPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EqualizerSettingsCodecTest {
  @Test
  fun roundTripsBandsAndClampsOutOfRangeValues() {
    val encoded = EqualizerSettingsCodec.encodeBands(listOf(4, 2, -1, 2, 4))
    assertEquals("4,2,-1,2,4", encoded)
    assertEquals(listOf(4, 2, -1, 2, 4), EqualizerSettingsCodec.decodeBands(encoded))
    assertEquals(
      listOf(-15, 15, 0, 0, 0),
      EqualizerSettingsCodec.decodeBands("-99,99,bad"),
    )
    assertEquals(listOf(1, 0, 3, 0, 0), EqualizerSettingsCodec.decodeBands("1,bad,3"))
    assertEquals(5, EqualizerSettingsCodec.decodeBands(null).size)
  }

  @Test
  fun decodesUnknownPresetToFlatAndKeepsCustomBands() {
    assertEquals(EqualizerPreset.ROCK, EqualizerSettingsCodec.decodePreset("ROCK"))
    assertEquals(EqualizerPreset.FLAT, EqualizerSettingsCodec.decodePreset("NOPE"))
    assertEquals(EqualizerPreset.FLAT, EqualizerSettingsCodec.decodePreset(null))

    val restored =
      EqualizerSettingsCodec.decode(
        enabled = true,
        presetName = "CUSTOM",
        bandsCsv = "5,3,0,-1,-2",
        volumeBoostDb = 4,
      )
    assertTrue(restored.isEnabled)
    assertEquals(EqualizerPreset.CUSTOM, restored.currentPreset)
    assertEquals(listOf(5, 3, 0, -1, -2), restored.bandGains)
    assertEquals(4, restored.volumeBoostDb)
  }

  @Test
  fun missingBandsFallBackToPresetCurveAndBoostIsBounded() {
    val restored =
      EqualizerSettingsCodec.decode(
        enabled = false,
        presetName = "BASS_BOOST",
        bandsCsv = "",
        volumeBoostDb = 99,
      )
    assertFalse(restored.isEnabled)
    assertEquals(EqualizerPreset.BASS_BOOST, restored.currentPreset)
    assertEquals(EqualizerPreset.BASS_BOOST.gains, restored.bandGains)
    assertEquals(EqualizerSettingsCodec.MAX_BOOST_DB, restored.volumeBoostDb)
    assertEquals(0, EqualizerSettingsCodec.clampBoost(-5))
  }
}
