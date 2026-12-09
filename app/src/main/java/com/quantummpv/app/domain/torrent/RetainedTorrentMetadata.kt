/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.torrent

import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest

/**
 * Verified .torrent metadata kept after a .torrent was opened, keyed by the magnet the app stores for it (mpvRx
 * ef78e6a5, reduced to playback). Reopening that magnet from history then needs no metadata exchange: one opened
 * through a temporary content grant, or served only by HTTP web seeds, where no peer can supply metadata, would
 * otherwise never start again. Lives in the app cache, so the system may clear it and backups skip it; at most
 * [maxFiles] files and [maxBytes] in total, oldest dropped first.
 */
internal class RetainedTorrentMetadata(
  private val directory: File,
  private val maxFiles: Int = 64,
  private val maxBytes: Long = 32L * 1024L * 1024L,
) {
  private fun fileFor(durableSource: String): File {
    val key = MessageDigest.getInstance("SHA-256").digest(durableSource.toByteArray()).joinToString("") { "%02x".format(it) }
    return File(directory, "$key.torrent")
  }

  /** The retained bytes for [durableSource], or null; the caller still verifies them against the info hash. */
  @Synchronized
  fun read(durableSource: String): ByteArray? =
    fileFor(durableSource)
      .takeIf { it.isFile && it.length() in 1..maxBytes }
      ?.let { file -> runCatching { AtomicFile(file).readFully() }.getOrNull() }

  @Synchronized
  fun remember(
    durableSource: String,
    payload: ByteArray,
  ) {
    if (payload.isEmpty() || payload.size > maxBytes) return
    val destination = fileFor(durableSource)
    // A file of another size was cut short by an interrupted write; it is replaced, not kept forever.
    if (destination.isFile && destination.length() == payload.size.toLong()) {
      destination.setLastModified(System.currentTimeMillis())
      return
    }
    if (!directory.isDirectory && !directory.mkdirs()) return
    val atomic = AtomicFile(destination)
    val output = atomic.startWrite()
    try {
      output.write(payload)
      atomic.finishWrite(output)
    } catch (error: Throwable) {
      atomic.failWrite(output)
      throw error
    }
    prune()
  }

  private fun prune() {
    // AtomicFile's ".new" left by an interrupted write counts too, so it is aged out like the rest.
    val files =
      directory
        .listFiles { file -> file.isFile && (file.name.endsWith(".torrent") || file.name.endsWith(".torrent.new")) }
        .orEmpty()
        .sortedByDescending(File::lastModified)
    var kept = 0
    var bytes = 0L
    files.forEach { file ->
      bytes += file.length()
      kept++
      if (kept > maxFiles || bytes > maxBytes) file.delete()
    }
  }
}
