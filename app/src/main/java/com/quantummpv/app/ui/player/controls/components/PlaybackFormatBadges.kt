/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.controls.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.quantummpv.app.preferences.AppearancePreferences
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.ui.player.PlaybackSession
import org.koin.compose.koinInject

/**
 * Short labels for what is playing: resolution, video codec, HDR, audio codec and channels (mpvRx
 * 34e4029d). Text only, from mpv's own properties; upstream's SVG logos and their artwork license are
 * not needed for this.
 */
internal fun playbackFormatBadges(
  width: Int?,
  height: Int?,
  videoCodec: String?,
  gamma: String?,
  colorMatrix: String?,
  audioCodec: String?,
  channelCount: Int?,
): List<String> =
  buildList {
    resolutionLabel(width, height)?.let(::add)
    videoCodecLabel(videoCodec)?.let(::add)
    hdrLabel(gamma, colorMatrix)?.let(::add)
    audioCodecLabel(audioCodec)?.let(::add)
    channelsLabel(channelCount)?.let(::add)
  }

private fun resolutionLabel(
  width: Int?,
  height: Int?,
): String? {
  if (width == null || height == null || width <= 0 || height <= 0) return null
  // The shorter side names the format, so portrait video is labelled like its landscape original.
  val lines = minOf(width, height)
  val long = maxOf(width, height)
  return when {
    long >= 7000 || lines >= 4000 -> "8K"
    long >= 3400 || lines >= 2000 -> "4K"
    long >= 2400 || lines >= 1400 -> "1440p"
    long >= 1800 || lines >= 1000 -> "1080p"
    long >= 1200 || lines >= 700 -> "720p"
    else -> "SD"
  }
}

private fun videoCodecLabel(codec: String?): String? =
  when (codec?.lowercase()) {
    null, "" -> null
    "hevc", "h265" -> "HEVC"
    "h264", "avc" -> "H.264"
    "av1" -> "AV1"
    "vp9" -> "VP9"
    "vp8" -> "VP8"
    "mpeg2video" -> "MPEG-2"
    "mpeg4" -> "MPEG-4"
    "vc1" -> "VC-1"
    "mjpeg", "png", "jpeg" -> null
    else -> codec.uppercase()
  }

private fun hdrLabel(
  gamma: String?,
  colorMatrix: String?,
): String? =
  when {
    colorMatrix.equals("dolbyvision", ignoreCase = true) -> "Dolby Vision"
    gamma.equals("pq", ignoreCase = true) -> "HDR10"
    gamma.equals("hlg", ignoreCase = true) -> "HLG"
    else -> null
  }

private fun audioCodecLabel(codec: String?): String? =
  when (codec?.lowercase()) {
    null, "" -> null
    "aac" -> "AAC"
    "ac3" -> "Dolby Digital"
    "eac3" -> "Dolby Digital+"
    "truehd" -> "TrueHD"
    "dts" -> "DTS"
    "flac" -> "FLAC"
    "opus" -> "Opus"
    "vorbis" -> "Vorbis"
    "mp3" -> "MP3"
    "alac" -> "ALAC"
    else -> if (codec.startsWith("pcm", ignoreCase = true)) "PCM" else codec.uppercase()
  }

private fun channelsLabel(count: Int?): String? =
  when (count) {
    null, 0 -> null
    1 -> "Mono"
    2 -> "Stereo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "${count}ch"
  }

/** The badges below the title, when "Format badges" is on (off by default). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackFormatBadgeRow(modifier: Modifier = Modifier) {
  val show by koinInject<AppearancePreferences>().showMediaFormatBadges.collectAsState()
  if (!show) return
  val width by PlaybackSession.propInt["video-params/w"].collectAsStateWithLifecycle()
  val height by PlaybackSession.propInt["video-params/h"].collectAsStateWithLifecycle()
  val videoCodec by PlaybackSession.propString["current-tracks/video/codec"].collectAsStateWithLifecycle()
  val gamma by PlaybackSession.propString["video-params/gamma"].collectAsStateWithLifecycle()
  val colorMatrix by PlaybackSession.propString["video-params/colormatrix"].collectAsStateWithLifecycle()
  val audioCodec by PlaybackSession.propString["current-tracks/audio/codec"].collectAsStateWithLifecycle()
  val channels by PlaybackSession.propInt["audio-params/channel-count"].collectAsStateWithLifecycle()
  val badges =
    remember(width, height, videoCodec, gamma, colorMatrix, audioCodec, channels) {
      playbackFormatBadges(width, height, videoCodec, gamma, colorMatrix, audioCodec, channels)
    }
  if (badges.isEmpty()) return
  FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    badges.forEach { label ->
      PlayerGlassSurface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
      }
    }
  }
}
