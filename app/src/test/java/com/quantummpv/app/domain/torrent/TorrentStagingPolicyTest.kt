package com.quantummpv.app.domain.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TorrentStagingPolicyTest {
  private fun spec(bytes: ByteArray, offset: Int, length: Int, index: Int) =
    TorrentPieceSpec(index, offset.toLong(), length, TorrentStagingPolicy.sha1Hex(bytes.copyOfRange(offset, offset + length)))

  @Test
  fun stagingDirectoryIsKeyedOnlyByHashAndIndex() {
    val key = TorrentStagingKey("ABC123", 2)
    assertEquals("torrent_abc123_2", key.directoryName)
    assertTrue(runCatching { TorrentStagingKey("../bad", 0) }.isFailure)
    assertTrue(runCatching { TorrentStagingKey("abc", -1) }.isFailure)
  }

  @Test
  fun resumeKeepsVerifiedPiecesAndDiscardsMismatchedOnes() {
    val good = ByteArray(16) { it.toByte() }
    val data = good.copyOf()
    val p0 = spec(good, 0, 8, 0)
    val p1 = spec(good, 8, 8, 1)
    // Corrupt the second piece in staging.
    data[10] = 99
    val result = TorrentStagingPolicy.planResume(
      key = TorrentStagingKey("abc", 0),
      manifest = TorrentStagingManifest("abc", 0, 16, "video/mp4"),
      stagedData = data,
      pieces = listOf(p0, p1),
    )
    assertFalse(result.discardStaging)
    assertEquals(setOf(0), result.verifiedPieces)
    assertEquals(setOf(1), result.mismatchedPieces)
    assertEquals(setOf(1), result.neededPieces)
  }

  @Test
  fun resumeDiscardsStagingForAnotherTorrentOrFile() {
    val result = TorrentStagingPolicy.planResume(
      key = TorrentStagingKey("abc", 1),
      manifest = TorrentStagingManifest("abc", 0, 16, null),
      stagedData = ByteArray(16),
      pieces = listOf(TorrentPieceSpec(0, 0, 16, "00")),
    )
    assertTrue(result.discardStaging)
    assertEquals(setOf(0), result.neededPieces)
  }

  @Test
  fun missingStagedBytesNeedAllPiecesWithoutDiscardingManifest() {
    val result = TorrentStagingPolicy.planResume(
      key = TorrentStagingKey("abc", 0),
      manifest = TorrentStagingManifest("abc", 0, 8, null),
      stagedData = null,
      pieces = listOf(TorrentPieceSpec(0, 0, 8, "00")),
    )
    assertFalse(result.discardStaging)
    assertEquals(setOf(0), result.neededPieces)
    assertTrue(result.verifiedPieces.isEmpty())
  }

  @Test
  fun publishPreservesUnrelatedSameNameFileAndReplacesOwnedTarget() {
    val dir = Files.createTempDirectory("torrent-staging").toFile()
    try {
      val staged = File(dir, "staged.part").apply { writeText("new content") }
      val destination = File(dir, "movie.mp4").apply { writeText("user file") }
      assertEquals(PublishOutcome.CONFLICT_UNRELATED_FILE, TorrentStagingPolicy.publish(staged, destination, ownedBySameDownload = false))
      assertEquals("user file", destination.readText())
      assertTrue(staged.exists())
      assertEquals(PublishOutcome.PUBLISHED, TorrentStagingPolicy.publish(staged, destination, ownedBySameDownload = true))
      assertEquals("new content", destination.readText())
      assertFalse(staged.exists())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun discardOnlyRemovesOwnStagingDirectory() {
    val root = Files.createTempDirectory("torrent-root").toFile()
    try {
      val mine = File(root, TorrentStagingKey("abc", 0).directoryName).apply { mkdirs() }
      val other = File(root, TorrentStagingKey("abc", 1).directoryName).apply { mkdirs() }
      File(mine, "data.part").writeText("x")
      assertTrue(TorrentStagingPolicy.discardStaging(root, TorrentStagingKey("abc", 0)))
      assertFalse(mine.exists())
      assertTrue(other.exists())
    } finally {
      root.deleteRecursively()
    }
  }
}
