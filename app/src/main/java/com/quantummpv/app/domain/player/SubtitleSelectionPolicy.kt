/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.player

/** One selectable subtitle track reported by the player. */
data class SubtitleTrack(
  val id: Int,
  val language: String?,
  val format: String?,
  val title: String? = null,
  val isExternal: Boolean = false,
)

/**
 * Deterministic subtitle lookup used by the subtitle panel: language aliases, preferred format,
 * distinct secondary track selection and wrap-around cycling.
 */
object SubtitleSelectionPolicy {
  private val aliases: Map<String, String> = buildMap {
    mapOf(
      "en" to "en", "eng" to "en", "english" to "en",
      "ar" to "ar", "ara" to "ar", "arabic" to "ar",
      "es" to "es", "spa" to "es", "spanish" to "es",
      "fr" to "fr", "fra" to "fr", "fre" to "fr", "french" to "fr",
      "hi" to "hi", "hin" to "hi", "hindi" to "hi",
      "ja" to "ja", "jpn" to "ja", "japanese" to "ja",
      "ko" to "ko", "kor" to "ko", "korean" to "ko",
      "pt" to "pt", "por" to "pt", "portuguese" to "pt",
      "ru" to "ru", "rus" to "ru", "russian" to "ru",
      "ur" to "ur", "urd" to "ur", "urdu" to "ur",
      "zh" to "zh", "zho" to "zh", "chi" to "zh", "chinese" to "zh",
    ).forEach { (alias, canonical) -> put(alias, canonical) }
  }

  fun normalizeLanguage(language: String?): String? {
    val first = language?.substringBefore('-')?.substringBefore('_')?.trim()?.lowercase()
    if (first.isNullOrEmpty()) return null
    return aliases[first] ?: first
  }

  fun isSameLanguage(trackLanguage: String?, requested: String?): Boolean {
    val a = normalizeLanguage(trackLanguage) ?: return false
    val b = normalizeLanguage(requested) ?: return false
    return a == b
  }

  /**
   * Picks the best track for the requested language. External tracks win when both are present unless a
   * preferred format is given, in which case format matching takes priority.
   */
  fun bestTrack(
    tracks: List<SubtitleTrack>,
    language: String?,
    preferredFormat: String? = null,
  ): SubtitleTrack? {
    val matching = tracks.filter { isSameLanguage(it.language, language) }
    if (matching.isEmpty()) return null
    return matching.sortedWith(
      compareBy<SubtitleTrack> { preferredFormat != null && !it.format.equals(preferredFormat, ignoreCase = true) }
        .thenBy { if (it.isExternal) 0 else 1 }
        .thenBy { it.id },
    ).first()
  }

  /** Secondary track candidates never include the primary track. */
  fun secondaryCandidates(tracks: List<SubtitleTrack>, primaryId: Int?): List<SubtitleTrack> =
    tracks.filter { it.id != primaryId }

  /** Advances through tracks in order, wrapping to the first, or returns null to turn subtitles off. */
  fun cycle(tracks: List<SubtitleTrack>, currentId: Int?, includeOff: Boolean = true): Int? {
    if (tracks.isEmpty()) return null
    if (currentId == null) return if (includeOff) tracks.first().id else tracks.first().id
    val index = tracks.indexOfFirst { it.id == currentId }
    if (index < 0) return tracks.first().id
    if (index == tracks.lastIndex) return if (includeOff) null else tracks.first().id
    return tracks[index + 1].id
  }
}
