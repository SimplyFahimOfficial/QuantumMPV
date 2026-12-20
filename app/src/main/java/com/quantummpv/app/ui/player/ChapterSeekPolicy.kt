/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

/**
 * Tracks a chapter selection until mpv acknowledges it. Requests are scoped to the current load
 * generation and media item so a late `chapter` property event from an earlier request or an
 * earlier item cannot clear or satisfy a newer one.
 */
internal data class PendingChapter(
  val generation: Long,
  val mediaKey: String,
  val chapterIndex: Int,
)

internal object ChapterSeekPolicy {
  fun begin(
    generation: Long,
    mediaKey: String,
    chapterIndex: Int,
    chapterCount: Int,
  ): PendingChapter? {
    if (chapterCount <= 0 || chapterIndex !in 0 until chapterCount) return null
    return PendingChapter(generation = generation, mediaKey = mediaKey, chapterIndex = chapterIndex)
  }

  /**
   * Returns the pending request that is still outstanding after observing [observedChapter].
   * A matching observation only clears the request if generation, media and index all agree;
   * anything else (including a stale event from a previous load) leaves the request pending.
   */
  fun afterObservedChapter(
    pending: PendingChapter?,
    generation: Long,
    mediaKey: String,
    observedChapter: Int?,
  ): PendingChapter? {
    if (pending == null) return null
    if (pending.generation != generation || pending.mediaKey != mediaKey) return null
    if (observedChapter == null) return pending
    return if (observedChapter == pending.chapterIndex) null else pending
  }

  /** Offset in milliseconds for a chapter start given in seconds, without floating-point truncation. */
  fun chapterStartMillis(startSeconds: Double): Long {
    if (!startSeconds.isFinite() || startSeconds <= 0.0) return 0L
    return Math.round(startSeconds * 1000.0)
  }

  /**
   * Next/previous chapter index for remote/media buttons. Returns null when already at the edge
   * so callers can avoid a seek that mpv would clamp to the current chapter.
   */
  fun adjacentChapterIndex(currentIndex: Int, chapterCount: Int, forward: Boolean): Int? {
    if (chapterCount <= 0) return null
    val next = if (forward) currentIndex + 1 else currentIndex - 1
    return next.takeIf { it in 0 until chapterCount }
  }
}
