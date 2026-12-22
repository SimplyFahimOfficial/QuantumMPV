package com.quantummpv.app.database.repository

import com.quantummpv.app.database.entities.SnapshotEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotMapperTest {
  @Test
  fun entityMapsToLibraryRecordWithFileStateAndDimensions() {
    val entity = SnapshotEntity(id = 7, mediaId = "m1", groupId = 3, positionMs = 12_000, filePath = "/snap/s.png", width = 1920, height = 1080, createdAt = 99)
    val record = SnapshotMapper.toRecord(entity, title = "Film", exists = true)
    assertEquals(7L, record.id)
    assertEquals(3L, record.groupId)
    assertEquals("Film", record.title)
    assertEquals(1920, record.width)
    assertTrue(record.exists)
    assertFalse(SnapshotMapper.toRecord(entity, title = "Film", exists = false).exists)
  }
}
