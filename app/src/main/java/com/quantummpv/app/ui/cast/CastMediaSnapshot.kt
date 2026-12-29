/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.cast

import android.net.Uri

data class CastMediaSnapshot(
  val source: Uri,
  val title: String,
  val mimeType: String?,
  val durationMs: Long,
  val positionMs: Long,
  val isPlaying: Boolean,
)
