/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.archive

import android.net.Uri
import com.quantummpv.app.domain.media.model.Video
import com.quantummpv.app.utils.FormatUtils
import com.quantummpv.app.utils.storage.FileTypeUtils
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Media inside a ZIP file, played in place by mpv's own `archive://` protocol (mpvRx ZIP browsing, reduced). Only the
 * central directory is read: nothing is inflated or written to disk, so a hostile archive cannot fill storage or write
 * outside its folder. Entry names that are absolute, climb with `..`, use backslashes or control characters are
 * skipped, and at most [MAX_ENTRIES] entries are considered.
 */
object ZipMedia {
  private const val MAX_ENTRIES = 10_000
  private const val MAX_RESULTS = 2_000

  fun isZip(file: File): Boolean = file.isFile && file.extension.equals("zip", ignoreCase = true)

  /** Playable entries of [archive], sorted by inner path; empty when the archive cannot be read. */
  fun entries(
    archive: File,
    includeAudio: Boolean,
  ): List<Video> =
    runCatching {
      ZipFile(archive).use { zip ->
        zip
          .entries()
          .asSequence()
          .take(MAX_ENTRIES)
          .filter { !it.isDirectory }
          .mapNotNull { entry -> safeEntryName(entry.name)?.let { it to entry } }
          .filter { (name, _) ->
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            ext in FileTypeUtils.VIDEO_EXTENSIONS || (includeAudio && ext in FileTypeUtils.AUDIO_EXTENSIONS)
          }.take(MAX_RESULTS)
          .map { (name, entry) -> video(archive, name, entry.size, entry.time) }
          .sortedBy { it.title.lowercase(Locale.ROOT) }
          .toList()
      }
    }.getOrDefault(emptyList())

  /** mpv's form, `archive://<escaped archive path>|/<entry>`; `%` and `|` in the archive path are escaped. */
  fun playbackUri(
    archive: File,
    entry: String,
  ): String = "archive://" + archive.absolutePath.replace("%", "%25").replace("|", "%7C") + "|/" + entry

  fun isPlaybackUri(value: String): Boolean = value.startsWith("archive://")

  /** The entry's inner path when it is safe to name, or null. */
  internal fun safeEntryName(raw: String): String? {
    val name = raw.trimStart('/')
    if (name.isEmpty() || raw.startsWith("/") || '\\' in name || name.any { it.isISOControl() }) return null
    if (name.split('/').any { it == ".." || it == "." || it.isEmpty() }) return null
    return name
  }

  private fun video(
    archive: File,
    name: String,
    size: Long,
    time: Long,
  ): Video {
    val uri = playbackUri(archive, name)
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val displayName = name.substringAfterLast('/')
    return Video(
      id = uri.hashCode().toLong(),
      title = name.substringBeforeLast('.'),
      displayName = displayName,
      path = uri,
      uri = Uri.parse(uri),
      duration = 0L,
      durationFormatted = "",
      size = size.coerceAtLeast(0L),
      sizeFormatted = if (size > 0) FormatUtils.formatFileSize(size) else "",
      dateModified = time.coerceAtLeast(0L) / 1000,
      dateAdded = time.coerceAtLeast(0L) / 1000,
      mimeType = if (ext in FileTypeUtils.AUDIO_EXTENSIONS) "audio/*" else "video/*",
      bucketId = archive.absolutePath,
      bucketDisplayName = archive.name,
      width = 0,
      height = 0,
      fps = 0f,
      resolution = "",
      isAudio = ext in FileTypeUtils.AUDIO_EXTENSIONS,
    )
  }
}
