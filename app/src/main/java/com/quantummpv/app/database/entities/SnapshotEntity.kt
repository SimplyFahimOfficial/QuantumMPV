package com.quantummpv.app.database.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  tableName = "snapshots",
  indices = [Index(value = ["mediaId"]), Index(value = ["groupId"])],
)
data class SnapshotEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val mediaId: String,
  val groupId: Long,
  val positionMs: Long,
  val filePath: String,
  val width: Int,
  val height: Int,
  val createdAt: Long = System.currentTimeMillis(),
)
