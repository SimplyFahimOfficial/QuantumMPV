/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

/**
 * In-process record of the audio tracks the user picked by hand, keyed by the playback-state
 * identifier ([PlaybackItem.stableId]). Adapted from mpvRx 1ec7b08b and 134b8e4d.
 *
 * Only the explicit pick in [PlayerViewModel.selectAudioTrack] creates a mark; mpv's language
 * choice, the automatic correction and the audio paired with a quality change never do, so a save
 * can tell "the user chose this" from "this happened to be playing". A mark holds the picked mpv
 * track id (0 = audio turned off) and the load generation it was made in: across loads the saved
 * record carries the pick, and the mark only stops the automatic correction for its own load.
 *
 * A yt-dlp pick reloads the item with a new format selector and the reload renumbers the tracks,
 * so it is recorded as pending and resolved to the track the reload selected.
 */
internal object ManualAudioSelectionTracker {
  private data class Mark(
    val trackId: Int,
    val generation: Long,
  )

  /**
   * Files with a mark kept in memory. Every pick is saved with its file's record, and a save
   * without a mark keeps the saved pick, so dropping the least recently used mark loses nothing
   * except the automatic-correction guard of a load that ended long ago.
   */
  internal const val MAX_MARKS = 64

  private val marks = boundedMap<Mark>()
  private val reloadPending = boundedMap<Unit>()

  private fun <V> boundedMap(): MutableMap<String, V> =
    object : LinkedHashMap<String, V>(16, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>): Boolean = size > MAX_MARKS
    }

  @Synchronized
  fun mark(
    identifier: String,
    trackId: Int,
    generation: Long,
  ) {
    if (identifier.isBlank()) return
    marks[identifier] = Mark(trackId.coerceAtLeast(0), generation)
    reloadPending.remove(identifier)
  }

  @Synchronized
  fun markReloadPending(identifier: String) {
    if (identifier.isNotBlank()) reloadPending[identifier] = Unit
  }

  /** Resolves a pending yt-dlp pick to [currentTrackId]; true when there was one. */
  @Synchronized
  fun resolveReloadPending(
    identifier: String,
    currentTrackId: Int,
    generation: Long,
  ): Boolean {
    if (reloadPending.remove(identifier) == null) return false
    marks[identifier] = Mark(currentTrackId.coerceAtLeast(0), generation)
    return true
  }

  /** True only for a pick made during load [generation] itself. */
  @Synchronized
  fun hasMarkForGeneration(
    identifier: String,
    generation: Long,
  ): Boolean = marks[identifier]?.generation == generation

  /**
   * The pick to save for [identifier] in load [generation]: the marked track while it is still the
   * current one, else null (an automatic change after the pick is not the user's choice, nor is an
   * unknown track). A mark from an earlier load never counts: track ids can be reassigned between
   * loads, and its pick is already in the saved record, which null keeps.
   */
  @Synchronized
  fun manualAidToSave(
    identifier: String,
    currentTrackId: Int?,
    generation: Long,
  ): Int? =
    marks[identifier]
      ?.takeIf { it.generation == generation }
      ?.trackId
      ?.takeIf { currentTrackId != null && it == currentTrackId.coerceAtLeast(0) }

  @Synchronized
  internal fun sizeForTest(): Int = marks.size + reloadPending.size

  @Synchronized
  internal fun clearForTest() {
    marks.clear()
    reloadPending.clear()
  }
}
