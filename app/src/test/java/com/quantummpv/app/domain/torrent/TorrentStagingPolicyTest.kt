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
  fun manifestRoundTripsAndRejectsMalformedText() {
    val manifest = TorrentStagingManifest("abc123", 2, 1024L, "video/mp4")
    val encoded = TorrentStagingPolicy.encodeManifest(manifest)
    assertEquals(manifest, TorrentStagingPolicy.decodeManifest(encoded))
    assertEquals(TorrentStagingManifest("abc123", 0, 16L, null), TorrentStagingPolicy.decodeManifest("abc123\n0\n16\n"))
    assertEquals(null, TorrentStagingPolicy.decodeManifest(null))
    assertEquals(null, TorrentStagingPolicy.decodeManifest("abc123\nx\n16"))
    assertEquals(null, TorrentStagingPolicy.decodeManifest("abc123\n0\n-4"))
  }

  @Test
  fun fileResumePlanAndVerifiedPieceCopyKeepOnlyMatchingPieces() {
    val good = ByteArray(24) { (it * 3).toByte() }
    val p0 = spec(good, 0, 8, 0)
    val p1 = spec(good, 8, 8, 1)
    val p2 = spec(good, 16, 8, 2)
    val dir = Files.createTempDirectory("staging-file").toFile()
    try {
      val staged = File(dir, "data")
      // First two pieces written (piece 1 corrupted); piece 2 not yet written stays missing.
      val stagedBytes = good.copyOf(16)
      stagedBytes[9] = (stagedBytes[9] + 1).toByte()
      staged.writeBytes(stagedBytes)

      val plan =
        TorrentStagingPolicy.planFileResume(
          TorrentStagingKey("abc", 0),
          staged,
          listOf(p0, p1, p2),
        )
      assertFalse(plan.discardStaging)
      assertEquals(setOf(0), plan.verifiedPieces)
      assertEquals(setOf(1), plan.mismatchedPieces)
      assertEquals(setOf(1, 2), plan.neededPieces)

      val target = File(dir, "cache/selected.bin")
      val copied =
        TorrentStagingPolicy.writeVerifiedPieces(
          stagedFile = staged,
          targetFile = target,
          totalLength = 24L,
          pieces = listOf(p0, p1, p2),
          verifiedPieces = plan.verifiedPieces,
        )
      assertEquals(1, copied)
      assertEquals(24L, target.length())
      assertTrue(target.readBytes().copyOfRange(0, 8).contentEquals(good.copyOfRange(0, 8)))
    } finally {
      dir.deleteRecursively()
    }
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
