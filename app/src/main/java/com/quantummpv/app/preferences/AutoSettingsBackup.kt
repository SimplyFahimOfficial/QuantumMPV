/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.preferences

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Stores automatic settings backups in an app-private folder: one XML payload plus a sidecar SHA-256
 * checksum per backup. A backup is only written on explicit opt-in, when the exported settings differ
 * from the last backup, and at most once per [SettingsRestorePlanner.MIN_AUTO_BACKUP_INTERVAL_MS].
 */
class AutoSettingsBackup(
  private val directory: File,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private data class Metadata(
    val lastBackupAtMs: Long?,
    val lastChecksum: String?,
  )

  private data class Inspection(
    val version: Int,
    val wellFormed: Boolean,
    val secretEntriesPresent: Boolean,
  )

  suspend fun backupIfChanged(
    autoBackupOptIn: Boolean,
    writeSettings: suspend (OutputStream) -> Unit,
  ): String? {
    if (!autoBackupOptIn) return null
    val metadata = readMetadata()
    val payload =
      ByteArrayOutputStream().also { output ->
        writeSettings(output)
      }.toByteArray()
    val checksum = sha256(payload)
    val now = clock()
    if (!SettingsRestorePlanner.shouldAutoBackup(true, metadata.lastChecksum != checksum, now, metadata.lastBackupAtMs)) {
      return null
    }
    directory.mkdirs()
    val file = File(directory, "$BACKUP_PREFIX$now.xml")
    val temp = File(directory, "${file.name}.tmp")
    temp.writeBytes(payload)
    if (!temp.renameTo(file)) {
      temp.delete()
      return null
    }
    checksumFile(file).writeText(checksum)
    writeMetadata(Metadata(lastBackupAtMs = now, lastChecksum = checksum))
    prune()
    return file.name
  }

  fun newestValid(): File? {
    val withFiles =
      directory
        .listFiles { file -> file.isFile && file.name.startsWith(BACKUP_PREFIX) && file.name.endsWith(".xml") }
        ?.mapNotNull { file -> candidateFor(file)?.let { it to file } }
        .orEmpty()
    val byName = withFiles.associate { (candidate, file) -> candidate.name to file }
    val selection = SettingsRestorePlanner.selectNewestValid(withFiles.map { it.first })
    return (selection as? RestoreSelection.Selected)?.let { byName[it.candidate.name] }
  }

  fun candidates(): List<BackupCandidate> =
    directory
      .listFiles { file -> file.isFile && file.name.startsWith(BACKUP_PREFIX) && file.name.endsWith(".xml") }
      ?.mapNotNull(::candidateFor)
      .orEmpty()

  fun candidateFor(file: File): BackupCandidate? {
    val timestampMs =
      file.name
        .removePrefix(BACKUP_PREFIX)
        .removeSuffix(".xml")
        .toLongOrNull() ?: return null
    val payload = runCatching { file.readBytes() }.getOrNull() ?: return null
    val inspection = inspect(payload)
    val expected = runCatching { checksumFile(file).readText().trim() }.getOrNull()
    return BackupCandidate(
      name = file.name,
      timestampMs = timestampMs,
      version = inspection.version,
      checksumValid = expected != null && expected == sha256(payload),
      payloadValid = inspection.wellFormed,
      secretEntriesPresent = inspection.secretEntriesPresent,
    )
  }

  private fun inspect(payload: ByteArray): Inspection {
    var version = 0
    var wellFormed = false
    var secretEntriesPresent = false
    try {
      val parser = Xml.newPullParser()
      parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
      parser.setInput(payload.inputStream(), "UTF-8")
      var event = parser.eventType
      var sawRoot = false
      while (event != XmlPullParser.END_DOCUMENT) {
        if (event == XmlPullParser.START_TAG) {
          when (parser.name) {
            "mpvRxSettings" -> {
              sawRoot = true
              version = parser.getAttributeValue(null, "format")?.toIntOrNull() ?: 1
            }
            "preference" -> {
              val key = parser.getAttributeValue(null, "key")
              if (!key.isNullOrBlank() && SettingsBackupPolicy.isProtectedKey(key)) {
                secretEntriesPresent = true
              }
            }
          }
        }
        event = parser.next()
      }
      wellFormed = sawRoot
    } catch (_: Exception) {
      wellFormed = false
    }
    return Inspection(version, wellFormed, secretEntriesPresent)
  }

  private fun readMetadata(): Metadata {
    val file = metadataFile()
    if (!file.isFile) return Metadata(null, null)
    val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
    return Metadata(
      lastBackupAtMs = lines.getOrNull(0)?.toLongOrNull(),
      lastChecksum = lines.getOrNull(1)?.takeIf { it.isNotBlank() },
    )
  }

  private fun writeMetadata(metadata: Metadata) {
    metadataFile().writeText("${metadata.lastBackupAtMs ?: ""}\n${metadata.lastChecksum.orEmpty()}\n")
  }

  private fun prune() {
    val backups =
      directory
        .listFiles { file -> file.isFile && file.name.startsWith(BACKUP_PREFIX) && file.name.endsWith(".xml") }
        ?.sortedByDescending { it.name }
        ?: return
    backups.drop(MAX_BACKUPS).forEach { old ->
      old.delete()
      checksumFile(old).delete()
    }
  }

  fun journalFile(): File = File(directory, JOURNAL_NAME)

  fun writeJournal(payload: ByteArray) {
    directory.mkdirs()
    val temp = File(directory, "$JOURNAL_NAME.tmp")
    temp.writeBytes(payload)
    if (!temp.renameTo(journalFile())) {
      temp.delete()
      journalFile().writeBytes(payload)
    }
  }

  fun clearJournal() {
    journalFile().delete()
  }

  fun readJournal(): InputStream? = if (journalFile().isFile) journalFile().inputStream() else null

  private fun metadataFile(): File = File(directory, METADATA_NAME)

  private fun checksumFile(backup: File): File = File(directory, "${backup.name}.$CHECKSUM_SUFFIX")

  private fun sha256(bytes: ByteArray): String =
    MessageDigest
      .getInstance("SHA-256")
      .digest(bytes)
      .joinToString("") { "%02x".format(it) }

  companion object {
    private const val BACKUP_PREFIX = "backup-"
    private const val METADATA_NAME = "last-backup.txt"
    private const val JOURNAL_NAME = "restore.journal"
    private const val CHECKSUM_SUFFIX = "sha256"
    private const val MAX_BACKUPS = 3
  }
}
