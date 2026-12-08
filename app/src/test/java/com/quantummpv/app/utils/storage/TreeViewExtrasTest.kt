package com.quantummpv.app.utils.storage

import android.os.Environment
import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.database.entities.DirectoryScanEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class TreeViewExtrasTest {
  private val root = Environment.getExternalStorageDirectory()

  @After
  fun clear() {
    TreeViewScanner.clearCache()
    File(root, "Pictures").deleteRecursively()
  }

  private fun folders(options: MediaScanOptions) =
    runBlocking {
      TreeViewScanner.getFoldersInDirectory(RuntimeEnvironment.getApplication(), root.absolutePath, options, forceFileSystemCheck = true)
    }.map { it.name }

  @Test
  fun deeplyNestedPicturesAndZipsKeepTheirFoldersOnlyWhenShown() {
    File(root, "Pictures/2024/trip/day1").mkdirs()
    File(root, "Pictures/2024/trip/day1/a.jpg").writeText("x")
    File(root, "Pictures/2024/trip/day2").mkdirs()
    File(root, "Pictures/2024/trip/day2/b.zip").writeText("x")

    TreeViewScanner.clearCache()
    assertTrue(folders(MediaScanOptions()).isEmpty())
    TreeViewScanner.clearCache()
    val extras = MediaScanOptions(includeImages = true, includeZipArchives = true)
    assertEquals(1, folders(extras).size)
    TreeViewScanner.clearCache()
    val trip =
      runBlocking {
        TreeViewScanner.getFoldersInDirectory(RuntimeEnvironment.getApplication(), File(root, "Pictures/2024/trip").absolutePath, extras, forceFileSystemCheck = true)
      }
    assertEquals(listOf("day1", "day2"), trip.map { it.name }.sorted())
  }

  @Test
  fun hiddenPicturesAndZipsAreNotBrowsableExtras() {
    val extras = MediaScanOptions(includeImages = true, includeZipArchives = true)
    assertTrue(extras.isBrowsableExtra(File("/s/a.zip")))
    assertFalse(extras.isBrowsableExtra(File("/s/.b.zip")))
    assertFalse(extras.isBrowsableExtra(File("/s/.c.jpg")))
  }

  @Test
  fun theExtrasChangeOnlyTheTreeKeyNotThePersistedIndexKey() {
    val plain = MediaScanOptions()
    val extras = MediaScanOptions(includeImages = true, includeZipArchives = true)
    assertEquals(plain.cacheKey, extras.cacheKey)
    assertNotEquals(plain.treeCacheKey, extras.treeCacheKey)
    assertEquals(plain.cacheKey, plain.treeCacheKey)
  }

  @Test
  fun rowsFromAnOlderKeyFormatArePrunedAndCurrentOnesKept() =
    runBlocking {
      val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MpvRxDatabase::class.java).allowMainThreadQueries().build()
      try {
        val dao = db.directoryScanDao()
        fun row(key: String) = DirectoryScanEntity(key, "/p/$key", "/p", "f", false, 1, 1, 0, 0, false, 0)
        dao.upsert(listOf(row(MediaScanOptions().cacheKey), row(MediaScanOptions().rootDiscoveryCacheKey), row("hiddenScanV2=false|old")))
        dao.deleteObsoleteScans(MediaScanOptions.SCAN_KEY_PREFIX, MediaScanOptions.DISCOVERY_KEY_PREFIX)
        assertEquals(1, dao.getEntries(MediaScanOptions().cacheKey).size)
        assertEquals(1, dao.getEntries(MediaScanOptions().rootDiscoveryCacheKey).size)
        assertTrue(dao.getEntries("hiddenScanV2=false|old").isEmpty())
      } finally {
        db.close()
      }
    }
}
