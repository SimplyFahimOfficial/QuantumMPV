package com.quantummpv.app.domain.download

import android.app.Application
import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.database.entities.DownloadItemEntity
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DownloadCancelTest {
  @Test
  fun cancellingAQueuedDownloadEndsItAndTheWorkerNeverRunsIt() =
    runBlocking {
      val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MpvRxDatabase::class.java).allowMainThreadQueries().build()
      try {
        val dao = db.downloadItemDao()
        val manager = AppDownloadManager(RuntimeEnvironment.getApplication(), dao, mockk(relaxed = true), mockk(relaxed = true))
        val id = dao.insert(DownloadItemEntity(url = "http://127.0.0.1:9/x.mkv", dirPath = "/d", fileName = "x.mkv", status = "QUEUED"))
        // The worker read the row while it was still queued; the Cancel then lands before it claims the row.
        val staleCopy = dao.findById(id)!!
        manager.cancel(id)
        withTimeout(30_000) { while (dao.findById(id)?.status != "CANCELLED") kotlinx.coroutines.delay(20) }
        manager.runDownload(staleCopy) {}
        // A claim that overwrote the row would have started it (and failed on the unreachable URL).
        assertEquals("CANCELLED", dao.findById(id)?.status)
        withTimeout(30_000) { manager.drainQueue {} }
        assertEquals("CANCELLED", dao.findById(id)?.status)
      } finally {
        db.close()
      }
    }
}
