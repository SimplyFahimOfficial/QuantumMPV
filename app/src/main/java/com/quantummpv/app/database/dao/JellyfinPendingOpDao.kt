/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.quantummpv.app.database.entities.JellyfinPendingOpEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface JellyfinPendingOpDao {
  @Query("SELECT * FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId ORDER BY updatedAt ASC")
  suspend fun getForAccount(
    serverId: Long,
    accountId: String,
  ): List<JellyfinPendingOpEntity>

  @Query(
    "SELECT * FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId " +
      "AND rejected = 0 AND nextAttemptAt <= :now ORDER BY updatedAt ASC",
  )
  suspend fun getDueForAccount(
    serverId: Long,
    accountId: String,
    now: Long,
  ): List<JellyfinPendingOpEntity>

  @Query(
    "SELECT * FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId " +
      "AND itemId = :itemId AND operation IN ('progress', 'played', 'unplayed')",
  )
  suspend fun getServerStateOpsForItem(
    serverId: Long,
    accountId: String,
    itemId: String,
  ): List<JellyfinPendingOpEntity>

  @Query("UPDATE jellyfin_pending_ops SET serverBaseline = :baseline, unknownBaselineSince = NULL WHERE opKey = :opKey AND updatedAt = :updatedAt")
  suspend fun setBaseline(
    opKey: String,
    updatedAt: Long,
    baseline: Long?,
  ): Int

  @Query("UPDATE jellyfin_pending_ops SET serverBaseline = NULL, unknownBaselineSince = :since WHERE opKey = :opKey AND updatedAt = :updatedAt")
  suspend fun markBaselineUnknown(
    opKey: String,
    updatedAt: Long,
    since: Long,
  ): Int

  // A state op waiting behind an older one of its item is not due before that one, so it must not set the wake time.
  @Query(
    "SELECT MIN(o.nextAttemptAt) FROM jellyfin_pending_ops AS o WHERE o.serverId = :serverId AND o.accountId = :accountId " +
      "AND o.rejected = 0 AND NOT (o.operation IN ('progress', 'played', 'unplayed') AND EXISTS (" +
      "SELECT 1 FROM jellyfin_pending_ops AS b WHERE b.serverId = o.serverId AND b.accountId = o.accountId " +
      "AND b.itemId = o.itemId AND b.opKey <> o.opKey AND b.rejected = 0 " +
      "AND b.operation IN ('progress', 'played', 'unplayed') AND b.updatedAt < o.updatedAt))",
  )
  suspend fun earliestAttempt(
    serverId: Long,
    accountId: String,
  ): Long?

  @Query("SELECT COUNT(*) FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId AND rejected = 0")
  fun observeWaitingCount(
    serverId: Long,
    accountId: String,
  ): Flow<Int>

  @Query("SELECT COUNT(*) FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId AND rejected = 1")
  fun observeRejectedCount(
    serverId: Long,
    accountId: String,
  ): Flow<Int>

  @Query("UPDATE jellyfin_pending_ops SET rejected = 0, attempts = 0, nextAttemptAt = 0 WHERE serverId = :serverId AND accountId = :accountId AND rejected = 1")
  suspend fun retryRejected(
    serverId: Long,
    accountId: String,
  ): Int

  @Query("DELETE FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId AND rejected = 1")
  suspend fun discardRejected(
    serverId: Long,
    accountId: String,
  ): Int

  @Query("SELECT * FROM jellyfin_pending_ops WHERE serverId = :serverId ORDER BY updatedAt ASC")
  suspend fun getForServer(serverId: Long): List<JellyfinPendingOpEntity>

  @Query("SELECT * FROM jellyfin_pending_ops ORDER BY updatedAt ASC")
  suspend fun getAll(): List<JellyfinPendingOpEntity>

  @Query("SELECT * FROM jellyfin_pending_ops WHERE opKey = :opKey LIMIT 1")
  suspend fun getByKey(opKey: String): JellyfinPendingOpEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(op: JellyfinPendingOpEntity)

  @Query("DELETE FROM jellyfin_pending_ops WHERE opKey = :opKey")
  suspend fun delete(opKey: String)

  @Query("DELETE FROM jellyfin_pending_ops WHERE opKey = :opKey AND updatedAt = :updatedAt")
  suspend fun deleteIfUnchanged(
    opKey: String,
    updatedAt: Long,
  ): Int

  @Query(
    "UPDATE jellyfin_pending_ops SET attempts = attempts + 1, lastError = :error, nextAttemptAt = :nextAttemptAt, " +
      "rejected = :rejected WHERE opKey = :opKey AND updatedAt = :updatedAt",
  )
  suspend fun markFailed(
    opKey: String,
    updatedAt: Long,
    error: String?,
    nextAttemptAt: Long,
    rejected: Boolean = false,
  ): Int

  @Query("DELETE FROM jellyfin_pending_ops WHERE serverId = :serverId")
  suspend fun deleteForServer(serverId: Long)

  @Query("DELETE FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId")
  suspend fun clearAccount(
    serverId: Long,
    accountId: String,
  )
}
