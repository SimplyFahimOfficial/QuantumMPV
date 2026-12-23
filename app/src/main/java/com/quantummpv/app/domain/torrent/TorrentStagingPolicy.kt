/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.torrent

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Identity of one file inside a torrent; staging directories are keyed by this. */
data class TorrentStagingKey(
  val infoHash: String,
  val fileIndex: Int,
) {
  init {
    require(infoHash.isNotBlank() && infoHash.all { it.isLetterOrDigit() }) { "Invalid info hash" }
    require(fileIndex >= 0) { "Invalid file index" }
  }

  /** Private directory name: hash and index only, never the torrent-supplied file name. */
  val directoryName: String
    get() = "torrent_${infoHash.lowercase()}_$fileIndex"
}

data class TorrentPieceSpec(
  val index: Int,
  val offset: Long,
  val length: Int,
  val sha1Hex: String,
)

enum class PieceStatus { VERIFIED, MISSING, MISMATCH }

data class ResumePlan(
  val stagingKey: TorrentStagingKey,
  val verifiedPieces: Set<Int>,
  val neededPieces: Set<Int>,
  val mismatchedPieces: Set<Int>,
  val discardStaging: Boolean,
  val reason: String? = null,
)

/** Manifest persisted next to staged bytes so a restart can prove the staging belongs to the same file. */
data class TorrentStagingManifest(
  val infoHash: String,
  val fileIndex: Int,
  val totalLength: Long,
  val mimeType: String?,
)

enum class PublishOutcome { PUBLISHED, CONFLICT_UNRELATED_FILE, FAILED }

object TorrentStagingPolicy {
  const val PRIVATE_DIR_PREFIX = "torrent_"

  fun sha1Hex(bytes: ByteArray, length: Int = bytes.size): String {
    val digest = MessageDigest.getInstance("SHA-1").digest(bytes.copyOfRange(0, length))
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun verifyPiece(bytes: ByteArray, length: Int, spec: TorrentPieceSpec): PieceStatus =
    if (length < spec.length) {
      PieceStatus.MISSING
    } else if (sha1Hex(bytes, spec.length).equals(spec.sha1Hex, ignoreCase = true)) {
      PieceStatus.VERIFIED
    } else {
      PieceStatus.MISMATCH
    }

  /**
   * Rechecks a staged file against its manifest and piece hashes. Only verified pieces are kept; mismatched
   * pieces are discarded and only the missing or mismatched pieces are requested again after restart.
   */
  fun planResume(
    key: TorrentStagingKey,
    manifest: TorrentStagingManifest?,
    stagedData: ByteArray?,
    pieces: List<TorrentPieceSpec>,
    isCancelled: () -> Boolean = { false },
  ): ResumePlan {
    if (manifest == null || manifest.infoHash != key.infoHash || manifest.fileIndex != key.fileIndex) {
      return ResumePlan(
        stagingKey = key,
        verifiedPieces = emptySet(),
        neededPieces = pieces.map { it.index }.toSet(),
        mismatchedPieces = emptySet(),
        discardStaging = true,
        reason = "Staging does not belong to this torrent file",
      )
    }
    if (stagedData == null) {
      return ResumePlan(
        stagingKey = key,
        verifiedPieces = emptySet(),
        neededPieces = pieces.map { it.index }.toSet(),
        mismatchedPieces = emptySet(),
        discardStaging = false,
        reason = "No staged bytes yet",
      )
    }
    val verified = linkedSetOf<Int>()
    val needed = linkedSetOf<Int>()
    val mismatched = linkedSetOf<Int>()
    for (spec in pieces) {
      if (isCancelled()) break
      if (spec.offset < 0 || spec.index < 0) {
        needed += spec.index
        continue
      }
      val end = spec.offset + spec.length
      if (end > stagedData.size) {
        needed += spec.index
        continue
      }
      val slice = stagedData.copyOfRange(spec.offset.toInt(), end.toInt())
      when (verifyPiece(slice, spec.length, spec)) {
        PieceStatus.VERIFIED -> verified += spec.index
        PieceStatus.MISMATCH -> {
          mismatched += spec.index
          needed += spec.index
        }
        PieceStatus.MISSING -> needed += spec.index
      }
    }
    return ResumePlan(
      stagingKey = key,
      verifiedPieces = verified,
      neededPieces = needed,
      mismatchedPieces = mismatched,
      discardStaging = false,
    )
  }

  /**
   * Publishes a verified staged file to its destination without overwriting an unrelated same-name file.
   * Returns CONFLICT_UNRELATED_FILE and leaves both files untouched when the destination exists.
   */
  fun publish(staged: File, destination: File, ownedBySameDownload: Boolean = false): PublishOutcome {
    if (!staged.isFile) return PublishOutcome.FAILED
    if (destination.exists() && !ownedBySameDownload) return PublishOutcome.CONFLICT_UNRELATED_FILE
    val parent = destination.parentFile
    if (parent != null && !parent.exists() && !parent.mkdirs()) return PublishOutcome.FAILED
    return try {
      try {
        Files.move(staged.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
      } catch (_: Exception) {
        Files.move(staged.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
      }
      PublishOutcome.PUBLISHED
    } catch (_: Exception) {
      PublishOutcome.FAILED
    }
  }

  fun encodeManifest(manifest: TorrentStagingManifest): String =
    listOf(
      manifest.infoHash,
      manifest.fileIndex.toString(),
      manifest.totalLength.toString(),
      manifest.mimeType.orEmpty().replace('\n', ' '),
    ).joinToString("\n")

  fun decodeManifest(text: String?): TorrentStagingManifest? {
    if (text.isNullOrBlank()) return null
    val lines = text.lines()
    val infoHash = lines.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
    val fileIndex = lines.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val totalLength = lines.getOrNull(2)?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
    return TorrentStagingManifest(
      infoHash = infoHash,
      fileIndex = fileIndex,
      totalLength = totalLength,
      mimeType = lines.getOrNull(3)?.takeIf { it.isNotBlank() },
    )
  }

  /**
   * Rechecks saved private staging bytes against whole-torrent piece hashes without loading the whole file.
   * A mismatched piece discards the staging (it cannot be trusted for a resume).
   */
  fun planFileResume(key: TorrentStagingKey, stagedFile: File, pieces: List<TorrentPieceSpec>): ResumePlan {
    if (!stagedFile.isFile || stagedFile.length() <= 0L) {
      return ResumePlan(
        stagingKey = key,
        verifiedPieces = emptySet(),
        neededPieces = pieces.map { it.index }.toSet(),
        mismatchedPieces = emptySet(),
        discardStaging = false,
        reason = "No staged bytes yet",
      )
    }
    val verified = linkedSetOf<Int>()
    val needed = linkedSetOf<Int>()
    val mismatched = linkedSetOf<Int>()
    java.io.RandomAccessFile(stagedFile, "r").use { input ->
      for (spec in pieces) {
        if (spec.offset < 0 || spec.length < 0) {
          needed += spec.index
          continue
        }
        val end = spec.offset + spec.length
        if (end > stagedFile.length()) {
          needed += spec.index
          continue
        }
        val slice = ByteArray(spec.length)
        input.seek(spec.offset)
        input.readFully(slice)
        when (verifyPiece(slice, spec.length, spec)) {
          PieceStatus.VERIFIED -> verified += spec.index
          PieceStatus.MISMATCH -> {
            mismatched += spec.index
            needed += spec.index
          }
          PieceStatus.MISSING -> needed += spec.index
        }
      }
    }
    return ResumePlan(
      stagingKey = key,
      verifiedPieces = verified,
      neededPieces = needed,
      mismatchedPieces = mismatched,
      discardStaging = false,
    )
  }

  /**
   * Copies verified pieces from private staging into the fresh cache file at their torrent offsets and sizes the
   * file to the full length so libtorrent's recheck can keep those pieces.
   */
  fun writeVerifiedPieces(
    stagedFile: File,
    targetFile: File,
    totalLength: Long,
    pieces: List<TorrentPieceSpec>,
    verifiedPieces: Set<Int>,
  ): Int {
    val specs = pieces.filter { it.index in verifiedPieces }
    if (specs.isEmpty()) return 0
    val parent = targetFile.parentFile
    if (parent != null && !parent.exists() && !parent.mkdirs()) return 0
    java.io.RandomAccessFile(targetFile, "rw").use { output ->
      output.setLength(totalLength)
      java.io.RandomAccessFile(stagedFile, "r").use { input ->
        val buffer = ByteArray(128 * 1024)
        for (spec in specs) {
          input.seek(spec.offset)
          output.seek(spec.offset)
          var remaining = spec.length
          while (remaining > 0) {
            val chunk = minOf(remaining, buffer.size)
            input.readFully(buffer, 0, chunk)
            output.write(buffer, 0, chunk)
            remaining -= chunk
          }
        }
      }
    }
    return specs.size
  }

  /** Cancels and removes only the private staging directory for this torrent file. */
  fun discardStaging(privateRoot: File, key: TorrentStagingKey): Boolean {
    val dir = File(privateRoot, key.directoryName)
    if (!dir.exists()) return true
    return dir.deleteRecursively()
  }
}
