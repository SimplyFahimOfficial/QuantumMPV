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

  private val marks = mutableMapOf<String, Mark>()
  private val reloadPending = mutableSetOf<String>()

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
    if (identifier.isNotBlank()) reloadPending.add(identifier)
  }

  /** Resolves a pending yt-dlp pick to [currentTrackId]; true when there was one. */
  @Synchronized
  fun resolveReloadPending(
    identifier: String,
    currentTrackId: Int,
    generation: Long,
  ): Boolean {
    if (!reloadPending.remove(identifier)) return false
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
   * The pick to save for [identifier]: the marked track while it is still the current one, else
   * null (an automatic change after the pick is not the user's choice, nor is an unknown track).
   */
  @Synchronized
  fun manualAidToSave(
    identifier: String,
    currentTrackId: Int?,
  ): Int? = marks[identifier]?.trackId?.takeIf { currentTrackId != null && it == currentTrackId.coerceAtLeast(0) }

  @Synchronized
  internal fun clearForTest() {
    marks.clear()
    reloadPending.clear()
  }
}
