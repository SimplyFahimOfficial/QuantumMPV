package com.quantummpv.app.domain.download

import android.app.Application
import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.database.entities.DownloadItemEntity
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DownloadRemoveTest {
  @Test
  fun onlyAFinishedDownloadDeletesTheFileAtItsName() =
    runBlocking {
      val context = RuntimeEnvironment.getApplication()
      val db = Room.inMemoryDatabaseBuilder(context, MpvRxDatabase::class.java).allowMainThreadQueries().build()
      try {
        val dao = db.downloadItemDao()
        val manager = AppDownloadManager(context, dao, mockk(relaxed = true), mockk(relaxed = true))
        for ((status, kept) in listOf("FAILED" to true, "SUCCESS" to false)) {
          val file = File(context.cacheDir, "$status.mkv").apply { writeText("x") }
          val id =
            dao.insert(DownloadItemEntity(url = "http://h/x", dirPath = file.parent!!, fileName = file.name, status = status))
          manager.remove(AppDownload(dao.findById(id)!!), deleteFile = true)
          withTimeout(5_000) { while (dao.findById(id) != null || (!kept && file.exists())) delay(20) }
          delay(100)
          assertEquals(status, kept, file.exists())
        }
      } finally {
        db.close()
      }
    }
}
