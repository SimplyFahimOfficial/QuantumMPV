/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.preferences

import com.quantummpv.app.ui.player.controls.components.sheets.EQ_MAX_DB
import com.quantummpv.app.ui.player.controls.components.sheets.EQ_MIN_DB
import com.quantummpv.app.ui.player.controls.components.sheets.EqualizerPreset
import com.quantummpv.app.ui.player.controls.components.sheets.EqualizerState

/** Encodes the equalizer state for the existing AudioPreferences keys with bounded decoding. */
object EqualizerSettingsCodec {
  const val BAND_COUNT = 5
  const val MAX_BOOST_DB = 10

  fun encodeBands(gains: List<Int>): String =
    gains.take(BAND_COUNT).joinToString(",")

  fun decodeBands(
    csv: String?,
    fallback: List<Int> = List(BAND_COUNT) { 0 },
  ): List<Int> {
    // A bad entry keeps its slot, so the bands after it do not shift down.
    val parsed = csv.orEmpty().split(',').map { it.trim().toIntOrNull() }
    return List(BAND_COUNT) { index ->
      (parsed.getOrNull(index) ?: fallback.getOrElse(index) { 0 }).coerceIn(EQ_MIN_DB, EQ_MAX_DB)
    }
  }

  fun decodePreset(name: String?): EqualizerPreset =
    EqualizerPreset.entries.firstOrNull { it.name == name } ?: EqualizerPreset.FLAT

  fun clampBoost(db: Int): Int = db.coerceIn(0, MAX_BOOST_DB)

  fun decode(
    enabled: Boolean,
    presetName: String?,
    bandsCsv: String?,
    volumeBoostDb: Int,
  ): EqualizerState {
    val preset = decodePreset(presetName)
    return EqualizerState(
      isEnabled = enabled,
      currentPreset = preset,
      bandGains = decodeBands(bandsCsv, preset.gains),
      volumeBoostDb = clampBoost(volumeBoostDb),
    )
  }
}
