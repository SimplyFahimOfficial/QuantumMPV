/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.browser.filesystem

import java.io.File
import java.util.Locale

/** Precise copy/move confirmation details derived from the exact selected items. */
data class TransferSummary(
  val fileCount: Int,
  val folderCount: Int,
  val totalBytes: Long,
  val destinationPath: String,
  val isMove: Boolean,
) {
  val itemCount: Int get() = fileCount + folderCount
  val isDestructive: Boolean get() = isMove
}

object TransferConfirmationPolicy {
  fun summarize(
    videos: List<com.quantummpv.app.domain.media.model.Video>,
    archiveVideos: List<com.quantummpv.app.domain.media.model.Video>,
    folders: List<com.quantummpv.app.domain.browser.FileSystemItem.Folder>,
    destinationPath: String,
    isMove: Boolean,
  ): TransferSummary {
    val files = videos + archiveVideos
    val totalBytes =
      files.sumOf { it.size.coerceAtLeast(0L) } + folders.sumOf { it.totalSize.coerceAtLeast(0L) }
    return TransferSummary(
      fileCount = files.size,
      folderCount = folders.size,
      totalBytes = totalBytes,
      destinationPath = destinationPath,
      isMove = isMove,
    )
  }

  fun describe(summary: TransferSummary): String {
    val action = if (summary.isMove) "Move" else "Copy"
    val parts = buildList {
      if (summary.fileCount > 0) add("${summary.fileCount} file${if (summary.fileCount == 1) "" else "s"}")
      if (summary.folderCount > 0) add("${summary.folderCount} folder${if (summary.folderCount == 1) "" else "s"}")
      if (isEmpty()) add("0 items")
    }
    val sizeText = formatBytes(summary.totalBytes)
    val folderNote = if (summary.folderCount > 0) " (folder sizes shown are indexed estimates)" else ""
    return "$action ${parts.joinToString(" and ")} totaling $sizeText$folderNote to ${summary.destinationPath}"
  }

  fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = -1
    while (value >= 1024.0 && unit < units.lastIndex) {
      value /= 1024.0
      unit++
    }
    return String.format(Locale.US, "%.1f %s", value, units[unit])
  }
}

/** True when a selected folder resolves inside the destination, or the destination is the folder itself. */
internal fun containsSelectedSource(destinationPath: String, folders: List<com.quantummpv.app.domain.browser.FileSystemItem.Folder>): Boolean =
  folders.any { isTransferIntoItself(File(destinationPath), File(it.path)) }
