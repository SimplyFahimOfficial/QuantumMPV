/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player.clip

/** A crop rectangle in normalized source coordinates (0..1), matching ClipOverlayView's output crop. */
internal data class NormalizedCrop(
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
) {
  val isValid: Boolean
    get() = left >= 0f && top >= 0f && right <= 1f && bottom <= 1f && right > left && bottom > top
}

/** One container track as reported by the player, with the format needed to decide about burn-in. */
internal data class ContainerTrack(
  val mpvId: Int,
  val containerIndex: Int,
  val format: String?,
)

internal sealed interface ClipExportPlanResult {
  data class Ready(
    val audioStreamIndex: Int?,
    val subtitleStreamIndex: Int?,
    val startUs: Long,
    val endUs: Long,
    val crop: NormalizedCrop?,
    val subtitleDelayMs: Long,
    val audioDelayMs: Long,
  ) : ClipExportPlanResult

  data class Invalid(val reason: String) : ClipExportPlanResult

  data class UnsupportedBurnIn(val format: String, val disclosure: String) : ClipExportPlanResult
}

/**
 * Binds the user's audio/subtitle selection and overlay crop to actual container stream indexes and
 * clamped media endpoints, and reports bitmap subtitle formats that cannot be burned in with Media3.
 */
internal object ClipPayloadPlanner {
  private val bitmapFormats = setOf(
    "pgs",
    "hdmv_pgs_subtitle",
    "dvd_subtitle",
    "dvdsub",
    "dvb_subtitle",
    "xsub",
    "vobsub",
  )

  fun isBitmapSubtitle(format: String?): Boolean {
    val normalized = format?.trim()?.lowercase() ?: return false
    return normalized in bitmapFormats || normalized.contains("pgs")
  }

  fun plan(
    startMs: Long,
    endMs: Long,
    mediaDurationMs: Long,
    audioMpvId: Int?,
    subtitleMpvId: Int?,
    tracks: List<ContainerTrack>,
    crop: NormalizedCrop? = null,
    audioDelayMs: Long = 0L,
    subtitleDelayMs: Long = 0L,
  ): ClipExportPlanResult {
    if (mediaDurationMs <= 0L) return ClipExportPlanResult.Invalid("The media has no known duration")
    if (endMs <= startMs) return ClipExportPlanResult.Invalid("The clip end must come after its start")
    if (crop != null && !crop.isValid) return ClipExportPlanResult.Invalid("The crop area is outside the video frame")
    val clampedStart = startMs.coerceIn(0L, mediaDurationMs)
    val clampedEnd = endMs.coerceIn(0L, mediaDurationMs)
    if (clampedEnd <= clampedStart) return ClipExportPlanResult.Invalid("The clip range falls outside the media")

    fun indexFor(mpvId: Int?): Int? {
      if (mpvId == null || mpvId < 0) return null
      return tracks.firstOrNull { it.mpvId == mpvId }?.containerIndex
    }

    val subtitleTrack = if (subtitleMpvId != null && subtitleMpvId >= 0) {
      tracks.firstOrNull { it.mpvId == subtitleMpvId }
        ?: return ClipExportPlanResult.Invalid("The selected subtitle track is no longer available")
    } else {
      null
    }
    val audioTrack = if (audioMpvId != null && audioMpvId >= 0) {
      tracks.firstOrNull { it.mpvId == audioMpvId }
        ?: return ClipExportPlanResult.Invalid("The selected audio track is no longer available")
    } else {
      null
    }
    if (subtitleTrack != null && isBitmapSubtitle(subtitleTrack.format)) {
      return ClipExportPlanResult.UnsupportedBurnIn(
        format = subtitleTrack.format ?: "bitmap",
        disclosure = "This subtitle is a bitmap subtitle (${subtitleTrack.format}) and cannot be burned into the exported clip. Turn it off or choose a text subtitle before exporting.",
      )
    }
    return ClipExportPlanResult.Ready(
      audioStreamIndex = audioTrack?.containerIndex,
      subtitleStreamIndex = subtitleTrack?.containerIndex,
      startUs = clampedStart * 1000L,
      endUs = clampedEnd * 1000L,
      crop = crop,
      subtitleDelayMs = subtitleDelayMs,
      audioDelayMs = audioDelayMs,
    )
  }
}

/** Reads embedded text subtitle cues with bounded input and cooperative cancellation. */
internal object EmbeddedCueLoader {
  const val MAX_BYTES = 4L * 1024 * 1024
  const val MAX_CUES = 20_000

  sealed interface Result {
    data class Loaded(val cues: List<ClipCue>) : Result

    data class Rejected(val reason: String) : Result
  }

  fun load(
    format: String?,
    readBytes: (maxBytes: Long) -> ByteArray?,
    delayMs: Long = 0L,
    isCancelled: () -> Boolean = { false },
  ): Result {
    if (isCancelled()) return Result.Rejected("Cancelled")
    if (format == null || format.lowercase() in setOf("pgs", "hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle")) {
      return Result.Rejected("Embedded bitmap subtitles cannot be loaded as text cues")
    }
    val bytes = readBytes(MAX_BYTES) ?: return Result.Rejected("The embedded subtitle could not be read")
    if (bytes.size > MAX_BYTES) return Result.Rejected("The embedded subtitle is too large")
    if (isCancelled()) return Result.Rejected("Cancelled")
    val text = bytes.toString(Charsets.UTF_8)
    if (isCancelled()) return Result.Rejected("Cancelled")
    val trimmed = text.trimStart()
    val cues = when {
      format.lowercase() == "ass" || format.lowercase() == "ssa" || trimmed.contains("[Events]") ->
        parseAssCues(text, delayMs, isCancelled)
      else -> parseTextCues(text, delayMs)
    }
    if (isCancelled()) return Result.Rejected("Cancelled")
    if (cues.size > MAX_CUES) return Result.Rejected("The embedded subtitle has too many cues")
    return Result.Loaded(cues)
  }

  private val assTime = Regex("""^(\d+):(\d{2}):(\d{2})[.](\d{2})$""")

  private fun parseAssCues(
    text: String,
    delayMs: Long,
    isCancelled: () -> Boolean,
  ): List<ClipCue> {
    val cues = ArrayList<ClipCue>()
    var inEvents = false
    for (line in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
      if (isCancelled()) break
      val trimmed = line.trim()
      if (trimmed.startsWith("[")) {
        inEvents = trimmed.equals("[Events]", ignoreCase = true)
        continue
      }
      if (!inEvents || !trimmed.startsWith("Dialogue:")) continue
      val fields = trimmed.removePrefix("Dialogue:").split(',')
      if (fields.size < 10) continue
      val start = parseAssTime(fields[1].trim()) ?: continue
      val end = parseAssTime(fields[2].trim()) ?: continue
      val body = fields.drop(9).joinToString(",").replace(Regex("""\{[^}]*}"""), "").replace("\\N", "\n").trim()
      if (end <= start || body.isEmpty()) continue
      cues += ClipCue(start + delayMs, end + delayMs, body)
      if (cues.size > MAX_CUES) break
    }
    return cues.sortedBy { it.startMs }
  }

  private fun parseAssTime(value: String): Long? {
    val match = assTime.find(value) ?: return null
    val g = match.groupValues
    return (((g[1].toLong() * 60 + g[2].toLong()) * 60 + g[3].toLong()) * 1000) + g[4].toLong() * 10
  }
}
