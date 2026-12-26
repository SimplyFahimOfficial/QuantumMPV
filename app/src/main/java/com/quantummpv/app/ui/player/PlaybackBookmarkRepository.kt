/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import com.quantummpv.app.database.dao.PlaybackBookmarkDao
import com.quantummpv.app.database.entities.PlaybackBookmarkEntity
import kotlinx.coroutines.flow.Flow

/**
 * Player bookmark CRUD over the existing `playback_bookmarks` table. Validation lives here so the
 * UI can report failures without writing empty or negative bookmarks.
 */
class PlaybackBookmarkRepository(
  private val dao: PlaybackBookmarkDao,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  fun observe(mediaId: String): Flow<List<PlaybackBookmarkEntity>> = dao.observe(mediaId)

  /** Returns the new row id, or null when the request is invalid. */
  suspend fun add(
    mediaId: String,
    positionMs: Long,
    title: String,
    bookTrackId: Long? = null,
    durationMs: Long? = null,
  ): Long? {
    if (mediaId.isBlank() || positionMs < 0L) return null
    if (durationMs != null && durationMs > 0L && positionMs >= durationMs) return null
    val cleanTitle = title.trim().ifEmpty { formatPosition(positionMs) }
    return dao.add(
      PlaybackBookmarkEntity(
        mediaId = mediaId,
        positionMs = positionMs,
        title = cleanTitle,
        createdAt = clock(),
        bookTrackId = bookTrackId,
      ),
    )
  }

  /** Blank titles are rejected so a rename never leaves an invisible row. */
  suspend fun rename(id: Long, title: String): Boolean {
    if (id <= 0L) return false
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return false
    dao.rename(id, cleanTitle)
    return true
  }

  suspend fun delete(id: Long): Boolean {
    if (id <= 0L) return false
    dao.delete(id)
    return true
  }

  companion object {
    /** Position to seek to, clamped to the playable range; null when the bookmark points at or past the end. */
    fun seekTarget(bookmark: PlaybackBookmarkEntity, durationMs: Long): Long? {
      if (bookmark.positionMs < 0L) return null
      if (durationMs > 0L) {
        if (bookmark.positionMs >= durationMs) return null
        return bookmark.positionMs
      }
      return bookmark.positionMs
    }

    fun formatPosition(positionMs: Long): String {
      val totalSeconds = (positionMs.coerceAtLeast(0L)) / 1000L
      val hours = totalSeconds / 3600L
      val minutes = (totalSeconds % 3600L) / 60L
      val seconds = totalSeconds % 60L
      return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
    }
  }
}
