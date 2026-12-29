package com.quantummpv.app.preferences

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.domain.network.NetworkConnection
import com.quantummpv.app.domain.network.NetworkProtocol
import com.quantummpv.app.preferences.preference.AndroidPreferenceStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

/**
 * A settings file is untrusted input. Importing one must never replace the Secure Folder PIN or a
 * Keystore secret, and exporting must never write them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SettingsBackupTest {
  private lateinit var context: Context
  private lateinit var database: MpvRxDatabase
  private lateinit var store: AndroidPreferenceStore
  private lateinit var secureFolder: SecureFolderPreferences
  private lateinit var player: PlayerPreferences
  private lateinit var manager: SettingsManager

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
    database = Room.inMemoryDatabaseBuilder(context, MpvRxDatabase::class.java).allowMainThreadQueries().build()
    store = AndroidPreferenceStore(context)
    secureFolder = SecureFolderPreferences(store)
    player = PlayerPreferences(store)
    manager =
      SettingsManager(context, store, database) {
        AiPreferences(store)
        SubtitlesPreferences(store)
        AdvancedPreferences(store)
        YtdlPreferences(store)
      }
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun import(xml: String): SettingsManager.ImportStats = runBlocking { manager.readSettingsFromXml(xml.byteInputStream()) }

  private fun settingsFile(vararg prefs: String) =
    """<?xml version="1.0" encoding="UTF-8"?>
      |<mpvRxSettings version="1.4.5"><preferences>
      |${prefs.joinToString("\n")}
      |</preferences></mpvRxSettings>
    """.trimMargin()

  @Test
  fun importCannotReplaceTheSecureFolderPin() {
    secureFolder.setPin("482913")

    val stats =
      import(
        settingsFile(
          """<preference key="save_position" type="boolean" value="false" />""",
          """<preference key="secure_folder_pin_hash" type="string" value="attacker-hash" />""",
          """<preference key="secure_folder_pin_salt" type="string" value="attacker-salt" />""",
          """<preference key="secure_folder_biometric_enabled" type="boolean" value="false" />""",
        ),
      )

    assertTrue(secureFolder.verifyPin("482913"))
    assertEquals(1, stats.imported)
    assertEquals(3, stats.failed)
  }

  @Test
  fun exportNeverContainsSecurityStateOrSecrets() {
    secureFolder.setPin("482913")
    secureFolder.setSecurityQuestion("pet", "rex")
    PreferenceManager.getDefaultSharedPreferences(context).edit()
      .putString("ai_openai_api_key", "mpvrx-credential:v1:abc.def")
      .putString("subdl_api_key", "plaintext-legacy-key")
      .commit()
    player.savePositionOnQuit.set(false)

    val xml = ByteArrayOutputStream().also { runBlocking { manager.writeSettingsToXml(it) } }.toString("UTF-8")

    assertFalse(xml.contains("secure_folder_"))
    assertFalse(xml.contains("api_key"))
    assertFalse(xml.contains("mpvrx-credential"))
    assertTrue(xml.contains("save_position"))
    assertTrue(xml.contains("formatVersion=\"2\""))
  }

  @Test
  fun declaredSettingsRoundTripAndUnknownOrMistypedOnesAreSkipped() {
    val stats =
      import(
        settingsFile(
          """<preference key="save_position" type="boolean" value="false" />""",
          """<preference key="save_position_typo" type="boolean" value="true" />""",
          """<preference key="player_time_to_disappear" type="string" value="soon" />""",
        ),
      )

    assertFalse(player.savePositionOnQuit.get())
    assertEquals(1, stats.imported)
    assertEquals(2, stats.failed)
    assertTrue(stats.errors.any { "save_position_typo" in it })
  }

  @Test
  fun ciphertextIsNeverImportedAndSecretKeysAreRecognised() {
    player.savePositionOnQuit.set(true)
    val stats =
      import(
        settingsFile(
          """<preference key="save_position" type="boolean" value="false" />""",
          """<preference key="custom_intro_keywords" type="string" value="mpvrx-credential:v1:a.b" />""",
        ),
      )

    assertEquals(1, stats.imported)
    assertEquals(1, stats.failed)
    assertTrue(SettingsBackupPolicy.isProtectedKey("wyzie_api_key"))
    assertTrue(SettingsBackupPolicy.isProtectedKey("spotify_sp_dc_cookie"))
    assertFalse(SettingsBackupPolicy.isProtectedKey("pinned_folders"))
  }

  @Test
  fun aQuantumMpv2BackupKeepsItsRetiredSettings() {
    PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean("audio_high_quality_artwork", true).commit()
    val xml =
      settingsFile(
        """<preference key="audio_eq5_enabled" type="boolean" value="true"/>""",
        """<preference key="audio_eq5_preset" type="string" value="ROCK"/>""",
        """<preference key="profile_layout" type="string" value="RECENTS,-PLAYLISTS"/>""",
        """<preference key="enabled_stats_page" type="int" value="6"/>""",
        """<preference key="ytdl_prefer_h264" type="boolean" value="true"/>""",
        """<preference key="online_cover_art" type="boolean" value="false"/>""",
      ).replace("""version="1.4.5"""", """version="2.0.0"""")

    val stats = import(xml)

    assertEquals(stats.errors.toString(), 0, stats.failed)
    val saved = PreferenceManager.getDefaultSharedPreferences(context)
    assertTrue(saved.getBoolean("audio_equalizer_enabled", false))
    assertEquals("RECENTS,PLAYLISTS", saved.getString("profile_section_order", null))
    assertEquals(7, saved.getInt("enabled_stats_page", -1))
    assertFalse(saved.contains("audio_eq5_enabled"))
    assertFalse(saved.contains("profile_layout"))
    assertEquals("H264", saved.getString("ytdl_codec_preference", null))
    assertFalse(saved.getBoolean("audio_high_quality_artwork", true))
  }

  @Test
  fun restoringADeletedShareRevivesItsRow() =
    runBlocking {
      val dao = database.networkConnectionDao()
      val share = NetworkConnection(name = "nas", protocol = NetworkProtocol.SMB, host = "nas", port = 445, username = "me", password = "secret")
      val id = dao.insert(share)
      val backup = ByteArrayOutputStream().also { manager.writeSettingsToXml(it) }.toByteArray()
      dao.markDeleted(id)
      assertEquals("", dao.getDeletedConnections().single().password)

      manager.readSettingsFromXml(backup.inputStream())

      assertEquals(listOf(id), dao.getAllConnectionsList().map { it.id })
    }
}
