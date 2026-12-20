package com.quantummpv.app.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.quantummpv.app.database.entities.SnapshotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SnapshotDao {
  @Insert
  suspend fun insert(snapshot: SnapshotEntity): Long

  @Update
  suspend fun update(snapshot: SnapshotEntity)

  @Query("SELECT * FROM snapshots WHERE mediaId = :mediaId ORDER BY positionMs ASC, createdAt ASC")
  fun observeForMedia(mediaId: String): Flow<List<SnapshotEntity>>

  @Query("SELECT * FROM snapshots WHERE id = :id")
  suspend fun find(id: Long): SnapshotEntity?

  @Query("SELECT * FROM snapshots WHERE filePath = :path LIMIT 1")
  suspend fun findByPath(path: String): SnapshotEntity?

  @Query("SELECT * FROM snapshots WHERE groupId = :groupId ORDER BY positionMs ASC, createdAt ASC")
  fun observeGroup(groupId: Long): Flow<List<SnapshotEntity>>

  @Query("UPDATE snapshots SET groupId = :groupId WHERE id = :id")
  suspend fun moveToGroup(id: Long, groupId: Long)

  @Query("DELETE FROM snapshots WHERE id = :id")
  suspend fun delete(id: Long)

  @Query("DELETE FROM snapshots WHERE mediaId = :mediaId")
  suspend fun deleteForMedia(mediaId: String)
}
