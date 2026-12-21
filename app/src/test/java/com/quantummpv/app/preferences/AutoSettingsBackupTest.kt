/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.preferences

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.preferences.preference.AndroidPreferenceStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AutoSettingsBackupTest {
  private lateinit var context: Context
  private lateinit var database: MpvRxDatabase
  private lateinit var store: AndroidPreferenceStore
  private lateinit var advanced: AdvancedPreferences
  private lateinit var manager: SettingsManager
  private lateinit var backupDir: File

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
    database = Room.inMemoryDatabaseBuilder(context, MpvRxDatabase::class.java).allowMainThreadQueries().build()
    store = AndroidPreferenceStore(context)
    advanced = AdvancedPreferences(store)
    manager =
      SettingsManager(context, store, database) {
        AdvancedPreferences(store)
      }
    backupDir = File(context.filesDir, "settings-auto-backup")
    backupDir.deleteRecursively()
  }

  @After
  fun tearDown() {
    backupDir.deleteRecursively()
    database.close()
  }

  private fun sha256(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  private fun writeBackup(timestamp: Long, corruptChecksum: Boolean = false) {
    backupDir.mkdirs()
    val payload = runBlocking {
      ByteArrayOutputStream().also { manager.writeSettingsToXml(it) }.toByteArray()
    }
    val file = File(backupDir, "backup-$timestamp.xml")
    file.writeBytes(payload)
    File(backupDir, "${file.name}.sha256").writeText(if (corruptChecksum) "0".repeat(64) else sha256(payload))
  }

  @Test
  fun optInOffWritesNoBackup() {
    val backup = AutoSettingsBackup(backupDir) { 1_000L }
    val name =
      runBlocking {
        backup.backupIfChanged(autoBackupOptIn = false) { it.write("<mpvRxSettings/>".toByteArray()) }
      }
    assertNull(name)
    assertFalse(backupDir.exists())
  }

  @Test
  fun backupOnlyRunsWhenChangedAndIntervalElapsed() {
    var now = 1_000_000L
    val backup = AutoSettingsBackup(backupDir) { now }
    val first =
      runBlocking {
        backup.backupIfChanged(autoBackupOptIn = true) { it.write("<mpvRxSettings/>".toByteArray()) }
      }
    assertEquals("backup-$now.xml", first)

    val unchanged =
      runBlocking {
        backup.backupIfChanged(autoBackupOptIn = true) { it.write("<mpvRxSettings/>".toByteArray()) }
      }
    assertNull(unchanged)

    now += 60_000L
    val tooSoon =
      runBlocking {
        backup.backupIfChanged(autoBackupOptIn = true) { it.write("<mpvRxSettings changed='1'/>".toByteArray()) }
      }
    assertNull(tooSoon)

    now = 1_000_000L + SettingsRestorePlanner.MIN_AUTO_BACKUP_INTERVAL_MS + 1L
    val changed =
      runBlocking {
        backup.backupIfChanged(autoBackupOptIn = true) { it.write("<mpvRxSettings changed='1'/>".toByteArray()) }
      }
    assertNotNull(changed)
    assertEquals(2, backup.candidates().size)
  }

  @Test
  fun newestCorruptBackupFallsBackToPreviousValidOne() {
    advanced.enableP2pStreaming.set(true)
    writeBackup(1_000L)
    advanced.enableP2pStreaming.set(false)
    writeBackup(2_000L, corruptChecksum = true)

    val backup = AutoSettingsBackup(backupDir)
    assertEquals("backup-1000.xml", backup.newestValid()?.name)

    advanced.enableP2pStreaming.set(false)
    val result = runBlocking { manager.restoreNewestAutoBackup() }
    assertTrue(result.isSuccess)
    assertTrue(advanced.enableP2pStreaming.get())
    assertFalse(File(backupDir, "restore.journal").exists())
  }

  @Test
  fun interruptedRestoreJournalIsRolledBackOnNextStart() {
    advanced.enableP2pStreaming.set(true)
    backupDir.mkdirs()
    val snapshot =
      runBlocking {
        ByteArrayOutputStream().also { manager.writeSettingsToXml(it) }.toByteArray()
      }
    File(backupDir, "restore.journal").writeBytes(snapshot)
    advanced.enableP2pStreaming.set(false)

    val rolledBack = runBlocking { manager.recoverInterruptedAutoRestore() }
    assertTrue(rolledBack)
    assertTrue(advanced.enableP2pStreaming.get())
    assertFalse(File(backupDir, "restore.journal").exists())
  }
}
