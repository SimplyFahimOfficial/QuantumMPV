/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player.clip

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import okio.buffer
import okio.source
import java.io.File

/** One subtitle line set, shown from [startMs] until [endMs]. */
internal data class ClipCue(
  val startMs: Long,
  val endMs: Long,
  val text: String,
)

private val TIMING =
  Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""")
private val TAGS = Regex("""<[^>]*>|\{\\[^}]*}""")
private const val MAX_CUES = 20_000
private const val MAX_SUBTITLE_BYTES = 4L * 1024 * 1024

/** SRT and WebVTT cues, tags removed, with [delayMs] added (mpv's sub-delay). Other formats give no cues. */
internal fun parseTextCues(
  text: String,
  delayMs: Long = 0,
): List<ClipCue> {
  val cues = ArrayList<ClipCue>()
  val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
  var index = 0
  while (index < lines.size && cues.size < MAX_CUES) {
    val match = TIMING.find(lines[index])
    index++
    if (match == null) continue
    val body = StringBuilder()
    while (index < lines.size && lines[index].isNotBlank()) {
      if (body.isNotEmpty()) body.append('\n')
      body.append(TAGS.replace(lines[index], ""))
      index++
    }
    val g = match.groupValues
    fun ms(h: String, m: String, s: String, f: String) =
      ((h.ifEmpty { "0" }.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').toLong()
    val start = ms(g[1], g[2], g[3], g[4]) + delayMs
    val end = ms(g[5], g[6], g[7], g[8]) + delayMs
    val cueText = body.toString().trim()
    if (end > start && cueText.isNotEmpty()) cues += ClipCue(start, end, cueText)
  }
  return cues.sortedBy { it.startMs }
}

/** Every cue showing at [positionMs], overlapping cues joined top to bottom. */
internal fun cuesAt(
  cues: List<ClipCue>,
  positionMs: Long,
): String = CueIndex(cues).at(positionMs)

/**
 * Cue lookup for every exported frame in O(log n + shown): a binary search on start times, then a walk back that stops
 * once no earlier cue can still be showing ([reachEnd] is the latest end among cues up to each index).
 */
internal class CueIndex(
  cues: List<ClipCue>,
) {
  private val sorted = cues.sortedBy { it.startMs }
  private val reachEnd = LongArray(sorted.size)

  init {
    var reach = Long.MIN_VALUE
    sorted.forEachIndexed { i, cue ->
      reach = maxOf(reach, cue.endMs)
      reachEnd[i] = reach
    }
  }

  fun at(positionMs: Long): String {
    var low = 0
    var high = sorted.size
    while (low < high) {
      val mid = (low + high) ushr 1
      if (sorted[mid].startMs <= positionMs) low = mid + 1 else high = mid
    }
    val shown = ArrayList<ClipCue>(2)
    var i = low - 1
    while (i >= 0 && reachEnd[i] > positionMs) {
      if (sorted[i].endMs > positionMs) shown += sorted[i]
      i--
    }
    return shown.asReversed().joinToString("\n") { it.text }
  }
}

/** An external subtitle Clip can burn in: where it is read from (a path or a document URI) and its file name. */
data class ClipSubtitleSource(
  val source: String,
  val name: String,
)

/**
 * The selected external subtitle as Clip sees it, or null unless it is SRT or WebVTT. A document picked through the
 * system picker reaches mpv as a one-shot `fd://` path; [documentUri] maps it back to the document, whose
 * [displayName] gives the format, because a document URI usually carries no file extension.
 */
internal fun clipSubtitleSource(
  mpvPath: String?,
  documentUri: (String) -> String?,
  displayName: (String) -> String?,
): ClipSubtitleSource? {
  val path = mpvPath?.takeIf { it.isNotBlank() } ?: return null
  val source = documentUri(path) ?: path
  val name = (if (source.startsWith("content://")) displayName(source) else null) ?: source.substringAfterLast('/').substringBefore('?')
  val lower = name.lowercase()
  return ClipSubtitleSource(source, name).takeIf { lower.endsWith(".srt") || lower.endsWith(".vtt") }
}

/** The cues of [subtitle], or null when it cannot be read, is over 4 MB or holds none; the export then fails. */
internal fun loadClipCues(
  context: Context,
  subtitle: ClipSubtitleSource,
  delayMs: Long,
): List<ClipCue>? =
  runCatching {
    val source = subtitle.source
    val bytes =
      if (source.startsWith("content://")) {
        // Okio's bounded read; InputStream.readNBytes needs Android 13.
        context.contentResolver.openInputStream(Uri.parse(source))?.source()?.buffer()?.use { input ->
          if (input.request(MAX_SUBTITLE_BYTES + 1)) return null else input.readByteArray()
        }
      } else {
        File(source.removePrefix("file://")).takeIf { it.isFile && it.length() <= MAX_SUBTITLE_BYTES }?.readBytes()
      } ?: return null
    parseTextCues(String(bytes), delayMs).takeIf { it.isNotEmpty() }
  }.getOrNull()

/** Draws the cue at each frame near the bottom of the clip (01f2c499's burn-in, for text subtitles). */
@UnstableApi
internal class ClipSubtitleOverlay(
  cues: List<ClipCue>,
  private val clipStartMs: Long,
) : TextOverlay() {
  private val index = CueIndex(cues)
  private var textSizePx = TEXT_SIZE_PIXELS
  private val settings = StaticOverlaySettings.Builder().setBackgroundFrameAnchor(0f, -0.82f).setOverlayFrameAnchor(0f, -1f).build()

  override fun configure(videoSize: Size) {
    super.configure(videoSize)
    textSizePx = (videoSize.height / 18).coerceAtLeast(16)
  }

  override fun getText(presentationTimeUs: Long): SpannableString {
    // Frame times start at zero at the clip's start.
    val text = index.at(clipStartMs + presentationTimeUs / 1000).ifEmpty { return SpannableString(" ") }
    return SpannableString(text).apply {
      setSpan(AbsoluteSizeSpan(textSizePx), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      setSpan(ForegroundColorSpan(Color.WHITE), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      setSpan(BackgroundColorSpan(0xAA000000.toInt()), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
  }

  override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
}
