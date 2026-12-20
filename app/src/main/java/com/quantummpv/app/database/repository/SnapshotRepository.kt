/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.database.repository

import com.quantummpv.app.database.dao.SnapshotDao
import com.quantummpv.app.database.entities.SnapshotEntity
import com.quantummpv.app.domain.player.SnapshotLibraryPolicy
import com.quantummpv.app.domain.player.SnapshotRecord
import com.quantummpv.app.domain.player.SnapshotSort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** Maps stored snapshot rows into the library view model while keeping title and missing-file state explicit. */
object SnapshotMapper {
  fun toRecord(entity: SnapshotEntity, title: String, exists: Boolean): SnapshotRecord =
    SnapshotRecord(
      id = entity.id,
      groupId = entity.groupId,
      positionMs = entity.positionMs,
      filePath = entity.filePath,
      title = title,
      createdAt = entity.createdAt,
      width = entity.width,
      height = entity.height,
      exists = exists,
    )
}

class SnapshotRepository(
  private val dao: SnapshotDao,
  private val fileExists: (String) -> Boolean = { File(it).isFile },
) {
  fun observeLibrary(mediaId: String, title: String, sort: SnapshotSort): Flow<List<SnapshotRecord>> =
    dao.observeForMedia(mediaId).map { rows ->
      SnapshotLibraryPolicy.sort(
        rows.map { SnapshotMapper.toRecord(it, title, fileExists(it.filePath)) },
        sort,
      ).filter { it.exists }
    }

  suspend fun saveSnapshot(
    mediaId: String,
    groupId: Long,
    positionMs: Long,
    directory: File,
    title: String,
    width: Int,
    height: Int,
  ): SnapshotEntity {
    val fileName = SnapshotLibraryPolicy.fileName(title, positionMs, width, height)
    val target = File(directory, fileName)
    var candidate = 1
    var unique = target
    while (unique.exists() && dao.findByPath(unique.absolutePath) != null) {
      unique = File(directory, "${fileName.substringBeforeLast('.')}_$candidate.png")
      candidate++
    }
    return SnapshotEntity(
      mediaId = mediaId,
      groupId = groupId,
      positionMs = positionMs,
      filePath = unique.absolutePath,
      width = width,
      height = height,
    ).also { dao.insert(it) }
  }

  suspend fun moveToGroup(id: Long, groupId: Long) = dao.moveToGroup(id, groupId)

  suspend fun delete(id: Long) = dao.delete(id)
}
