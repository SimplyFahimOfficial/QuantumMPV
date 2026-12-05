/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import dev.vivvvek.seeker.Segment
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChapterNode(
  val time: Float,
  val title: String,
) {
  fun toSegment(): Segment = Segment(title, time)
}

@Serializable
data class TrackNode(
  val id: Int,
  val type: String,
  @SerialName("src-id") val srcId: Long? = null,
  val title: String? = null,
  val lang: String? = null,
  val image: Boolean? = null,
  @SerialName("albumart") val albumArt: Boolean? = null,
  val default: Boolean? = null,
  val forced: Boolean? = null,
  val dependent: Boolean? = null,
  @SerialName("visual-impaired") val visualImpaired: Boolean? = null,
  @SerialName("hearing-impaired") val hearingImpaired: Boolean? = null,
  @SerialName("hls-bitrate") val hlsBitrate: Long? = null,
  @SerialName("program-id") val programId: Long? = null,
  @SerialName("program-ids") val programIds: List<Long>? = null,
  val selected: Boolean? = null,
  @SerialName("main-selection") val mainSelection: Long? = null,
  val external: Boolean? = null,
  @SerialName("external-filename") val externalFilename: String? = null,
  val codec: String? = null,
  @SerialName("codec-desc") val codecDesc: String? = null,
  @SerialName("codec-profile") val codecProfile: String? = null,
  @SerialName("ff-index") val ffIndex: Long? = null,
  val decoder: String? = null,
  @SerialName("decoder-desc") val decoderDesc: String? = null,
  @SerialName("demux-w") val demuxW: Long? = null,
  @SerialName("demux-h") val demuxH: Long? = null,
  @SerialName("demux-crop-x") val demuxCropX: Long? = null,
  @SerialName("demux-crop-y") val demuxCropY: Long? = null,
  @SerialName("demux-crop-w") val demuxCropW: Long? = null,
  @SerialName("demux-crop-h") val demuxCropH: Long? = null,
  @SerialName("demux-channel-count") val demuxChannelCount: Long? = null,
  @SerialName("demux-channels") val demuxChannels: String? = null,
  @SerialName("demux-samplerate") val demuxSampleRate: Long? = null,
  @SerialName("demux-fps") val demuxFps: Double? = null,
  @SerialName("demux-bitrate") val demuxBitrate: Long? = null,
  @SerialName("demux-rotation") val demuxRotation: Long? = null,
  @SerialName("demux-par") val demuxPar: Double? = null,
  @SerialName("format-name") val formatName: String? = null,
  @SerialName("audio-channels") val audioChannels: Long? = null,
  @SerialName("replaygain-track-peak") val replayGainTrackPeak: Double? = null,
  @SerialName("replaygain-track-gain") val replayGainTrackGain: Double? = null,
  @SerialName("replaygain-album-peak") val replayGainAlbumPeak: Double? = null,
  @SerialName("replaygain-album-gain") val replayGainAlbumGain: Double? = null,
  @SerialName("dolby-vision-profile") val dolbyVisionProfile: Long? = null,
  @SerialName("dolby-vision-level") val dolbyVisionLevel: Long? = null,
  val metadata: Map<String, String?>? = null,
  /** Set for quality entries built from mpv's edition-list (HLS variants and MPEG-TS programs). */
  val editionIndex: Int? = null,
  /** Generation when an edition quality row was built; never apply a stale row to a new file. */
  val editionGeneration: Long? = null,
) {
  val isAudio = type == "audio"
  val isVideo = type == "video"
  val isAlbumArtwork = albumArt == true || image == true
  val isSubtitle = type == "sub"
  val isSelected = selected == true

  val effectiveBitrate: Long?
    get() = demuxBitrate?.takeIf { it > 0L } ?: hlsBitrate?.takeIf { it > 0L }

  val effectiveProgramIds: List<Long>
    get() = programIds?.takeIf { it.isNotEmpty() } ?: listOfNotNull(programId)

  val effectiveTitle: String?
    get() =
      title?.takeIf { it.isNotBlank() }
        ?: metadata?.entries?.firstOrNull { it.key.equals("title", ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }
        ?: metadata?.entries?.firstOrNull { it.key.equals("handler_name", ignoreCase = true) }?.value?.takeIf { it.isNotBlank() && !it.contains("handler", ignoreCase = true) }

  val effectiveLang: String?
    get() =
      lang?.takeIf { it.isNotBlank() }
        ?: metadata?.entries?.firstOrNull { it.key.equals("language", ignoreCase = true) || it.key.equals("lang", ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }

  val ytdlFormatId: String?
    get() =
      YTDL_FORMAT_ID_REGEX.find(effectiveTitle.orEmpty())?.groupValues?.getOrNull(1)
        ?: YTDL_MUXED_FORMAT_ID_REGEX.find(effectiveTitle.orEmpty())?.groupValues?.getOrNull(1)
}

/** One entry of mpv's `edition-list`; `id` is the value the `edition` property takes. */
@Serializable
data class EditionNode(
  val id: Long? = null,
  val title: String? = null,
)

/**
 * mpv exposes HLS variants and MPEG-TS programs as editions and lists only the selected one's
 * tracks, so the other qualities appear nowhere else (mpvRx 19851bc3). Highest bitrate first.
 */
internal fun editionQualityTracks(
  editions: List<EditionNode>,
  activeEdition: Int?,
  generation: Long = 0L,
): List<TrackNode> {
  if (editions.size <= 1) return emptyList()
  return editions
    .mapIndexed { index, edition ->
      val editionIndex = edition.id?.toInt() ?: index
      TrackNode(
        id = -(editionIndex + 1),
        type = "video",
        title = edition.title?.takeIf(String::isNotBlank) ?: "#${editionIndex + 1}",
        hlsBitrate = editionBitrate(edition.title),
        selected = editionIndex == activeEdition,
        editionIndex = editionIndex,
        editionGeneration = generation,
      )
    }.sortedByDescending { it.hlsBitrate ?: 0L }
}

/** mpv titles a variant without a name "Bitrate: 800 kbps" or "Bitrate: 2.500 Mbps". */
private fun editionBitrate(title: String?): Long? {
  val match = EDITION_BITRATE_REGEX.find(title.orEmpty()) ?: return null
  val value = match.groupValues[1].toDoubleOrNull() ?: return null
  val factor = if (match.groupValues[2].equals("Mbps", ignoreCase = true)) 1_000_000L else 1_000L
  return (value * factor).toLong().takeIf { it > 0L }
}

private val EDITION_BITRATE_REGEX = Regex("""Bitrate:\s*([\d.]+)\s*(kbps|Mbps)""", RegexOption.IGNORE_CASE)
private val YTDL_FORMAT_ID_REGEX = Regex("""^\s*([^\s]+)\s+-\s+""")
private val YTDL_MUXED_FORMAT_ID_REGEX = Regex("""(?:^|\s)muxed-([^\s]+)(?:\s|$)""")
