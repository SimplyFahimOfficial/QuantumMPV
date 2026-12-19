/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.quantummpv.app.database.entities.JellyfinPendingOpEntity

@Dao
interface JellyfinPendingOpDao {
  @Query("SELECT * FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId ORDER BY updatedAt ASC")
  suspend fun getForAccount(
    serverId: Long,
    accountId: String,
  ): List<JellyfinPendingOpEntity>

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
    "UPDATE jellyfin_pending_ops SET attempts = attempts + 1, lastError = :error " +
      "WHERE opKey = :opKey AND updatedAt = :updatedAt",
  )
  suspend fun markFailed(
    opKey: String,
    updatedAt: Long,
    error: String?,
  ): Int

  @Query("DELETE FROM jellyfin_pending_ops WHERE serverId = :serverId")
  suspend fun deleteForServer(serverId: Long)

  @Query("DELETE FROM jellyfin_pending_ops WHERE serverId = :serverId AND accountId = :accountId")
  suspend fun clearAccount(
    serverId: Long,
    accountId: String,
  )
}
