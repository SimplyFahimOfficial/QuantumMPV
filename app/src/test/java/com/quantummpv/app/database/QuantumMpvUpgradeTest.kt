package com.quantummpv.app.database

import android.app.Application
import androidx.room.Room
import com.quantummpv.app.di.DATABASE_MIGRATIONS
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Databases from 1.4.0 (schema 25) and the 2.0.0 previews (schema 28) open with their rows intact. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class QuantumMpvUpgradeTest {
  @Test
  fun schema25UpgradesAndKeepsHistory() = upgradesAndKeepsHistory(25)

  @Test
  fun schema28UpgradesAndKeepsHistory() = upgradesAndKeepsHistory(28)

  private fun upgradesAndKeepsHistory(version: Int) {
    val context = RuntimeEnvironment.getApplication()
    val schema =
      JSONObject(javaClass.getResource("/schema$version.json")!!.readText()).getJSONObject("database")
    val name = "upgrade$version.db"
    context.openOrCreateDatabase(name, 0, null).use { db ->
      val entities = schema.getJSONArray("entities")
      for (i in 0 until entities.length()) {
        val entity = entities.getJSONObject(i)
        val table = entity.getString("tableName")

        fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", table))
        run(entity.getString("createSql"))
        entity.optJSONArray("indices")?.let { list ->
          for (j in 0 until list.length()) run(list.getJSONObject(j).getString("createSql"))
        }
        entity.optJSONArray("contentSyncTriggers")?.let { list ->
          for (j in 0 until list.length()) run(list.getString(j))
        }
      }
      // Only schema 28 has the manual audio columns.
      val (manualColumns, manualValues) = if (version >= 28) ", aidManual, externalAudio" to ", 1, ''" else "" to ""
      db.execSQL(
        "INSERT INTO PlaybackStateEntity (mediaTitle, lastPosition, playbackSpeed, videoZoom, sid, secondarySid, " +
          "subDelay, subSpeed, aid, audioDelay, timeRemaining, externalSubtitles, hasBeenWatched$manualColumns) " +
          "VALUES ('film', 42, 0, 0, 3, 0, 0, 0, 2, 0, 0, '', 0$manualValues)",
      )
      db.version = version
    }

    val room =
      Room
        .databaseBuilder(context, MpvRxDatabase::class.java, name)
        .addMigrations(*DATABASE_MIGRATIONS)
        .build()
    try {
      // Opening runs the migration, and Room then validates every table against schema 36.
      room.openHelper.writableDatabase
        .query("SELECT lastPosition, hasManualAudioSelection, manualAudioId, manualSid FROM PlaybackStateEntity")
        .use {
          it.moveToFirst()
          assertEquals(listOf(42, 3), listOf(it.getInt(0), it.getInt(3)))
          if (version >= 28) assertEquals(listOf(1, 2), listOf(it.getInt(1), it.getInt(2)))
        }
    } finally {
      room.close()
    }
  }
}
