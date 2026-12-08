/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.preferences

import androidx.annotation.StringRes
import com.quantummpv.app.R

/** FongMi's MediaCodec-to-Vulkan import path. Auto retains the backend's device fallback. */
enum class VulkanFrameImport(
  @StringRes val titleRes: Int,
  val mpvValue: String,
) {
  Auto(R.string.pref_decoder_vulkan_import_auto, "auto"),
  Direct(R.string.pref_decoder_vulkan_import_direct, "direct"),
  Compute(R.string.pref_decoder_vulkan_import_compute, "compute"),
  Fragment(R.string.pref_decoder_vulkan_import_fragment, "fragment"),
}

/** Adapted from mpvRx a064c699; Automatic preserves QuantumMPV's existing conversion policy. */
enum class DolbyVisionProfile7(
  @StringRes val titleRes: Int,
  private val mpvValue: String?,
) {
  Automatic(R.string.pref_decoder_dovi_p7_auto, null),
  Preserve(R.string.pref_decoder_dovi_p7_preserve, "preserve"),
  Hdr10(R.string.pref_decoder_dovi_p7_hdr10, "hdr10"),
  Profile81(R.string.pref_decoder_dovi_p7_p81, "p81"),
  ;

  fun mpvValueFor(directOutput: Boolean): String = mpvValue ?: if (directOutput) "p81" else "preserve"
}
