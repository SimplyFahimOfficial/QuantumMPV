package com.quantummpv.app.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.quantummpv.app.database.entities.YtdlpDownloadJobEntity

@Dao
interface YtdlpDownloadJobDao {
  @Query("SELECT * FROM ytdlp_download_jobs ORDER BY id ASC")
  suspend fun getAll(): List<YtdlpDownloadJobEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(job: YtdlpDownloadJobEntity)

  @Query("DELETE FROM ytdlp_download_jobs WHERE id = :id")
  suspend fun delete(id: Int)
}
