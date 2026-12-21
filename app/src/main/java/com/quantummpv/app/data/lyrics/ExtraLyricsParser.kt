/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.lyrics

import com.quantummpv.app.domain.lyrics.Lyrics
import com.quantummpv.app.domain.lyrics.LyricsSourceType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/** Response contract parsing for the opt-in Better Lyrics and lrc.red providers. */
internal object ExtraLyricsParser {
  private val json = Json { ignoreUnknownKeys = true }
  private val isrcPattern = Regex("[A-Z]{2}[A-Z0-9]{3}\\d{7}")

  fun betterLyricsToLyrics(body: String): Lyrics? = extractTtml(body)?.let(::toLyrics)

  fun extractTtml(body: String): String? =
    (runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject)
      ?.get("ttml")
      ?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
      ?: body

  fun lrcRedIsrc(
    body: String,
    ref: TrackRef,
    durationSeconds: Int,
  ): String? {
    val hits = runCatching { json.decodeFromString<LrcRedSearch>(body) }.getOrNull()?.hits.orEmpty()
    return hits
      .firstOrNull {
        it.isrc?.uppercase(Locale.ROOT)?.matches(isrcPattern) == true &&
          LyricsTrackMatcher.matches(ref, it.title, it.artist, durationSeconds, it.duration ?: 0.0)
      }?.isrc?.uppercase(Locale.ROOT)
  }

  fun toLyrics(ttml: String): Lyrics? {
    if (!TtmlLyrics.looksLike(ttml)) return null
    val lines = TtmlLyrics.parse(ttml)?.takeIf { l -> l.any { it.line.isNotBlank() } } ?: return null
    val sorted = lines.sortedBy { it.time }
    return Lyrics(plain = sorted.map { it.line }, synced = sorted, areFromRemote = true, sourceType = LyricsSourceType.ONLINE)
      .takeIf { it.isValid() }
  }

  @Serializable
  private data class LrcRedSearch(
    val hits: List<LrcRedHit>? = null,
  )

  @Serializable
  private data class LrcRedHit(
    val isrc: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val duration: Double? = null,
  )
}
