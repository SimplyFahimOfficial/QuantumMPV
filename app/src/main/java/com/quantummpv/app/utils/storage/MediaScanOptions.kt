/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.utils.storage

import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class MediaScanOptions(
  val includeNoMediaFolders: Boolean = false,
  val hiddenFolderMarkerNames: Set<String> = setOf(".nomedia"),
  val includeAudio: Boolean = false,
  val minimumAudioDurationSeconds: Int = 0,
  /** Per-kind video filters applied before folder aggregation; 0 disables the filter. */
  val minimumVideoDurationSeconds: Int = 0,
  val minimumVideoSizeBytes: Long = 0,
  /** Pictures and ZIP archives keep their folders in the tree (file browser options, off by default). */
  val includeImages: Boolean = false,
  val includeZipArchives: Boolean = false,
) {
  /** A picture or ZIP the browser lists, by name only (the caller already knows it is a file): kept, not counted as media. */
  fun isBrowsableExtra(file: File): Boolean {
    val ext = file.extension.lowercase(java.util.Locale.ROOT)
    return (includeImages && !file.isHidden && ext in com.quantummpv.app.domain.media.LocalImages.EXTENSIONS) ||
      (includeZipArchives && !file.isHidden && ext == "zip")
  }

  /** The file browser tree's cache key: [cacheKey] plus the extras. The persisted scan index keeps [cacheKey]. */
  val treeCacheKey: String
    get() = cacheKey + (if (includeImages) "|images" else "") + (if (includeZipArchives) "|zip" else "")

  val normalizedHiddenFolderMarkerNames: Set<String> =
    hiddenFolderMarkerNames.mapNotNull(::normalizeHiddenMarkerName).toSet()

  val excludeNoMediaFolders: Boolean
    get() = !includeNoMediaFolders

  val cacheKey: String
    get() {
      val markers = normalizedHiddenFolderMarkerNames.sorted().joinToString("") { "${it.length}:$it" }
      return "$SCAN_KEY_PREFIX$includeNoMediaFolders|markers=$markers|" +
        "includeAudio=$includeAudio|minAudio=$minimumAudioDurationSeconds|" +
        "minVideo=$minimumVideoDurationSeconds|minVideoSize=$minimumVideoSizeBytes"
    }

  val rootDiscoveryCacheKey: String
    get() {
      val markers = normalizedHiddenFolderMarkerNames.sorted().joinToString("") { "${it.length}:$it" }
      return "$DISCOVERY_KEY_PREFIX|markers=$markers"
    }

  companion object {
    const val SCAN_KEY_PREFIX = "hiddenScanV3="
    const val DISCOVERY_KEY_PREFIX = "hiddenRootDiscoveryV1"
  }

  fun includesAudioDuration(durationMs: Long): Boolean =
    minimumAudioDurationSeconds == 0 || durationMs >= minimumAudioDurationSeconds * 1000L

  /**
   * Unknown durations/sizes (<= 0) are retained until enrichment can measure them, so files are
   * not hidden by metadata that has not loaded yet.
   */
  fun includesVideo(durationMs: Long, sizeBytes: Long): Boolean =
    (minimumVideoDurationSeconds <= 0 || durationMs <= 0L || durationMs >= minimumVideoDurationSeconds * 1000L) &&
      (minimumVideoSizeBytes <= 0L || sizeBytes <= 0L || sizeBytes >= minimumVideoSizeBytes)
}

class NoMediaPathFilter(
  private val options: MediaScanOptions,
) {
  private val exclusionCache = ConcurrentHashMap<String, Boolean>()

  fun shouldExcludeDirectory(directory: File?): Boolean {
    if (!options.excludeNoMediaFolders || directory == null) {
      return false
    }

    // App media inside Android/data is often hidden behind .nomedia, but users still
    // expect those video folders to be discoverable in the browser.
    if (isAndroidDataAccessiblePath(directory)) {
      return false
    }

    return hasHiddenMarkerInPath(directory)
  }

  fun shouldExcludeFile(file: File): Boolean = shouldExcludeDirectory(file.parentFile)

  private fun hasHiddenMarkerInPath(directory: File): Boolean {
    val path = runCatching { directory.absolutePath }.getOrElse { return false }
    exclusionCache[path]?.let { return it }

    val result =
      runCatching {
        directory.name.startsWith(".") ||
          options.normalizedHiddenFolderMarkerNames.any { File(directory, it).isFile } ||
          directory.parentFile?.let(::hasHiddenMarkerInPath) == true
      }.getOrElse { error ->
        Log.w(TAG, "Failed checking hidden-folder ancestry for $path", error)
        false
      }

    exclusionCache[path] = result
    return result
  }

  private companion object {
    const val TAG = "NoMediaPathFilter"
  }
}

internal fun normalizeHiddenMarkerName(value: String): String? {
  val name = value.trim()
  if (name.isEmpty() || name == "." || name == ".." || '/' in name || '\\' in name) return null
  return if (name.startsWith('.')) name else ".$name"
}
