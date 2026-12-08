/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import com.quantummpv.app.BuildConfig
import com.quantummpv.app.preferences.DecoderPreferences

/**
 * `vo=mediacodec_embed`: MediaCodec draws decoded frames straight to the video Surface and mpv's
 * renderer is skipped (mpvRx 8c388a23, 0bdd6f33). It is the output with the least GPU work, and the
 * one a Dolby Vision track uses with direct output. Only hardware decoding without a copy can feed
 * it, and shaders, HDR modes, video filters, live glass and motion interpolation never reach the
 * picture. Subtitles and OSD need FongMi's overlay Surface, so the setting exists in that build only.
 */
internal object MediaCodecEmbed {
  const val VO = "mediacodec_embed"

  /** mpvlib 1.1.8.4+: where the host must place the video Surface of this output. */
  const val VIDEO_RECT_PROPERTY = "android-video-rect"

  /** The build can show subtitles over direct output; without that the setting is not offered. */
  val isBuildSupported: Boolean
    get() = BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS && DolbyVisionDirect.isBuildSupported

  /** Whether a new mpv core starts on this output. */
  fun isRequested(
    buildSupported: Boolean,
    enabled: Boolean,
    hardwareDecoding: Boolean,
    decoderOwnedByMpvConf: Boolean,
  ): Boolean = buildSupported && enabled && hardwareDecoding && !decoderOwnedByMpvConf

  fun isRequested(
    preferences: DecoderPreferences,
    decoderOwnedByMpvConf: Boolean,
  ): Boolean = isRequested(isBuildSupported, preferences.mediaCodecEmbed.get(), preferences.tryHWDecoding.get(), decoderOwnedByMpvConf)

  /** Whether the running output is MediaCodec's own: this setting, or a Dolby Vision track on direct output. */
  fun isActive(): Boolean = PlaybackSession.getPropertyString("current-vo") == VO

  /**
   * The output a Surface gets. Only the player's own SurfaceView can show direct output and gives
   * it the subtitle overlay; the mini player, an external display and the glass texture use the GPU.
   */
  fun outputFor(
    desiredVideoOutput: String,
    hostsDirectOutput: Boolean,
  ): String = if (desiredVideoOutput == VO && !hostsDirectOutput) "gpu" else desiredVideoOutput
}

/** `android-video-rect` ("w:h:left:top:right:bottom"): the video bounds within a w*h viewport. */
internal data class MpvVideoRect(
  val viewportWidth: Int,
  val viewportHeight: Int,
  val left: Int,
  val top: Int,
  val right: Int,
  val bottom: Int,
) {
  /** Size and position of the video view in a [width] x [height] container. */
  data class Placement(
    val width: Int,
    val height: Int,
    val left: Int,
    val top: Int,
  )

  fun placementIn(
    width: Int,
    height: Int,
  ): Placement? {
    if (width <= 0 || height <= 0) return null
    val sx = width.toDouble() / viewportWidth
    val sy = height.toDouble() / viewportHeight

    fun coord(
      value: Int,
      scale: Double,
    ) = Math.round(value * scale).coerceIn(-MAX_COORD, MAX_COORD).toInt()

    val scaledLeft = coord(left, sx)
    val scaledTop = coord(top, sy)
    val placedWidth = coord(right, sx) - scaledLeft
    val placedHeight = coord(bottom, sy) - scaledTop
    if (placedWidth <= 0 || placedHeight <= 0) return null
    return Placement(placedWidth, placedHeight, scaledLeft, scaledTop)
  }

  companion object {
    // Far beyond any usable zoom, but inside View's measurable size.
    private const val MAX_COORD = 1L shl 22

    fun parse(value: String?): MpvVideoRect? {
      val parts = value?.split(':')?.map { it.toIntOrNull() ?: return null } ?: return null
      if (parts.size != 6) return null
      return MpvVideoRect(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5]).takeIf {
        it.viewportWidth > 0 && it.viewportHeight > 0 && it.right > it.left && it.bottom > it.top
      }
    }
  }
}
