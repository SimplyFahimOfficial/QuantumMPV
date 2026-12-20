package com.quantummpv.app.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRestorePlannerTest {
  private fun candidate(name: String, time: Long, valid: Boolean = true, version: Int = 2, secret: Boolean = false) =
    BackupCandidate(name, time, version, checksumValid = valid, payloadValid = valid, secretEntriesPresent = secret)

  @Test
  fun newestCorruptBackupFallsBackToPreviousValidVersion() {
    val result = SettingsRestorePlanner.selectNewestValid(
      listOf(
        candidate("settings-3.xml", 300, valid = false),
        candidate("settings-2.xml", 200, valid = true),
        candidate("settings-1.xml", 100, valid = true),
      ),
    ) as RestoreSelection.Selected
    assertEquals("settings-2.xml", result.candidate.name)
    assertEquals(listOf("settings-3.xml"), result.skippedCorrupt)
  }

  @Test
  fun secretContainingUnsupportedAndOlderChecksumFailingCandidatesAreSkipped() {
    val result = SettingsRestorePlanner.selectNewestValid(
      listOf(
        candidate("secrets.xml", 500, secret = true),
        candidate("future.xml", 400, version = 99),
        candidate("old.xml", 150, valid = true),
      ),
    ) as RestoreSelection.Selected
    assertEquals("old.xml", result.candidate.name)
    assertEquals(2, result.skippedCorrupt.size)
    assertEquals(RestoreSelection.None, SettingsRestorePlanner.selectNewestValid(listOf(candidate("bad.xml", 1, valid = false))))
  }

  @Test
  fun autoBackupRequiresOptInChangesAndInterval() {
    assertFalse(SettingsRestorePlanner.shouldAutoBackup(false, true, 0, null))
    assertFalse(SettingsRestorePlanner.shouldAutoBackup(true, false, 0, null))
    assertTrue(SettingsRestorePlanner.shouldAutoBackup(true, true, 0, null))
    assertFalse(SettingsRestorePlanner.shouldAutoBackup(true, true, 1000, 0))
    assertTrue(SettingsRestorePlanner.shouldAutoBackup(true, true, SettingsRestorePlanner.MIN_AUTO_BACKUP_INTERVAL_MS, 0))
  }

  @Test
  fun restoreIsAtomicAndRollsBackOnFailure() {
    val store = mutableMapOf("volume" to "80", "theme" to "dark")
    val log = mutableListOf<String>()
    val tx = SettingsRestorePlanner.RestoreTransaction(store, log, failOnKey = "speed")
    val outcome = tx.restore(mapOf("volume" to "40", "speed" to "2.0", "secure_folder_pin" to "1234"))
    assertTrue(outcome is SettingsRestorePlanner.RestoreOutcome.Failed)
    assertEquals("80", store["volume"])
    assertEquals("dark", store["theme"])
    assertFalse(tx.journalPresent)
    assertTrue(log.contains("rollback"))
  }

  @Test
  fun restoreSkipsProtectedKeysAndCanBeUndone() {
    val store = mutableMapOf("volume" to "80")
    val tx = SettingsRestorePlanner.RestoreTransaction(store)
    val outcome = tx.restore(mapOf("volume" to "55", "theme" to "light", "wyzie_api_key" to "x"))
    assertEquals(SettingsRestorePlanner.RestoreOutcome.Applied(appliedKeys = 2, skippedKeys = 1), outcome)
    assertEquals("55", store["volume"])
    assertEquals("light", store["theme"])
    assertTrue(tx.undo())
    assertEquals("80", store["volume"])
    assertEquals(null, store["theme"])
  }

  @Test
  fun crashRecoveryRestoresSnapshotFromJournal() {
    val store = mutableMapOf("volume" to "55", "theme" to "light")
    assertTrue(SettingsRestorePlanner.RestoreTransaction.crashRecovery(store, mapOf("volume" to "80")))
    assertEquals("80", store["volume"])
    assertFalse(store.containsKey("theme"))
    assertFalse(SettingsRestorePlanner.RestoreTransaction.crashRecovery(store, null))
  }
}
