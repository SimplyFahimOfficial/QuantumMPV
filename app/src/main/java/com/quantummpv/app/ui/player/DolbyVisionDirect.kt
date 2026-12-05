/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import android.media.MediaCodecList
import android.media.MediaFormat
import android.view.Surface
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.preferences.DecoderPreferences
import com.quantummpv.app.preferences.MpvConfigControlledFeatures
import com.quantummpv.app.preferences.MpvConfigOverridePolicy
import `is`.xyz.mpv.MPVLib
import java.lang.reflect.Method

/**
 * FongMi's mpv can hand Dolby Vision tracks to MediaCodec on the video SurfaceView
 * (`android-dolby-vision-output=direct`) and draw subtitles and OSD on a transparent overlay Surface. Only the
 * FongMi mpvlib has the overlay calls, so they are looked up at run time; the other builds compile against
 * libraries without them.
 *
 * Adapted from mpvRx's `DolbyVisionDirect` (39472fff7).
 */
internal object DolbyVisionDirect {
  private val attachMethod: Method? by lazy { lookup("attachOsdSurface", Surface::class.java) }
  private val detachMethod: Method? by lazy { lookup("detachOsdSurface") }

  /** True only in a FongMi build whose mpvlib actually exposes both overlay calls. */
  val isBuildSupported: Boolean
    get() = BuildConfig.MPV_SUPPORTS_DOLBY_VISION_DIRECT && attachMethod != null && detachMethod != null

  /**
   * Whether the device has a MediaCodec decoder for Dolby Vision. Without one, direct output fails decoder
   * initialisation on every retry and leaves audio with no picture (mpvRx 9ff79362). Probed once per process.
   */
  private val hasDolbyVisionDecoder: Boolean by lazy {
    runCatching {
      MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { info ->
        !info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION, ignoreCase = true) }
      }
    }.getOrDefault(false)
  }

  /** The build has the overlay calls and the device can decode Dolby Vision: the option can do something. */
  val isSupported: Boolean
    get() = isBuildSupported && hasDolbyVisionDecoder

  fun isEnabled(preferences: DecoderPreferences): Boolean = isSupported && preferences.dolbyVisionDirect.get()

  /**
   * Whether the player mounts the overlay Surface and leaves the video SurfaceView to MediaCodec: for
   * direct Dolby Vision tracks, and for every video with MediaCodec embed.
   */
  fun usesDirectOutput(preferences: DecoderPreferences): Boolean =
    isEnabled(preferences) ||
      MediaCodecEmbed.isRequested(preferences, MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.HARDWARE_DECODER))

  fun attachOsdSurface(surface: Surface) {
    attachMethod?.invoke(MPVLib, surface)
  }

  fun detachOsdSurface() {
    detachMethod?.invoke(MPVLib)
  }

  private fun lookup(
    name: String,
    vararg parameterTypes: Class<*>,
  ): Method? =
    if (!BuildConfig.MPV_SUPPORTS_DOLBY_VISION_DIRECT) {
      null
    } else {
      runCatching { MPVLib::class.java.getMethod(name, *parameterTypes) }.getOrNull()
    }
}
