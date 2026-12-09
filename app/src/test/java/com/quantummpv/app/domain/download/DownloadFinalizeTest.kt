package com.quantummpv.app.domain.download

import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.database.entities.DownloadItemEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DownloadFinalizeTest {
  @get:Rule val tmp = TemporaryFolder()

  @Test
  fun finalizingNeverReplacesAnotherFile() {
    val part = tmp.newFile("a.mkv.part").apply { writeText("new") }
    val taken = tmp.newFile("a.mkv").apply { writeText("user data") }
    val failure = runCatching { AppDownloadManager.finalizeWithoutReplacing(part, taken) { "taken" } }.exceptionOrNull()
    assertEquals("taken", failure?.message)
    assertEquals("user data", taken.readText())
    assertTrue(part.isFile)

    // An empty file of that name is a reservation a killed process left behind.
    taken.writeText("")
    AppDownloadManager.finalizeWithoutReplacing(part, taken) { "taken" }
    assertEquals("new", taken.readText())
    assertFalse(part.exists())
  }

  @Test
  fun aQueuedRowIsEitherClaimedOrCancelledNeverBoth() =
    runBlocking {
      val db =
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MpvRxDatabase::class.java).allowMainThreadQueries().build()
      try {
        val dao = db.downloadItemDao()
        val id = dao.insert(DownloadItemEntity(url = "u", dirPath = "/d", fileName = "f", status = "QUEUED"))
        assertEquals(1, dao.transition(id, "QUEUED", "CANCELLED"))
        // The worker's claim after the cancel finds nothing to run.
        assertEquals(0, dao.transition(id, "QUEUED", "RUNNING"))
        assertEquals("CANCELLED", dao.findById(id)?.status)
      } finally {
        db.close()
      }
    }
}
