/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.quantummpv.app.database.entities.DownloadItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadItemDao {
  @Query("SELECT * FROM download_items ORDER BY timeQueued DESC")
  fun observeAll(): Flow<List<DownloadItemEntity>>

  @Query("SELECT * FROM download_items")
  suspend fun getAll(): List<DownloadItemEntity>

  @Query("SELECT * FROM download_items WHERE id = :id LIMIT 1")
  suspend fun findById(id: Long): DownloadItemEntity?

  @Query("SELECT * FROM download_items WHERE systemDownloadId = :systemDownloadId LIMIT 1")
  suspend fun findBySystemDownloadId(systemDownloadId: Long): DownloadItemEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: DownloadItemEntity): Long

  @Update
  suspend fun update(entity: DownloadItemEntity)

  @Update
  suspend fun updateAll(entities: List<DownloadItemEntity>)

  /**
   * Moves a row from [from] to [to] only if it is still in [from], in one statement, so the worker claiming a queued
   * row and a Cancel of that row cannot both win. Returns the rows changed (0 or 1).
   */
  @Query("UPDATE download_items SET status = :to WHERE id = :id AND status = :from")
  suspend fun transition(
    id: Long,
    from: String,
    to: String,
  ): Int

  @Query("DELETE FROM download_items WHERE id = :id")
  suspend fun delete(id: Long)
}
