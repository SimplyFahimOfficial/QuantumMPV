package com.quantummpv.app.domain.download

import android.app.Application
import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.database.entities.YtdlpDownloadJobEntity
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class YtdlpQueuePersistenceTest {
  @get:Rule val tmp = TemporaryFolder()

  @Test
  fun savedQueueIsRestoredAndKeptInStepWithTheList() =
    runBlocking {
      val context = RuntimeEnvironment.getApplication()
      val db = Room.inMemoryDatabaseBuilder(context, MpvRxDatabase::class.java).allowMainThreadQueries().build()
      try {
        val dao = db.ytdlpDownloadJobDao()
        val directory = tmp.newFolder("links")
        val finished = File(directory, "Done.mp4").apply { writeText("video") }
        dao.upsert(
          YtdlpDownloadJobEntity(1, "https://e.test/a", "Interrupted", directory.path, state = "RUNNING"),
        )
        dao.upsert(
          YtdlpDownloadJobEntity(
            id = 2,
            url = "https://e.test/b",
            title = "Done",
            directory = directory.path,
            state = "SUCCESS",
            outputFile = finished.path,
          ),
        )

        val engine = YtdlpDownloadEngine(context, mockk(relaxed = true), mockk(relaxed = true), dao)
        val restored = awaitValue { engine.jobs.value.takeIf { it.size == 2 } }
        assertEquals(YtdlpDownloadEngine.JobState.QUEUED, restored[0].state)
        // The old engine's "+" selector needs ffmpeg, so it falls back to the default format.
        assertNull(restored[0].formatSelector)

        val added = engine.enqueue("https://e.test/c", "New", directory, "137,140", mergeSeparateStreams = true)
        awaitValue { dao.getAll().takeIf { rows -> rows.map { it.id } == listOf(1, 2, added) } }
        engine.cancel(added)
        awaitValue { dao.getAll().takeIf { rows -> rows.last().state == "CANCELLED" } }

        engine.remove(2, deleteFiles = true)
        awaitValue { dao.getAll().takeIf { rows -> rows.map { it.id } == listOf(1, added) } }
        awaitValue { true.takeUnless { finished.exists() } }
        Unit
      } finally {
        db.close()
      }
    }

  private suspend fun <T : Any> awaitValue(read: suspend () -> T?): T =
    withTimeout(5_000) {
      var value = read()
      while (value == null) {
        delay(20)
        value = read()
      }
      value
    }
}
