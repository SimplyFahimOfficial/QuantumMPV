package com.quantummpv.app.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotLibraryPolicyTest {
  private fun record(id: Long, group: Long, pos: Long, at: Long, title: String = "Clip", exists: Boolean = true) =
    SnapshotRecord(id, group, pos, "/snapshots/$id.png", title, at, 1920, 1080, exists)

  @Test
  fun sortsByPositionNewestOldestAndTitle() {
    val list = listOf(record(1, 1, 3000, 10, "b"), record(2, 1, 1000, 30, "a"), record(3, 1, 2000, 20, "c"))
    assertEquals(listOf(2L, 3L, 1L), SnapshotLibraryPolicy.sort(list, SnapshotSort.POSITION).map { it.id })
    assertEquals(listOf(2L, 3L, 1L), SnapshotLibraryPolicy.sort(list, SnapshotSort.NEWEST).map { it.id })
    assertEquals(listOf(1L, 3L, 2L), SnapshotLibraryPolicy.sort(list, SnapshotSort.OLDEST).map { it.id })
    assertEquals(listOf(2L, 1L, 3L), SnapshotLibraryPolicy.sort(list, SnapshotSort.TITLE).map { it.id })
  }

  @Test
  fun groupsKeepNewestGroupFirstAndSortFramesByPosition() {
    val list = listOf(
      record(1, 1, 5000, 10),
      record(2, 2, 2000, 50),
      record(3, 1, 1000, 20),
    )
    val groups = SnapshotLibraryPolicy.groups(list)
    assertEquals(listOf(2L, 1L), groups.map { it.first })
    assertEquals(listOf(3L, 1L), groups.last().second.map { it.id })
  }

  @Test
  fun missingFilesAreReportedSeparately() {
    val (present, missing) = SnapshotLibraryPolicy.partitionMissing(
      listOf(record(1, 1, 0, 0), record(2, 1, 1000, 0, exists = false)),
    )
    assertEquals(listOf(1L), present.map { it.id })
    assertEquals(listOf(2L), missing.map { it.id })
  }

  @Test
  fun fileNamesAreTitleBasedSafeAndIncludeDimensions() {
    val name = SnapshotLibraryPolicy.fileName("My Great Film: Part 1", 3_725_000, 3840, 2160)
    assertEquals("my_great_film_part_1_01-02-05_3840x2160.png", name)
    assertTrue(SnapshotLibraryPolicy.fileName("", 0, 640, 480).startsWith("frame_00-00-00_640x480"))
    assertTrue(SnapshotLibraryPolicy.fileName("x", 0, 1, 1, "bmp").endsWith(".png"))
  }

  @Test
  fun rapidCapturesAtSamePositionMerge() {
    val first = SnapshotLibraryPolicy.mergeRapidCapture(emptyList(), record(0, 1, 1000, 10))
    assertEquals(1, first.size)
    val second = SnapshotLibraryPolicy.mergeRapidCapture(first, record(0, 1, 1000, 20))
    assertEquals(1, second.size)
    assertEquals(20L, second.single().createdAt)
  }
}
