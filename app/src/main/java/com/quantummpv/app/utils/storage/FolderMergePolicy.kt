/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.utils.storage

import com.quantummpv.app.domain.media.model.VideoFolder
import java.util.Locale

/**
 * Merges MediaStore, indexed `.nomedia` and incrementally discovered folders using canonical
 * storage identities, keeping one entry per folder and never downgrading a visible folder to a
 * hidden snapshot or an older count.
 */
internal object FolderMergePolicy {
  fun canonicalKey(folder: VideoFolder): String? = mediaPathKey(folder.path)

  fun merge(vararg groups: List<VideoFolder>): List<VideoFolder> {
    val merged = linkedMapOf<String, VideoFolder>()
    for (group in groups) {
      for (folder in group) {
        val key = canonicalKey(folder) ?: continue
        val existing = merged[key]
        merged[key] = if (existing == null) folder else mergeDuplicate(existing, folder)
      }
    }
    return merged.values.sortedBy { it.name.lowercase(Locale.getDefault()) }
  }

  fun shouldPublish(scanGeneration: Int, currentGeneration: Int): Boolean = scanGeneration == currentGeneration

  private fun mergeDuplicate(first: VideoFolder, second: VideoFolder): VideoFolder {
    val primary =
      if (first.isHidden != second.isHidden) {
        if (first.isHidden) second else first
      } else {
        val secondIsNewer = second.videoCount > first.videoCount ||
          (second.videoCount == first.videoCount && second.lastModified > first.lastModified)
        if (secondIsNewer) second else first
      }
    val secondary = if (primary === first) second else first
    return primary.copy(
      totalSize = maxOf(primary.totalSize, secondary.totalSize),
      totalDuration = maxOf(primary.totalDuration, secondary.totalDuration),
      lastModified = maxOf(primary.lastModified, secondary.lastModified),
    )
  }
}
