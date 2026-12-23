/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.preferences

/** One backup file offered for restore, already read from storage. */
data class BackupCandidate(
  val name: String,
  val timestampMs: Long,
  val version: Int,
  val checksumValid: Boolean,
  val payloadValid: Boolean,
  val secretEntriesPresent: Boolean = false,
)

sealed interface RestoreSelection {
  data class Selected(val candidate: BackupCandidate, val skippedCorrupt: List<String>) : RestoreSelection

  data object None : RestoreSelection
}

/** Decides whether an automatic backup should run and which candidate is safe to restore. */
object SettingsRestorePlanner {
  const val MAX_SUPPORTED_VERSION = 2
  const val MIN_AUTO_BACKUP_INTERVAL_MS = 60L * 60L * 1000L

  fun isCandidateValid(candidate: BackupCandidate): Boolean =
    candidate.version in 1..MAX_SUPPORTED_VERSION &&
      candidate.checksumValid &&
      candidate.payloadValid &&
      !candidate.secretEntriesPresent

  /**
   * Picks the newest valid backup. When the newest file is corrupt or contains secret-looking entries it is
   * skipped and the previous valid version is used instead.
   */
  fun selectNewestValid(candidates: List<BackupCandidate>): RestoreSelection {
    val ordered = candidates.sortedByDescending { it.timestampMs }
    val skipped = ArrayList<String>()
    for (candidate in ordered) {
      if (isCandidateValid(candidate)) return RestoreSelection.Selected(candidate, skipped)
      skipped += candidate.name
    }
    return RestoreSelection.None
  }

  /** Automatic backups require an explicit opt-in, actual changes, and respect the minimum interval. */
  fun shouldAutoBackup(
    autoBackupOptIn: Boolean,
    settingsChangedSinceLastBackup: Boolean,
    nowMs: Long,
    lastBackupAtMs: Long?,
  ): Boolean {
    if (!autoBackupOptIn || !settingsChangedSinceLastBackup) return false
    if (lastBackupAtMs == null) return true
    return nowMs - lastBackupAtMs >= MIN_AUTO_BACKUP_INTERVAL_MS
  }

  sealed interface RestoreOutcome {
    data class Applied(val appliedKeys: Int, val skippedKeys: Int) : RestoreOutcome

    data class Failed(val reason: String, val rolledBack: Boolean) : RestoreOutcome
  }

  /**
   * Applies settings as one atomic transaction: each accepted entry is written over a snapshot, and on
   * any failure or a later undo the snapshot is written back. A crashed restore is rolled back on next start
   * when the journal is present.
   */
  class RestoreTransaction(
    private val store: MutableMap<String, String>,
    private val writeLog: MutableList<String> = mutableListOf(),
    private val failOnKey: String? = null,
  ) {
    var journalPresent: Boolean = false
      private set
    private var snapshot: Map<String, String> = emptyMap()
    private var hasSnapshot: Boolean = false

    fun restore(entries: Map<String, String>): RestoreOutcome {
      snapshot = store.toMap()
      hasSnapshot = true
      journalPresent = true
      writeLog += "begin"
      var applied = 0
      var skipped = 0
      for ((key, value) in entries) {
        if (SettingsBackupPolicy.isProtectedKey(key) || key.contains('\u0000')) {
          skipped++
          continue
        }
        try {
          if (key == failOnKey) throw IllegalStateException("write failed for $key")
          store[key] = value
          writeLog += "set:$key"
          applied++
        } catch (e: Exception) {
          rollback()
          return RestoreOutcome.Failed(e.message ?: "Write failed", rolledBack = true)
        }
      }
      journalPresent = false
      writeLog += "commit"
      return RestoreOutcome.Applied(applied, skipped)
    }

    /** Undo a committed restore back to the snapshot taken at the start. */
    fun undo(): Boolean {
      if (!hasSnapshot) return false
      restoreSnapshot()
      journalPresent = false
      writeLog += "undo"
      return true
    }

    private fun rollback() {
      restoreSnapshot()
      journalPresent = false
      writeLog += "rollback"
    }

    private fun restoreSnapshot() {
      store.clear()
      store.putAll(snapshot)
    }

    companion object {
      /** Called on startup: a leftover journal means the process died mid-restore, so restore the snapshot. */
      fun crashRecovery(
        store: MutableMap<String, String>,
        snapshot: Map<String, String>?,
      ): Boolean {
        if (snapshot == null) return false
        store.clear()
        store.putAll(snapshot)
        return true
      }
    }
  }
}
