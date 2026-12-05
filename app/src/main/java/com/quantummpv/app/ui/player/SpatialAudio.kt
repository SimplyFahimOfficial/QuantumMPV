/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import com.quantummpv.app.preferences.AudioChannels

/**
 * Stereo widening, the "Spatial audio" switch (mpvRx 883f2acc). Each channel loses a little of the
 * other one, which moves sounds outward on headphones and small speakers.
 *
 * The filter is a fixed two-channel mix, so on anything but a stereo source it would throw channels
 * away (the centre of a 5.1 film is its dialogue). [applies] is therefore checked by the playback
 * session itself on every audio change, also while no player screen exists.
 */
internal object SpatialAudio {
  const val LABEL = "quantummpv-spatial"
  const val FILTER = "@$LABEL:lavfi=[pan=stereo|c0=0.85*c0-0.15*c1|c1=0.85*c1-0.15*c0]"

  /** The decoder's channel count; a change means another track or file. */
  const val CHANNEL_COUNT_PROPERTY = "audio-params/channel-count"

  fun applies(
    enabled: Boolean,
    channels: AudioChannels,
    sourceChannelCount: Int?,
    audioChannelsOption: String?,
    audioFormats: List<String?>,
  ): Boolean =
    enabled &&
      sourceChannelCount == 2 &&
      channels != AudioChannels.Mono &&
      audioChannelsOption != "mono" &&
      // Encoded passthrough must reach the receiver unchanged.
      audioFormats.none { it?.startsWith("spdif") == true }

  /** [af] as the app wants to write it, with the widening filter kept last when it applies. */
  fun withFilter(
    af: String,
    applies: Boolean,
  ): String = if (applies && "@$LABEL:" !in af) listOf(af, FILTER).filter { it.isNotBlank() }.joinToString(",") else af

  fun isIn(af: String?): Boolean = af?.contains("@$LABEL:") == true
}
