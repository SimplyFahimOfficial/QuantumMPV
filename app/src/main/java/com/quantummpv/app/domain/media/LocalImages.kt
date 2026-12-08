/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.media

import android.net.Uri
import com.quantummpv.app.domain.media.model.Video
import com.quantummpv.app.utils.FormatUtils
import java.io.File
import java.util.Locale

/** Pictures directly in a folder, as file browser items for the image viewer. They never reach the player. */
object LocalImages {
  private val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
  private const val MAX_IMAGES = 2_000

  fun isImage(video: Video): Boolean = video.mimeType.startsWith("image/")

  fun isImageFile(file: File): Boolean = file.isFile && !file.isHidden && file.extension.lowercase(Locale.ROOT) in EXTENSIONS

  fun inFolder(folder: File): List<Video> =
    folder
      .listFiles(::isImageFile)
      .orEmpty()
      .take(MAX_IMAGES)
      .map { file -> plainFileVideo(file, "image/" + file.extension.lowercase(Locale.ROOT)) }
}

/** A plain file as a [Video], so the existing copy and move (progress, free-space check) can carry it. */
internal fun plainFileVideo(
  file: File,
  mimeType: String,
): Video =
  Video(
    id = file.absolutePath.hashCode().toLong(),
    title = file.nameWithoutExtension,
    displayName = file.name,
    path = file.absolutePath,
    uri = Uri.fromFile(file),
    duration = 0L,
    durationFormatted = "",
    size = file.length(),
    sizeFormatted = FormatUtils.formatFileSize(file.length()),
    dateModified = file.lastModified() / 1000,
    dateAdded = file.lastModified() / 1000,
    mimeType = mimeType,
    bucketId = file.parentFile?.absolutePath.orEmpty(),
    bucketDisplayName = file.parentFile?.name.orEmpty(),
    width = 0,
    height = 0,
    fps = 0f,
    resolution = "",
  )

/**
 * Child folders of [parent] that hold a file [wanted] accepts within [maxDepth] levels, for folders the media scanner
 * leaves out because they have no audio or video (only pictures or ZIPs). Hidden folders and links are skipped, and at
 * most [maxVisits] directories are opened in total, so a deep tree cannot stall the listing.
 */
internal fun foldersHolding(
  parent: File,
  wanted: (File) -> Boolean,
  maxDepth: Int = 3,
  maxVisits: Int = 2_000,
): List<File> {
  var visits = 0

  fun holds(
    dir: File,
    depth: Int,
  ): Boolean {
    if (++visits > maxVisits) return false
    val children = dir.listFiles().orEmpty()
    if (children.any(wanted)) return true
    return depth < maxDepth &&
      children.any { it.isDirectory && !it.isHidden && !java.nio.file.Files.isSymbolicLink(it.toPath()) && holds(it, depth + 1) }
  }
  return parent
    .listFiles { file -> file.isDirectory && !file.isHidden && !java.nio.file.Files.isSymbolicLink(file.toPath()) }
    .orEmpty()
    .filter { holds(it, 1) }
}
