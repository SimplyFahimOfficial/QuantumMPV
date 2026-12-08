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

  // ZipFile indexes the whole central directory before the first entry is read, so its declared size is checked first.
  private const val MAX_CENTRAL_DIRECTORY_ENTRIES = 100_000L
  private const val MAX_CENTRAL_DIRECTORY_BYTES = 16L * 1024 * 1024
  private const val EOCD_LENGTH = 22
  private const val MAX_COMMENT = 0xFFFF

  fun isZip(file: File): Boolean = file.isFile && file.extension.equals("zip", ignoreCase = true)

  /** Playable entries of [archive], sorted by inner path; empty when the archive cannot be read. */
  fun entries(
    archive: File,
    includeAudio: Boolean,
  ): List<Video> =
    runCatching {
      if (!centralDirectoryWithinBounds(archive)) return emptyList()
      ZipFile(archive).use { zip ->
        zip
          .entries()
          .asSequence()
          .take(MAX_ENTRIES)
          .filter { !it.isDirectory }
          .mapNotNull { entry -> safeEntryName(entry.name)?.let { it to entry } }
          // A repaired or concatenated archive can name one entry twice; mpv opens the first, so list it once.
          .distinctBy { (name, _) -> name }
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

  /**
   * The entry a saved [playbackUri] names, for rebuilding history: null when the URI is malformed or unsafe, or the ZIP
   * is gone. Only the ZIP's existence is checked; nothing is opened.
   */
  fun historyVideo(uri: String): Video? {
    if (!isPlaybackUri(uri)) return null
    val rest = uri.removePrefix("archive://")
    val split = rest.indexOf("|/").takeIf { it > 0 } ?: return null
    val archive = File(rest.substring(0, split).replace("%7C", "|").replace("%25", "%"))
    val entry = safeEntryName(rest.substring(split + 2)) ?: return null
    if (!archive.isFile || !isZip(archive)) return null
    return video(archive, entry, size = 0L, time = archive.lastModified())
  }

  /**
   * Reads the end-of-central-directory record (and the ZIP64 one when present) and accepts the archive only when it
   * declares at most [MAX_CENTRAL_DIRECTORY_ENTRIES] entries in at most [MAX_CENTRAL_DIRECTORY_BYTES]. No record means
   * a malformed or truncated file, which is refused without opening it.
   */
  internal fun centralDirectoryWithinBounds(file: File): Boolean =
    runCatching {
      java.io.RandomAccessFile(file, "r").use { raf ->
        val length = raf.length()
        if (length < EOCD_LENGTH) return false
        val tailLength = minOf(length, (EOCD_LENGTH + MAX_COMMENT).toLong()).toInt()
        val tail = ByteArray(tailLength)
        raf.seek(length - tailLength)
        raf.readFully(tail)
        val buffer = java.nio.ByteBuffer.wrap(tail).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        // The real record ends exactly where the file does (its comment length says so); a signature inside the
        // comment does not, so it is never taken for the record.
        val eocd =
          (tailLength - EOCD_LENGTH downTo 0).firstOrNull { at ->
            buffer.getInt(at) == 0x06054b50 && at + EOCD_LENGTH + (buffer.getShort(at + 20).toInt() and 0xFFFF) == tailLength
          } ?: return false
        var entries = (buffer.getShort(eocd + 10).toLong() and 0xFFFF)
        var size = (buffer.getInt(eocd + 12).toLong() and 0xFFFFFFFFL)
        val locator = eocd - 20
        if ((entries == 0xFFFFL || size == 0xFFFFFFFFL) && locator >= 0 && buffer.getInt(locator) == 0x07064b50) {
          val zip64At = buffer.getLong(locator + 8)
          if (zip64At < 0 || zip64At > length - 56) return false
          val record = ByteArray(56)
          raf.seek(zip64At)
          raf.readFully(record)
          val zip64 = java.nio.ByteBuffer.wrap(record).order(java.nio.ByteOrder.LITTLE_ENDIAN)
          if (zip64.getInt(0) != 0x06064b50) return false
          entries = zip64.getLong(32)
          size = zip64.getLong(40)
        }
        entries in 0..MAX_CENTRAL_DIRECTORY_ENTRIES && size in 0..MAX_CENTRAL_DIRECTORY_BYTES && size <= length
      }
    }.getOrDefault(false)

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
