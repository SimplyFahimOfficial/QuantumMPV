/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.jellyfin

import com.quantummpv.app.database.entities.JellyfinPendingOpEntity

/** Operations that can be queued locally while the Jellyfin server is unreachable. */
object JellyfinPendingOperation {
  const val PROGRESS = "progress"
  const val PLAYED = "played"
  const val UNPLAYED = "unplayed"
  const val FAVORITE = "favorite"
  const val UNFAVORITE = "unfavorite"
  const val DELETE = "delete"
}

object JellyfinPendingOps {
  fun operationKey(
    identity: JellyfinResourceIdentity,
    operation: String,
  ): String {
    val group =
      when (operation) {
        JellyfinPendingOperation.PLAYED, JellyfinPendingOperation.UNPLAYED -> "played"
        JellyfinPendingOperation.FAVORITE, JellyfinPendingOperation.UNFAVORITE -> "favorite"
        else -> operation
      }
    return "${identity.serverId}|${identity.accountId.trim()}|${identity.itemId.trim()}|${identity.editionId?.trim().orEmpty()}|$group"
  }

  fun pendingOp(
    identity: JellyfinResourceIdentity,
    operation: String,
    positionTicks: Long = 0,
    isPaused: Boolean = false,
    updatedAt: Long = System.currentTimeMillis(),
  ): JellyfinPendingOpEntity =
    JellyfinPendingOpEntity(
      opKey = operationKey(identity, operation),
      serverId = identity.serverId,
      accountId = identity.accountId,
      itemId = identity.itemId,
      editionId = identity.editionId,
      operation = operation,
      positionTicks = positionTicks,
      isPaused = isPaused,
      updatedAt = updatedAt,
    )

  /**
   * A server edit newer than both the queued op and our own last replay on the item supersedes the op.
   * When that replay's landing was never read back, the baseline is unknown: a server date within
   * [CLOCK_TOLERANCE_MS] of our replay is taken as our own stamp, a later one as another device's edit.
   * shortcut: a server clock more than the tolerance ahead drops the queued position (never overwrites), widen if it shows up.
   */
  fun supersededBy(
    op: JellyfinPendingOpEntity,
    serverLastPlayedEpochMillis: Long?,
  ): Boolean =
    serverLastPlayedEpochMillis != null &&
      op.operation in SERVER_PROGRESS_OPERATIONS &&
      serverLastPlayedEpochMillis > op.updatedAt &&
      when {
        op.unknownBaselineSince != null -> serverLastPlayedEpochMillis > op.unknownBaselineSince + CLOCK_TOLERANCE_MS
        else -> op.serverBaseline == null || serverLastPlayedEpochMillis > op.serverBaseline
      }

  /** Exponential retry delay (30 s doubling to a 1 h cap) so a long outage never exhausts an op. */
  fun backoffMillis(attempts: Int): Long = (30_000L shl attempts.coerceIn(0, 7)).coerceAtMost(3_600_000L)

  fun identityOf(op: JellyfinPendingOpEntity): JellyfinResourceIdentity =
    JellyfinResourceIdentity(op.serverId, op.accountId, op.itemId, op.editionId)

  /**
   * Applies locally queued edits in timestamp order and returns null when the item is queued for
   * deletion. [serverLastPlayedEpochMillis] drops pending progress/played state when the server has a newer
   * `lastPlayedDate` than the queued operation.
   */
  fun overlay(
    item: JellyfinItem,
    ops: List<JellyfinPendingOpEntity>,
    serverLastPlayedEpochMillis: Long? = null,
  ): JellyfinItem? {
    var result: JellyfinItem = item
    for (op in ops.sortedBy { it.updatedAt }) {
      if (supersededBy(op, serverLastPlayedEpochMillis)) continue
      result =
        when (op.operation) {
          JellyfinPendingOperation.DELETE -> return null
          JellyfinPendingOperation.PLAYED -> result.copy(isPlayed = true, playbackPositionTicks = 0L)
          JellyfinPendingOperation.UNPLAYED -> result.copy(isPlayed = false)
          JellyfinPendingOperation.FAVORITE -> result.copy(isFavorite = true)
          JellyfinPendingOperation.UNFAVORITE -> result.copy(isFavorite = false)
          JellyfinPendingOperation.PROGRESS -> result.copy(playbackPositionTicks = op.positionTicks.coerceAtLeast(0L))
          else -> result
        }
    }
    return result
  }

  /** Operations superseded by newer server progress/played state and safe to drop. */
  fun staleOperations(
    ops: List<JellyfinPendingOpEntity>,
    serverLastPlayedEpochMillis: Long?,
  ): List<JellyfinPendingOpEntity> {
    return ops.filter { supersededBy(it, serverLastPlayedEpochMillis) }
  }

  fun parseServerLastPlayedMillis(date: String?): Long? {
    if (date.isNullOrBlank()) return null
    return runCatching { java.time.Instant.parse(date.trim()).toEpochMilli() }.getOrNull()
      ?: runCatching { java.time.OffsetDateTime.parse(date.trim()).toInstant().toEpochMilli() }.getOrNull()
  }

  private const val CLOCK_TOLERANCE_MS = 60_000L

  private val SERVER_PROGRESS_OPERATIONS =
    setOf(
      JellyfinPendingOperation.PROGRESS,
      JellyfinPendingOperation.PLAYED,
      JellyfinPendingOperation.UNPLAYED,
    )
}
