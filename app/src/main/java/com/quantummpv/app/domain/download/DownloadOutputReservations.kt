/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.download

import com.quantummpv.app.database.dao.DownloadItemDao
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

/**
 * Allocates final download names exclusively, avoiding existing files, sidecars, partials
 * and destinations already claimed by registry rows or concurrent enqueues.
 */
class DownloadOutputReservations(
  private val dao: DownloadItemDao,
) {
  data class Reservation(
    val directory: File,
    val fileName: String,
  ) {
    val file: File get() = File(directory, fileName)
    val baseName: String get() = fileName.substringBeforeLast('.')
  }

  private val mutex = Mutex()
  private val held = mutableSetOf<String>()

  suspend fun reserve(
    directory: File,
    requestedFileName: String,
  ): Reservation = mutex.withLock { allocateLocked(directory, requestedFileName) }

  /** Allocates a name and keeps the reservation lock until [block] completes, so the row insert is atomic with allocation. */
  suspend fun <T> reserveAndPublish(
    directory: File,
    requestedFileName: String,
    block: suspend (Reservation) -> T,
  ): T =
    mutex.withLock {
      val reservation = allocateLocked(directory, requestedFileName)
      try {
        block(reservation)
      } finally {
        held.remove(heldKey(canonical(reservation.directory), reservation.fileName))
      }
    }

  suspend fun release(reservation: Reservation) {
    mutex.withLock {
      held.remove(heldKey(canonical(reservation.directory), reservation.fileName))
    }
  }

  private suspend fun allocateLocked(
    directory: File,
    requestedFileName: String,
  ): Reservation {
    if (!directory.exists()) directory.mkdirs()
    if (!directory.isDirectory || !directory.canWrite()) {
      throw IOException("Download directory is not writable")
    }
    val safeRequested =
      requestedFileName
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .trim()
        .ifBlank { "download" }
    val directoryKey = canonical(directory)
    val rows = dao.getAll()
    val existing =
      directory.listFiles()?.map { it.name }
        ?: throw IOException("Could not inspect download directory")
    val reservedName =
      nextAvailable(
        safeRequested,
        directoryKey,
        rows.map { canonical(File(it.dirPath)) to it.fileName },
        existing,
      )
    held.add(heldKey(directoryKey, reservedName))
    return Reservation(directory, reservedName)
  }

  private fun nextAvailable(
    requested: String,
    directoryKey: String,
    rows: List<Pair<String, String>>,
    existing: List<String>,
  ): String {
    val requestedBase = requested.substringBeforeLast('.', requested)
    val extension =
      requested.lastIndexOf('.').let { index -> if (index > 0) requested.substring(index) else "" }
    for (attempt in 1..999) {
      val candidate = if (attempt == 1) requested else "$requestedBase ($attempt)$extension"
      if (!isTaken(candidate, directoryKey, rows, existing)) return candidate
    }
    error("No free download file name for $requested")
  }

  private fun isTaken(
    candidate: String,
    directoryKey: String,
    rows: List<Pair<String, String>>,
    existing: List<String>,
  ): Boolean {
    val lower = candidate.lowercase()
    val candidateBase = candidate.substringBeforeLast('.', candidate).lowercase()
    if (
      held.any { entry ->
        val directoryPrefix = "$directoryKey\u0000"
        if (!entry.startsWith(directoryPrefix)) return@any false
        val name = entry.removePrefix(directoryPrefix)
        val base = name.substringBeforeLast('.', name)
        name == lower ||
          name.startsWith("$lower.") ||
          base == candidateBase ||
          (name.startsWith("$candidateBase.") &&
            name.substringAfterLast('.', "") in SUBTITLE_EXTENSIONS)
      }
    ) {
      return true
    }
    if (
      existing.any { name ->
        val nameLower = name.lowercase()
        nameLower == lower ||
          nameLower.startsWith("$lower.") ||
          name.substringBeforeLast('.', name).lowercase() == candidateBase ||
          (nameLower.startsWith("$candidateBase.") &&
            nameLower.substringAfterLast('.', "") in SUBTITLE_EXTENSIONS)
      }
    ) {
      return true
    }
    return rows.any { (rowDir, rowName) ->
      rowDir == directoryKey &&
        (rowName.equals(candidate, ignoreCase = true) ||
          rowName.substringBeforeLast('.', rowName).equals(candidateBase, ignoreCase = true))
    }
  }

  private fun heldKey(
    directoryKey: String,
    fileName: String,
  ): String = "$directoryKey\u0000${fileName.lowercase()}"

  private fun canonical(file: File): String =
    runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

  private companion object {
    val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub", "sup", "idx", "txt")
  }
}
