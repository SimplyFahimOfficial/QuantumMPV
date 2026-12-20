package com.quantummpv.app.utils.storage

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaScanOptionsTest {
  @Test
  fun androidDataMatchIsSegmentAware() {
    assertTrue(isAndroidDataAccessiblePath(File("/storage/emulated/0/Android")))
    assertTrue(isAndroidDataAccessiblePath(File("/storage/emulated/0/Android/data")))
    assertTrue(isAndroidDataAccessiblePath(File("/storage/emulated/0/Android/data/org.example/files")))
    assertFalse(isAndroidDataAccessiblePath(File("/storage/emulated/0/Android/database")))
    assertFalse(isAndroidDataAccessiblePath(File("/storage/emulated/0/Android/obb")))
    assertFalse(isAndroidDataAccessiblePath(File("/storage/emulated/0/myAndroid/data")))
    assertFalse(isAndroidDataAccessiblePath(File("/storage/emulated/0/Download")))
    assertFalse(isAndroidDataAccessiblePath(normalizedPath = ""))
  }

  @Test
  fun videoDurationBoundaryIsInclusive() {
    val options = MediaScanOptions(minimumVideoDurationSeconds = 60)
    assertFalse(options.includesVideo(durationMs = 59_999, sizeBytes = 1_000))
    assertTrue(options.includesVideo(durationMs = 60_000, sizeBytes = 1_000))
    assertTrue(options.includesVideo(durationMs = 60_001, sizeBytes = 1_000))
    assertTrue(options.includesVideo(durationMs = 0, sizeBytes = 1_000))
  }

  @Test
  fun videoSizeBoundaryIsInclusive() {
    val options = MediaScanOptions(minimumVideoSizeBytes = 10_000)
    assertFalse(options.includesVideo(durationMs = 60_000, sizeBytes = 9_999))
    assertTrue(options.includesVideo(durationMs = 60_000, sizeBytes = 10_000))
    assertTrue(options.includesVideo(durationMs = 60_000, sizeBytes = 10_001))
    assertTrue(options.includesVideo(durationMs = 60_000, sizeBytes = 0))
  }

  @Test
  fun scanCacheKeyChangesWithPerKindVideoFilters() {
    val base = MediaScanOptions()
    val duration = MediaScanOptions(minimumVideoDurationSeconds = 30)
    val size = MediaScanOptions(minimumVideoSizeBytes = 5_000)
    assertNotEquals(base.cacheKey, duration.cacheKey)
    assertNotEquals(base.cacheKey, size.cacheKey)
    assertNotEquals(duration.cacheKey, size.cacheKey)
    assertEquals(MediaScanOptions(minimumVideoDurationSeconds = 30).cacheKey, duration.cacheKey)
  }
}

class FolderMergePolicyTest {
  private fun folder(path: String, count: Int, modified: Long = 0L, hidden: Boolean = false) =
    com.quantummpv.app.domain.media.model.VideoFolder(
      bucketId = path,
      name = path.trimEnd('/').substringAfterLast('/'),
      path = path,
      videoCount = count,
      totalSize = count * 100L,
      totalDuration = count * 1000L,
      lastModified = modified,
      isHidden = hidden,
    )

  @Test
  fun mergesIndexedAndUnindexedUnderCanonicalIdentity() {
    val merged = FolderMergePolicy.merge(
      listOf(folder("/storage/emulated/0/Movies/", 3, 10)),
      listOf(folder("/storage/emulated/0//Movies", 3, 20, hidden = true), folder("/storage/emulated/0/Clips", 1)),
    )
    assertEquals(2, merged.size)
    val movies = merged.first { it.name == "Movies" }
    assertTrue(!movies.isHidden)
    assertEquals(3, movies.videoCount)
    assertEquals(20L, movies.lastModified)
  }

  @Test
  fun hiddenSnapshotNeverDowngradesVisibleFolder() {
    val merged = FolderMergePolicy.merge(
      listOf(folder("/storage/emulated/0/Trips", 5, 10, hidden = false)),
      listOf(folder("/storage/emulated/0/Trips", 9, 30, hidden = true)),
    )
    assertEquals(1, merged.size)
    assertTrue(!merged.single().isHidden)
    assertEquals(5, merged.single().videoCount)
  }

  @Test
  fun staleGenerationDoesNotPublish() {
    assertTrue(FolderMergePolicy.shouldPublish(scanGeneration = 4, currentGeneration = 4))
    assertTrue(!FolderMergePolicy.shouldPublish(scanGeneration = 3, currentGeneration = 4))
  }
}
