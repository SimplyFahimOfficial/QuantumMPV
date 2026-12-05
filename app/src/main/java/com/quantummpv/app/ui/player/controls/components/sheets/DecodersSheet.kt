/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.controls.components.sheets

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.R
import com.quantummpv.app.presentation.components.PlayerSheet
import com.quantummpv.app.ui.player.Decoder
import com.quantummpv.app.ui.player.MediaCodecEmbed
import com.quantummpv.app.ui.player.MotionUiState
import com.quantummpv.app.ui.player.PlaybackSession
import com.quantummpv.app.ui.player.RendererBackendPolicy

@Composable
fun DecodersSheet(
  selectedDecoder: Decoder,
  onSelect: (Decoder) -> Unit,
  onDismissRequest: () -> Unit,
  /** FongMi build only: the GPU motion interpolation switch; null hides the row. */
  motion: MotionUiState? = null,
  onToggleMotion: () -> Unit = {},
) {
  val gpuApi by PlaybackSession.propString["gpu-api"].collectAsState()
  val isVulkanActive = gpuApi == "vulkan"
  val directMediaCodecAllowed =
    RendererBackendPolicy.canUseDirectMediaCodec(
      usesVulkan = isVulkanActive,
      buildSupportsMediaCodecVulkan = BuildConfig.MPV_SUPPORTS_MEDIACODEC_VULKAN,
    )

  // MediaCodec's own output only takes frames decoded without a copy.
  val videoOutput by PlaybackSession.propString["current-vo"].collectAsState()
  val directOutput = videoOutput == MediaCodecEmbed.VO

  PlayerSheet(onDismissRequest) {
    LazyColumn {
      items(Decoder.entries.minusElement(Decoder.Auto), key = { it.name }) { decoder ->
        AudioTrackRow(
          title = stringResource(R.string.player_sheets_decoder_formatted, decoder.title, decoder.value),
          isSelected = selectedDecoder == decoder,
          enabled = if (directOutput) decoder == Decoder.HWPlus else decoder != Decoder.HWPlus || directMediaCodecAllowed,
          onClick = { onSelect(decoder) },
        )
      }
      if (motion != null) {
        item(key = "motion") {
          val reason = motion.availability.messageRes?.takeIf { motion.enabled || motion.availability.blocksEnabling }
          AudioTrackRow(
            title = stringResource(R.string.motion_title),
            isSelected = motion.running,
            onClick = onToggleMotion,
            details = reason?.let { stringResource(it) },
          )
        }
      }
    }
  }
}
