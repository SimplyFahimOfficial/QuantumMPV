/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.archive

/** Zip compression methods relevant to archive previews. */
enum class ZipMethod { STORED, DEFLATED, UNKNOWN }

/** One entry as reported by the central directory. */
data class ArchivePreviewEntry(
  val name: String,
  val method: ZipMethod,
  val compressedSize: Long,
  val uncompressedSize: Long,
  val encrypted: Boolean = false,
)

data class PreviewBudget(
  val maxEntryBytes: Long = 64L * 1024 * 1024,
  val maxTotalExpandedBytes: Long = 256L * 1024 * 1024,
)

sealed interface PreviewPlan {
  data object StoredRange : PreviewPlan

  data class CompressedTemp(
    val maxBytes: Long,
  ) : PreviewPlan

  data class Rejected(val reason: String) : PreviewPlan
}

/** Decides whether an archive entry can be previewed and enforces safety limits before any I/O happens. */
object ArchivePreviewPolicy {
  private val drivePrefix = Regex("^[A-Za-z]:")

  fun isUnsafeName(name: String): Boolean {
    if (name.isEmpty() || name.indexOf('\u0000') >= 0) return true
    val normalized = name.replace('\\', '/')
    if (normalized.startsWith("/") || drivePrefix.containsMatchIn(normalized)) return true
    val parts = normalized.split('/')
    return parts.any { it == ".." }
  }

  fun plan(
    entry: ArchivePreviewEntry,
    budget: PreviewBudget = PreviewBudget(),
    alreadyExpandedBytes: Long = 0L,
  ): PreviewPlan {
    if (isUnsafeName(entry.name)) return PreviewPlan.Rejected("The archive entry path is not safe to extract")
    if (entry.encrypted) return PreviewPlan.Rejected("Encrypted archive entries cannot be previewed")
    if (entry.uncompressedSize < 0 || entry.compressedSize < 0) return PreviewPlan.Rejected("The entry size is invalid")
    if (entry.uncompressedSize > budget.maxEntryBytes) {
      return PreviewPlan.Rejected("The entry expands beyond the preview size limit")
    }
    if (alreadyExpandedBytes + entry.uncompressedSize > budget.maxTotalExpandedBytes) {
      return PreviewPlan.Rejected("The archive exceeds the total preview expansion limit")
    }
    return when (entry.method) {
      ZipMethod.STORED -> PreviewPlan.StoredRange
      ZipMethod.DEFLATED -> PreviewPlan.CompressedTemp(entry.uncompressedSize.coerceAtMost(budget.maxEntryBytes))
      ZipMethod.UNKNOWN -> PreviewPlan.Rejected("This archive compression method is not supported")
    }
  }

  sealed interface CopyResult {
    data class Written(val bytes: Long) : CopyResult

    data class Rejected(val reason: String) : CopyResult
  }

  /**
   * Streams a decompressed entry into a temporary sink in 64 KiB chunks. Enforces the byte cap during the
   * copy, stops on cancellation and invokes [deleteTemp] on any failure so no partial preview is left behind.
   */
  fun copyToTemp(
    input: java.io.InputStream,
    sink: java.io.OutputStream,
    maxBytes: Long,
    isCancelled: () -> Boolean = { false },
    deleteTemp: () -> Unit = {},
  ): CopyResult {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    try {
      while (true) {
        if (isCancelled()) {
          deleteTemp()
          return CopyResult.Rejected("Cancelled")
        }
        val read = input.read(buffer)
        if (read < 0) break
        if (read == 0) continue
        total += read
        if (total > maxBytes) {
          deleteTemp()
          return CopyResult.Rejected("The entry expands beyond the preview size limit")
        }
        sink.write(buffer, 0, read)
      }
      if (isCancelled()) {
        deleteTemp()
        return CopyResult.Rejected("Cancelled")
      }
      sink.flush()
      return CopyResult.Written(total)
    } catch (e: Exception) {
      deleteTemp()
      return CopyResult.Rejected(e.message ?: "The entry could not be extracted")
    } finally {
      runCatching { sink.close() }
      runCatching { input.close() }
    }
  }
}
