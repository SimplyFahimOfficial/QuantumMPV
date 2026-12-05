/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.annotation.StringRes
import com.quantummpv.app.R
import com.quantummpv.app.domain.hdr.HdrToysProfile

/**
 * Available HDR screen output modes.
 *
 * Every mode below owns the mpv HDR/color-output state needed by its pipeline. Tone and gamut
 * mapping remain under mpv/user control rather than being overwritten by mode transitions.
 *
 * - [OFF]         — restore mpv's normal automatic SDR/HDR handling.
 * - [BT_2100_PQ]  — HDR10 hdr-toys pipeline.
 * - [BT_2100_HLG] — HLG hdr-toys pipeline.
 * - [BT_2020]     — BT.2020 hdr-toys gamut pipeline.
 * - [LINEAR]      — mpv-native gpu-next HDR path, without hdr-toys shaders.
 * - [LINEAR_PASSTHROUGH] — hdr-toys pipeline that sends PQ HDR to an HDR display.
 */
enum class HdrScreenMode(
  @StringRes val titleRes: Int,
  @StringRes val shortTitleRes: Int,
  @StringRes val descriptionRes: Int,
  val hdrToysProfile: HdrToysProfile? = null,
) {
  OFF(
    titleRes = R.string.hdr_mode_off,
    shortTitleRes = R.string.hdr_mode_off,
    descriptionRes = R.string.hdr_mode_off_description,
  ),
  BT_2100_PQ(
    titleRes = R.string.hdr_mode_bt2100_pq,
    shortTitleRes = R.string.hdr_mode_pq_short,
    descriptionRes = R.string.hdr_mode_bt2100_pq_description,
    hdrToysProfile = HdrToysProfile.BT_2100_PQ,
  ),
  BT_2100_HLG(
    titleRes = R.string.hdr_mode_bt2100_hlg,
    shortTitleRes = R.string.hdr_mode_hlg_short,
    descriptionRes = R.string.hdr_mode_bt2100_hlg_description,
    hdrToysProfile = HdrToysProfile.BT_2100_HLG,
  ),
  BT_2020(
    titleRes = R.string.hdr_mode_bt2020,
    shortTitleRes = R.string.hdr_mode_bt2020,
    descriptionRes = R.string.hdr_mode_bt2020_description,
    hdrToysProfile = HdrToysProfile.BT_2020,
  ),
  LINEAR(
    titleRes = R.string.hdr_mode_linear,
    shortTitleRes = R.string.hdr_mode_linear_short,
    descriptionRes = R.string.hdr_mode_linear_description,
  ),
  LINEAR_PASSTHROUGH(
    titleRes = R.string.hdr_mode_linear_passthrough,
    shortTitleRes = R.string.hdr_mode_linear_passthrough_short,
    descriptionRes = R.string.hdr_mode_linear_passthrough_description,
    hdrToysProfile = HdrToysProfile.LINEAR_PASSTHROUGH,
  ),
  ;

  companion object {
    val selectableModes = listOf(BT_2100_PQ, BT_2100_HLG, BT_2020, LINEAR, LINEAR_PASSTHROUGH)

    // The lightest hdr-toys profile; also works on the legacy GPU renderer.
    val defaultEnabledMode = BT_2020
  }
}

/** Whether [videoOutput] with [gpuApi] can run this mode (mpvRx ad0c1563). */
internal fun HdrScreenMode.isSupportedBy(
  videoOutput: String,
  gpuApi: String,
): Boolean =
  when (this) {
    HdrScreenMode.OFF -> true
    // These send HDR to the display itself, which only gpu-next on Vulkan can do.
    HdrScreenMode.LINEAR, HdrScreenMode.LINEAR_PASSTHROUGH -> videoOutput == "gpu-next" && gpuApi == "vulkan"
    // Astra declares more parameters than the legacy renderer accepts (SHADER_MAX_PARAMS is 16).
    HdrScreenMode.BT_2100_PQ, HdrScreenMode.BT_2100_HLG -> videoOutput == "gpu-next"
    HdrScreenMode.BT_2020 -> true
  }

/** This mode, or the one that replaces it on a renderer that cannot run it. */
internal fun HdrScreenMode.resolveForRenderer(
  videoOutput: String,
  gpuApi: String,
): HdrScreenMode = if (isSupportedBy(videoOutput, gpuApi)) this else HdrScreenMode.defaultEnabledMode

/**
 * All mpv options owned by the HDR mode controller.
 *
 * Keep this list synchronized with every mode builder below.
 */
private val HDR_OWNED_PROPERTIES =
  listOf(
    "target-colorspace-hint",
    "target-colorspace-hint-mode",
    "target-prim",
    "target-trc",
    "target-peak",
    "inverse-tone-mapping",
    "hdr-compute-peak",
    "hdr-reference-white",
    "tone-mapping-visualize",
    "glsl-shader-opts",
  )

/**
 * The brightness hdr-toys maps HDR output to: the display's desired peak, limited to the 1000 nits
 * reference_white allows. A display that reports no HDR peak gets 1000, as hdr-toys' README uses.
 */
internal fun hdrToysDisplayPeakNits(desiredMaxLuminance: Float?): Int =
  if (desiredMaxLuminance != null && desiredMaxLuminance.isFinite() && desiredMaxLuminance > HDR_REFERENCE_WHITE_NITS) {
    desiredMaxLuminance.toInt().coerceAtMost(HDR_TOYS_MAX_REFERENCE_WHITE_NITS)
  } else {
    HDR_TOYS_MAX_REFERENCE_WHITE_NITS
  }

@Suppress("DEPRECATION") // hdrCapabilities is the only source of the desired luminance before API 34.
internal fun hdrToysDisplayPeakNits(context: Context): Int =
  hdrToysDisplayPeakNits(
    runCatching {
      context
        .getSystemService(DisplayManager::class.java)
        ?.getDisplay(Display.DEFAULT_DISPLAY)
        ?.hdrCapabilities
        ?.desiredMaxLuminance
    }.getOrNull(),
  )

private const val HDR_REFERENCE_WHITE_NITS = 203
private const val HDR_TOYS_MAX_REFERENCE_WHITE_NITS = 1000

internal fun hdrScreenOutputSettings(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  displayPeakNits: Int = HDR_TOYS_MAX_REFERENCE_WHITE_NITS,
): List<Pair<String, String>> {
  val activeMode = if (pipelineReady) mode else HdrScreenMode.OFF
  val settings =
    when (activeMode) {
      HdrScreenMode.OFF -> offSettings()
      HdrScreenMode.LINEAR -> linearHdrSettings(boostSdrToHdr)
      else -> hdrToysSettings(activeMode.hdrToysProfile ?: HdrToysProfile.BT_2100_PQ, displayPeakNits)
    }

  // Defensive invariant for future modes: never allow a partial color-state profile to ship.
  check(settings.map { it.first }.toSet() == HDR_OWNED_PROPERTIES.toSet()) {
    "Incomplete HDR output settings for $activeMode"
  }
  return settings
}

private fun commonSettings(
  targetColorspaceHint: String,
  targetColorspaceHintMode: String,
  targetPrim: String,
  targetTrc: String,
  targetPeak: String,
  inverseToneMapping: String,
  hdrComputePeak: String,
  shaderOptions: String,
): List<Pair<String, String>> =
  listOf(
    "target-colorspace-hint" to targetColorspaceHint,
    "target-colorspace-hint-mode" to targetColorspaceHintMode,
    "target-prim" to targetPrim,
    "target-trc" to targetTrc,
    "target-peak" to targetPeak,
    "inverse-tone-mapping" to inverseToneMapping,
    "hdr-compute-peak" to hdrComputePeak,
    "hdr-reference-white" to "203",
    "tone-mapping-visualize" to "no",
    "glsl-shader-opts" to shaderOptions,
  )

private fun offSettings(): List<Pair<String, String>> =
  commonSettings(
    targetColorspaceHint = "auto",
    targetColorspaceHintMode = "target",
    targetPrim = "auto",
    targetTrc = "auto",
    targetPeak = "auto",
    inverseToneMapping = "no",
    hdrComputePeak = "auto",
    shaderOptions = "",
  )

private fun hdrToysSettings(
  profile: HdrToysProfile,
  displayPeakNits: Int,
): List<Pair<String, String>> =
  commonSettings(
    // hdr-toys owns transfer/gamut/tone processing in GLSL, and target-prim/target-trc match its
    // output so mpv converts nothing. Only an HDR output profile hints its PQ result to the
    // display; the others must not get a second HDR output transform from gpu-next.
    targetColorspaceHint = if (profile.outputsHdr) "yes" else "no",
    targetColorspaceHintMode = "target",
    targetPrim = profile.targetPrim,
    targetTrc = profile.targetTrc,
    targetPeak = "auto",
    inverseToneMapping = "no",
    hdrComputePeak = "no",
    shaderOptions = profile.shaderOptionsValue(displayPeakNits),
  )

private fun linearHdrSettings(boostSdrToHdr: Boolean): List<Pair<String, String>> =
  commonSettings(
    // Preserve the existing mpv-native HDR rendering policy, but reset every target value that a
    // previous PQ/HLG/BT.2020 mode may have overridden. Without these resets Linear HDR depends on
    // mode history and can keep rendering with stale primaries/TRC after the UI says Linear.
    targetColorspaceHint = "yes",
    targetColorspaceHintMode = "target",
    targetPrim = "auto",
    targetTrc = "auto",
    targetPeak = "auto",
    inverseToneMapping = if (boostSdrToHdr) "yes" else "no",
    hdrComputePeak = "yes",
    shaderOptions = "",
  )

/** Apply HDR settings as mpv init-time options (before playback starts). */
fun applyHdrScreenOutputOptions(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  displayPeakNits: Int,
) {
  hdrScreenOutputSettings(mode, pipelineReady, boostSdrToHdr, displayPeakNits).forEach { (property, value) ->
    PlaybackSession.setOptionString(property, value)
  }
}

/**
 * Apply HDR settings during active playback.
 *
 * The settings list is complete for every mode, so OFF/Linear/PQ/HLG/BT.2020 transitions are
 * idempotent and independent of their previous state. gpu-next marks these options UPDATE_VIDEO,
 * therefore property writes trigger the renderer to rebuild its video output state.
 */
fun applyHdrScreenOutputProperties(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  displayPeakNits: Int,
) {
  hdrScreenOutputSettings(mode, pipelineReady, boostSdrToHdr, displayPeakNits).forEach { (property, value) ->
    PlaybackSession.setPropertyString(property, value)
  }
}
