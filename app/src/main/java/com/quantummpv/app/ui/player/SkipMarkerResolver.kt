/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

internal data class ChapterSkipMarker(
  val title: String?,
  val startSeconds: Double,
)

internal data class ProviderSkipMarker(
  val type: String?,
  val startSeconds: Double?,
  val endSeconds: Double?,
)

/** Shared, deterministic skip-marker rules kept independent from mpv and Android lifecycle state. */
internal object SkipMarkerResolver {
  private const val DUPLICATE_TOLERANCE_SECONDS = 0.001
  private const val DEFAULT_PROVIDER_PRECEDENCE = 1
  private val SOURCE_PRECEDENCE =
    mapOf(
      "chapter" to 0,
      "introdb" to 1,
      "theintrodb" to 2,
      "aniskip" to 3,
      "animeskip" to 3,
      "skipdb" to 4,
    )
  private const val EOF_SEEK_GUARD_SECONDS = 0.25
  private val MARKER_SEPARATORS = Regex("""[\p{P}\p{Z}\s_]+""")
  private val LATIN_DIACRITICS = Regex("""(?<=[A-Za-z])\p{M}+""")
  private val CAMEL_CASE_SEPARATOR = Regex("""(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])""")
  private val OPENING_CREDITS_TITLE = Regex("""(?:^|\s)opening\s+credits?(?:\s|$)""")
  private val POST_CREDITS_SCENE = Regex("""(?:^|\s)(?:(?:post|after|mid)\s+credits?|bonus\s+scene|easter\s+egg|stinger)(?:\s|$)""")
  private val POST_CREDITS_LABELS =
    listOf(
      "エンドロール後", "クレジット後", "片尾彩蛋", "片尾字幕后", "片尾字幕後",
      "после титров", "після титрів", "مشهد بعد النهاية", "مشهد ما بعد النهاية",
      "postcréditos", "scène post-générique", "nach dem abspann",
      "क्रेडिट के बाद",
    )

  // NFKD + dropping Latin marks folds accents and full-width forms; NFKC recomposes non-Latin scripts.
  private fun normalizeMarkerText(value: String): String =
    Normalizer
      .normalize(
        Normalizer
          .normalize(value, Normalizer.Form.NFKD)
          .replace(LATIN_DIACRITICS, "")
          .replace(CAMEL_CASE_SEPARATOR, " "),
        Normalizer.Form.NFKC,
      ).lowercase(Locale.ROOT)

  fun parseCustomKeywords(value: String): List<String> =
    value
      .split(Regex("""[,;\n\r]+"""))
      .map(String::trim)
      .filter(String::isNotEmpty)

  fun classifyTitle(
    title: String?,
    introKeywords: List<String>,
    outroKeywords: List<String>,
    recapKeywords: List<String>,
    creditsKeywords: List<String>,
    previewKeywords: List<String>,
  ): SkipSegmentType? {
    if (title.isNullOrBlank()) return null
    val lowered = normalizeMarkerText(title)
    val normalizedLatin = lowered.replace(Regex("""[^a-z0-9]+"""), " ").trim()
    if (POST_CREDITS_SCENE.containsMatchIn(normalizedLatin)) return null
    val compactRaw = lowered.replace(MARKER_SEPARATORS, "")
    if (POST_CREDITS_LABELS.any { compactRaw.contains(normalizeMarkerText(it).replace(MARKER_SEPARATORS, "")) }) return null

    fun hasKeyword(keywords: List<String>): Boolean =
      keywords.any { rawKeyword ->
        val keyword = normalizeMarkerText(rawKeyword).trim()
        when {
          keyword.isEmpty() -> false
          keyword.matches(Regex("""[a-z0-9]+""")) ->
            normalizedLatin.contains(Regex("""(?:^|\s)${Regex.escape(keyword)}(?:\s|$)"""))
          else -> compactRaw.contains(keyword.replace(MARKER_SEPARATORS, ""))
        }
      }

    val hasIntro = hasKeyword(introKeywords)
    val hasRecap = hasKeyword(recapKeywords)
    val hasCredits = hasKeyword(creditsKeywords)
    val hasPreview = hasKeyword(previewKeywords)
    val hasOutro = hasKeyword(outroKeywords)
    return when {
      hasRecap -> SkipSegmentType.RECAP
      hasPreview -> SkipSegmentType.PREVIEW
      hasIntro && hasCredits -> SkipSegmentType.INTRO
      hasCredits && (OPENING_CREDITS_TITLE.containsMatchIn(normalizedLatin) || lowered.contains("オープニング")) -> null
      hasCredits -> SkipSegmentType.CREDITS
      hasOutro && !hasIntro -> SkipSegmentType.OUTRO
      hasIntro -> SkipSegmentType.INTRO
      else -> null
    }
  }

  fun resolveChapters(
    chapters: List<ChapterSkipMarker>,
    durationSeconds: Double,
    classify: (String?) -> SkipSegmentType?,
  ): List<SkipSegment> {
    if (!durationSeconds.isFinite() || durationSeconds <= 0.0) return emptyList()

    val orderedChapters =
      chapters
        .filter { marker ->
          marker.startSeconds.isFinite() &&
            marker.startSeconds >= 0.0 &&
            marker.startSeconds < durationSeconds
        }.sortedBy(ChapterSkipMarker::startSeconds)

    return orderedChapters.mapIndexedNotNull { index, marker ->
      val type = classify(marker.title) ?: return@mapIndexedNotNull null
      val nextStart =
        orderedChapters
          .asSequence()
          .drop(index + 1)
          .map(ChapterSkipMarker::startSeconds)
          .firstOrNull { it > marker.startSeconds }
      val endSeconds = (nextStart ?: durationSeconds).coerceAtMost(durationSeconds)
      if (endSeconds <= marker.startSeconds) return@mapIndexedNotNull null

      SkipSegment(
        type = type,
        startSeconds = marker.startSeconds,
        endSeconds = endSeconds,
        source = "chapter",
      )
    }
  }

  fun resolveProviderSegment(
    segmentType: String?,
    startSeconds: Double?,
    endSeconds: Double?,
    durationSeconds: Double,
    source: String,
  ): SkipSegment? {
    val finiteStart = startSeconds?.takeIf { it.isFinite() }
    val finiteEnd = endSeconds?.takeIf { it.isFinite() }
    if (finiteStart == null && finiteEnd == null) return null
    val start = finiteStart?.coerceAtLeast(0.0) ?: 0.0
    val end =
      finiteEnd
        ?: durationSeconds.takeIf { it.isFinite() && it > start }
        ?: return null
    val normalizedEnd =
      if (durationSeconds.isFinite() && durationSeconds > 0.0) {
        end.coerceAtMost(durationSeconds)
      } else {
        end
      }
    if (normalizedEnd <= start) return null

    val loweredType = segmentType?.lowercase(Locale.ROOT).orEmpty().trim()
    val type =
      when {
        "recap" in loweredType || "summary" in loweredType -> SkipSegmentType.RECAP
        "credit" in loweredType -> SkipSegmentType.CREDITS
        "preview" in loweredType || "next" in loweredType -> SkipSegmentType.PREVIEW
        "out" in loweredType ||
          "ending" in loweredType ||
          "ed" == loweredType ||
          "mixed-ed" in loweredType -> SkipSegmentType.OUTRO
        else -> SkipSegmentType.INTRO
      }
    return SkipSegment(
      type = type,
      startSeconds = start,
      endSeconds = normalizedEnd,
      source = source,
    )
  }

  fun resolveProviderSegments(
    markers: List<ProviderSkipMarker>,
    durationSeconds: Double,
    source: String,
  ): List<SkipSegment> {
    val ordered =
      markers
        .filter { marker ->
          marker.startSeconds?.isFinite() == true || marker.endSeconds?.isFinite() == true
        }.sortedBy { marker -> marker.startSeconds?.takeIf { it.isFinite() } ?: 0.0 }

    return ordered.mapIndexedNotNull { index, marker ->
      val start = marker.startSeconds?.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
      val nextStart =
        ordered
          .asSequence()
          .drop(index + 1)
          .mapNotNull(ProviderSkipMarker::startSeconds)
          .filter { it.isFinite() }
          .firstOrNull { it > start }
      resolveProviderSegment(
        segmentType = marker.type,
        startSeconds = marker.startSeconds,
        endSeconds = marker.endSeconds ?: nextStart,
        durationSeconds = durationSeconds,
        source = source,
      )
    }
  }

  fun merge(segments: Iterable<SkipSegment>): List<SkipSegment> {
    val merged = mutableListOf<SkipSegment>()
    segments
      .filter { segment ->
        segment.startSeconds.isFinite() &&
          segment.endSeconds.isFinite() &&
          segment.startSeconds >= 0.0 &&
          segment.isValid
      }.sortedWith(
        compareBy<SkipSegment>(SkipSegment::startSeconds)
          .thenBy(SkipSegment::endSeconds)
          .thenBy { it.type.ordinal },
      ).forEach { candidate ->
        val duplicate =
          merged.any { existing ->
            existing.type == candidate.type &&
              abs(existing.startSeconds - candidate.startSeconds) <= DUPLICATE_TOLERANCE_SECONDS &&
              abs(existing.endSeconds - candidate.endSeconds) <= DUPLICATE_TOLERANCE_SECONDS
          }
        if (!duplicate) merged += candidate
      }
    return merged
  }

  /**
   * Merges chapter-derived and provider markers with a fixed precedence: explicit providers beat
   * chapter markers, SkipDB beats the other providers, and overlapping cues of different types are
   * resolved by type specificity (recap > credits > outro > preview > intro).
   */
  fun mergeWithPrecedence(segments: Iterable<SkipSegment>): List<SkipSegment> {
    val valid =
      segments.filter { segment ->
        segment.startSeconds.isFinite() &&
          segment.endSeconds.isFinite() &&
          segment.startSeconds >= 0.0 &&
          segment.isValid
      }
    val coalesced = coalesceSameSource(valid)
    val accepted = mutableListOf<SkipSegment>()
    coalesced
      .sortedWith(
        compareByDescending<SkipSegment> { sourcePrecedence(it.source) }
          .thenByDescending { typePrecedence(it.type) }
          .thenByDescending { it.endSeconds - it.startSeconds }
          .thenBy { it.startSeconds },
      ).forEach { candidate ->
        if (accepted.none { overlaps(it, candidate) }) accepted += candidate
      }
    return merge(accepted)
  }

  private fun coalesceSameSource(segments: List<SkipSegment>): List<SkipSegment> {
    val coalesced = mutableListOf<SkipSegment>()
    segments
      .sortedWith(compareBy<SkipSegment>(SkipSegment::startSeconds).thenBy(SkipSegment::endSeconds))
      .forEach { segment ->
        val last = coalesced.lastOrNull()
        if (
          last != null &&
            last.type == segment.type &&
            last.source == segment.source &&
            segment.startSeconds <= last.endSeconds + DUPLICATE_TOLERANCE_SECONDS
        ) {
          coalesced[coalesced.lastIndex] =
            last.copy(endSeconds = maxOf(last.endSeconds, segment.endSeconds))
        } else {
          coalesced += segment
        }
      }
    return coalesced
  }

  private fun overlaps(
    first: SkipSegment,
    second: SkipSegment,
  ): Boolean =
    first.startSeconds < second.endSeconds - DUPLICATE_TOLERANCE_SECONDS &&
      second.startSeconds < first.endSeconds - DUPLICATE_TOLERANCE_SECONDS

  private fun sourcePrecedence(source: String): Int =
    SOURCE_PRECEDENCE[source.trim().lowercase(Locale.ROOT)] ?: DEFAULT_PROVIDER_PRECEDENCE

  private fun typePrecedence(type: SkipSegmentType): Int =
    when (type) {
      SkipSegmentType.INTRO -> 1
      SkipSegmentType.PREVIEW -> 2
      SkipSegmentType.OUTRO -> 3
      SkipSegmentType.CREDITS -> 4
      SkipSegmentType.RECAP -> 5
    }

  /** Avoids seeking to mpv's exact EOF while still allowing a final marker to be skipped. */
  fun seekTarget(
    segment: SkipSegment,
    durationSeconds: Double,
  ): Double {
    if (!durationSeconds.isFinite() || durationSeconds <= 0.0) return segment.endSeconds
    val endSeconds = segment.endSeconds.coerceAtMost(durationSeconds)
    if (endSeconds < durationSeconds) return endSeconds

    val guardedTarget = durationSeconds - EOF_SEEK_GUARD_SECONDS
    return if (guardedTarget > segment.startSeconds) {
      guardedTarget
    } else {
      segment.startSeconds + ((durationSeconds - segment.startSeconds) / 2.0)
    }.coerceIn(segment.startSeconds, endSeconds)
  }
}
