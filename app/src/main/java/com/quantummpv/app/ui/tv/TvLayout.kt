/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.tv

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.quantummpv.app.utils.device.DeviceFormFactor

// Only the two symbols the theme/UI kit shares with the TV remote work. The rest of mpvRx's TvLayout.kt arrives with it.

/** Android TV, Google TV and Fire TV: television UI mode or leanback hardware. */
@Composable
@ReadOnlyComposable
internal fun isTelevision(): Boolean = DeviceFormFactor.isTelevision(LocalContext.current)

/**
 * Overscan-safe margins from the Android TV design guidelines: 5% of the 960x540dp frame every TV
 * reports, so nothing focusable or readable sits where older sets crop the picture. Backgrounds
 * still run to the screen edge; only content is inset.
 */
internal object TvSafeArea {
  val Horizontal: Dp = 48.dp
  val Vertical: Dp = 27.dp
  val Padding: PaddingValues = PaddingValues(horizontal = Horizontal, vertical = Vertical)
}
