/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.player

/** Sort orders offered by the snapshot library. */
enum class SnapshotSort { POSITION, NEWEST, OLDEST, TITLE }

/** One saved frame as the snapshot library sees it. */
data class SnapshotRecord(
  val id: Long,
  val groupId: Long,
  val positionMs: Long,
  val filePath: String,
  val title: String,
  val createdAt: Long,
  val width: Int,
  val height: Int,
  val exists: Boolean = true,
)

/** Pure snapshot ordering, grouping, naming and missing-file handling. */
object SnapshotLibraryPolicy {
  fun sort(records: List<SnapshotRecord>, sort: SnapshotSort): List<SnapshotRecord> =
    when (sort) {
      SnapshotSort.POSITION -> records.sortedBy { it.positionMs }
      SnapshotSort.NEWEST -> records.sortedByDescending { it.createdAt }
      SnapshotSort.OLDEST -> records.sortedBy { it.createdAt }
      SnapshotSort.TITLE -> records.sortedWith(compareBy({ it.title.lowercase() }, { it.positionMs }))
    }

  /** Groups snapshots by capture group, keeping the newest group first. */
  fun groups(records: List<SnapshotRecord>): List<Pair<Long, List<SnapshotRecord>>> =
    records.groupBy { it.groupId }.entries
      .sortedByDescending { entry -> entry.value.maxOf { it.createdAt } }
      .map { it.key to it.value.sortedBy { r -> r.positionMs } }

  /** Existing records only; missing files are reported separately instead of hidden silently. */
  fun partitionMissing(records: List<SnapshotRecord>): Pair<List<SnapshotRecord>, List<SnapshotRecord>> =
    records.partition { it.exists }

  /**
   * File name for a saved snapshot: a title-based prefix, position and extension, with characters that are
   * not safe in file names replaced. PNG is the only supported screenshot format here.
   */
  fun fileName(title: String, positionMs: Long, width: Int, height: Int, extension: String = "png"): String {
    val safeTitle = title.trim().lowercase()
      .replace(Regex("""[^\p{L}\p{N}]+"""), "_")
      .trim('_')
      .ifEmpty { "frame" }
      .take(48)
    val seconds = (positionMs.coerceAtLeast(0L) / 1000L)
    val stamp = "%02d-%02d-%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)
    val ext = when (extension.lowercase()) {
      "png" -> "png"
      "jpg", "jpeg" -> "jpg"
      else -> "png"
    }
    return "${safeTitle}_${stamp}_${width}x${height}.$ext"
  }

  /** Rapid captures at the same position produce one record; a later capture replaces the earlier one. */
  fun mergeRapidCapture(existing: List<SnapshotRecord>, incoming: SnapshotRecord): List<SnapshotRecord> {
    val duplicate = existing.firstOrNull { it.positionMs == incoming.positionMs && it.groupId == incoming.groupId }
    return if (duplicate == null) existing + incoming else existing - duplicate + incoming.copy(id = duplicate.id)
  }
}
