/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.cast

import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

// The F-Droid build carries no Google Cast SDK. These mirror the API shared code calls in src/cast.

@Suppress("UNUSED_PARAMETER")
class CastPlaybackController(
  activity: AppCompatActivity,
  currentMedia: () -> CastMediaSnapshot?,
  pauseLocal: () -> Unit,
  restoreLocal: (positionMs: Long, play: Boolean) -> Unit,
  notifyUser: (String) -> Unit,
) {
  fun start() = Unit

  fun release() = Unit
}

@Suppress("UNUSED_PARAMETER")
@Composable
fun CastPlayerButton(
  borderless: Boolean,
  buttonSize: Dp,
  onInvoked: () -> Unit = {},
  contentColor: Color? = null,
) = Unit
