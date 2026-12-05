/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.preferences

import com.quantummpv.app.domain.anime4k.Anime4KManager
import com.quantummpv.app.preferences.preference.PreferenceStore
import com.quantummpv.app.preferences.preference.getEnum
import com.quantummpv.app.ui.player.Debanding
import com.quantummpv.app.ui.player.HdrScreenMode

class DecoderPreferences(
  preferenceStore: PreferenceStore,
) {
  val profile = preferenceStore.getString("mpv_profile", "fast")
  val tryHWDecoding = preferenceStore.getBoolean("try_hw_dec", true)
  val gpuNext = preferenceStore.getBoolean("gpu_next")
  val useVulkan = preferenceStore.getBoolean("use_vulkan", false)
  val hdrScreenOutput = preferenceStore.getBoolean("hdr_screen_output", false)

  /** FongMi build only: let MediaCodec render Dolby Vision directly, with subtitles on an overlay. Off by default. */
  val dolbyVisionDirect = preferenceStore.getBoolean("dolby_vision_direct", false)

  /**
   * FongMi build only: MediaCodec draws frames straight to the screen (vo=mediacodec_embed).
   * Experimental and off by default: shaders, HDR modes, filters and live glass do not apply to it.
   */
  val mediaCodecEmbed = preferenceStore.getBoolean("mediacodec_embed", false)
  val vulkanFrameImport = preferenceStore.getEnum("vulkan_frame_import", VulkanFrameImport.Auto)
  val doviProfile7 = preferenceStore.getEnum("dovi_profile7", DolbyVisionProfile7.Automatic)

  /** FongMi build only: GPU motion interpolation. Off by default; target 0 follows the display. */
  val motionInterpolation = preferenceStore.getBoolean("motion_interpolation_enabled", false)
  val motionInterpolationTargetFps = preferenceStore.getInt("motion_interpolation_target_fps", 0)

  val hdrScreenMode = preferenceStore.getEnum("hdr_screen_mode", HdrScreenMode.OFF)
  val lastHdrMode = preferenceStore.getEnum("hdr_last_selected_mode", HdrScreenMode.BT_2020)

  /** Boost SDR content into the HDR range when using the Linear HDR pipeline. */
  val boostSdrToHdr = preferenceStore.getBoolean("boost_sdr_to_hdr", true)
  val useYUV420P = preferenceStore.getBoolean("use_yuv420p", false)

  val debanding = preferenceStore.getEnum("debanding", Debanding.None)
  val debandIterations = preferenceStore.getInt("deband_iterations", 1)
  val debandThreshold = preferenceStore.getInt("deband_threshold", 48)
  val debandRange = preferenceStore.getInt("deband_range", 16)
  val debandGrain = preferenceStore.getInt("deband_grain", 32)

  val brightnessFilter = preferenceStore.getInt("filter_brightness")
  val saturationFilter = preferenceStore.getInt("filter_saturation")
  val gammaFilter = preferenceStore.getInt("filter_gamma")
  val contrastFilter = preferenceStore.getInt("filter_contrast")
  val hueFilter = preferenceStore.getInt("filter_hue")
  val sharpnessFilter = preferenceStore.getInt("filter_sharpness")

  /** User saved filter presets, offered next to the built in `FilterPreset` entries. */
  val customFilterPresets =
    preferenceStore.getObject(
      key = "filter_custom_presets",
      defaultValue = emptyList<CustomFilterPreset>(),
      serializer = { presets -> CustomFilterPreset.encodeAll(presets) },
      deserializer = { stored -> CustomFilterPreset.decodeAll(stored) },
    )

  // Anime4K Preferences
  val enableAnime4K = preferenceStore.getBoolean("enable_anime4k", false)
  val anime4kMode = preferenceStore.getString("anime4k_mode", "OFF")
  val anime4kQuality = preferenceStore.getEnum("anime4k_quality", Anime4KManager.DEFAULT_QUALITY)
  val anime4kIn4k = preferenceStore.getBoolean("anime4k_in_4k", false)
  val anime4kDarken = preferenceStore.getBoolean("anime4k_darken", false)
  val anime4kThin = preferenceStore.getBoolean("anime4k_thin", false)
  val anime4kDeblur = preferenceStore.getBoolean("anime4k_deblur", false)
}
