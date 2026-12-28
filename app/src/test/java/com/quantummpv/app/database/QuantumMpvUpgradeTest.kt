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

/** A QuantumMPV 2.x database (schema 28) opens in the 3.4.0 app with its rows intact. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class QuantumMpvUpgradeTest {
  @Test
  fun schema28UpgradesAndKeepsHistory() {
    val context = RuntimeEnvironment.getApplication()
    val schema =
      JSONObject(javaClass.getResource("/schema28.json")!!.readText()).getJSONObject("database")
    context.openOrCreateDatabase("upgrade.db", 0, null).use { db ->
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
      db.execSQL(
        "INSERT INTO PlaybackStateEntity (mediaTitle, lastPosition, playbackSpeed, videoZoom, sid, secondarySid, " +
          "subDelay, subSpeed, aid, audioDelay, timeRemaining, externalSubtitles, hasBeenWatched, aidManual, externalAudio) " +
          "VALUES ('film', 42, 0, 0, 3, 0, 0, 0, 2, 0, 0, '', 0, 1, '')",
      )
      db.version = 28
    }

    val room =
      Room
        .databaseBuilder(context, MpvRxDatabase::class.java, "upgrade.db")
        .addMigrations(*DATABASE_MIGRATIONS)
        .build()
    try {
      // Opening runs the migration, and Room then validates every table against schema 36.
      room.openHelper.writableDatabase
        .query("SELECT lastPosition, hasManualAudioSelection, manualAudioId, manualSid FROM PlaybackStateEntity")
        .use {
          it.moveToFirst()
          assertEquals(listOf(42, 1, 2, 3), listOf(it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3)))
        }
    } finally {
      room.close()
    }
  }
}
