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
    val (archive, entry) = parsePlaybackUri(uri) ?: return null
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
        val directory = readDirectory(raf) ?: return false
        directory.entries in 0..MAX_CENTRAL_DIRECTORY_ENTRIES &&
          directory.size in 0..MAX_CENTRAL_DIRECTORY_BYTES &&
          directory.size <= raf.length()
      }
    }.getOrDefault(false)

  private class Directory(
    val offset: Long,
    val size: Long,
    val entries: Long,
  )

  private fun readDirectory(raf: java.io.RandomAccessFile): Directory? {
    val length = raf.length()
    if (length < EOCD_LENGTH) return null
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
      } ?: return null
    var entries = (buffer.getShort(eocd + 10).toLong() and 0xFFFF)
    var size = (buffer.getInt(eocd + 12).toLong() and 0xFFFFFFFFL)
    var offset = (buffer.getInt(eocd + 16).toLong() and 0xFFFFFFFFL)
    val locator = eocd - 20
    if ((entries == 0xFFFFL || size == 0xFFFFFFFFL || offset == 0xFFFFFFFFL) && locator >= 0 && buffer.getInt(locator) == 0x07064b50) {
      val zip64At = buffer.getLong(locator + 8)
      if (zip64At < 0 || zip64At > length - 56) return null
      val record = ByteArray(56)
      raf.seek(zip64At)
      raf.readFully(record)
      val zip64 = java.nio.ByteBuffer.wrap(record).order(java.nio.ByteOrder.LITTLE_ENDIAN)
      if (zip64.getInt(0) != 0x06064b50) return null
      entries = zip64.getLong(32)
      size = zip64.getLong(40)
      offset = zip64.getLong(48)
    }
    return Directory(offset, size, entries)
  }

  /**
   * Where [entry]'s bytes start in [archive] and how many there are, when the entry is stored uncompressed (video in a
   * ZIP usually is), so a decoder can read it in place for a thumbnail; null for a compressed, missing or inconsistent
   * entry. Nothing is extracted or inflated. shortcut: reads the whole central directory (at most 16 MB) per call;
   * index it once per archive if large archives make thumbnails slow.
   */
  fun storedEntryRange(
    archive: File,
    entry: String,
  ): LongRange? =
    runCatching {
      java.io.RandomAccessFile(archive, "r").use { raf ->
        val length = raf.length()
        val directory = readDirectory(raf) ?: return null
        if (directory.size !in 0..MAX_CENTRAL_DIRECTORY_BYTES || directory.offset < 0 || directory.offset + directory.size > length) {
          return null
        }
        val cd = ByteArray(directory.size.toInt())
        raf.seek(directory.offset)
        raf.readFully(cd)
        val b = java.nio.ByteBuffer.wrap(cd).order(java.nio.ByteOrder.LITTLE_ENDIAN)

        fun u16(at: Int) = b.getShort(at).toInt() and 0xFFFF

        fun u32(at: Int) = b.getInt(at).toLong() and 0xFFFFFFFFL
        var at = 0
        while (at + 46 <= cd.size && b.getInt(at) == 0x02014b50) {
          val nameLength = u16(at + 28)
          val extraAt = at + 46 + nameLength
          val next = extraAt + u16(at + 30) + u16(at + 32)
          if (next > cd.size) return null
          // The first entry of a name is the one listed and played (see entries()).
          if (safeEntryName(String(cd, at + 46, nameLength, Charsets.UTF_8)) == entry) {
            if (u16(at + 10) != 0) return null
            var compressed = u32(at + 20)
            var size = u32(at + 24)
            var local = u32(at + 42)
            // ZIP64 sizes and offset, in that order, for each field the entry marks as 0xFFFFFFFF.
            var e = extraAt
            val extraEnd = extraAt + u16(at + 30)
            while (e + 4 <= extraEnd) {
              val fieldEnd = e + 4 + u16(e + 2)
              if (fieldEnd > extraEnd) return null
              if (u16(e) == 1) {
                var p = e + 4

                fun next64(value: Long): Long {
                  if (value != 0xFFFFFFFFL) return value
                  if (p + 8 > fieldEnd) throw java.io.IOException("Short ZIP64 field")
                  return b.getLong(p).also { p += 8 }
                }
                size = next64(size)
                compressed = next64(compressed)
                local = next64(local)
                break
              }
              e = fieldEnd
            }
            if (size <= 0 || size != compressed || local < 0 || local > length - 30) return null
            val header = ByteArray(30)
            raf.seek(local)
            raf.readFully(header)
            val h = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            if (h.getInt(0) != 0x04034b50) return null
            val start = local + 30 + (h.getShort(26).toInt() and 0xFFFF) + (h.getShort(28).toInt() and 0xFFFF)
            return (start until start + size).takeIf { start + size <= length }
          }
          at = next
        }
        null
      }
    }.getOrNull()

  /** The archive and inner path a [playbackUri] names, or null when it is malformed or unsafe. */
  fun parsePlaybackUri(uri: String): Pair<File, String>? {
    if (!isPlaybackUri(uri)) return null
    val rest = uri.removePrefix("archive://")
    val split = rest.indexOf("|/").takeIf { it > 0 } ?: return null
    val archive = File(rest.substring(0, split).replace("%7C", "|").replace("%25", "%"))
    val entry = safeEntryName(rest.substring(split + 2)) ?: return null
    return archive to entry
  }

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
