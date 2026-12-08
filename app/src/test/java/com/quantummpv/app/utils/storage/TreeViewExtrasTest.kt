package com.quantummpv.app.utils.storage

import android.os.Environment
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
    runBlocking { TreeViewScanner.getFoldersInDirectory(RuntimeEnvironment.getApplication(), root.absolutePath, options) }.map { it.name }

  @Test
  fun deeplyNestedPicturesKeepTheirFoldersOnlyWhenImagesAreShown() {
    File(root, "Pictures/2024/trip/day1").mkdirs()
    File(root, "Pictures/2024/trip/day1/a.jpg").writeText("x")
    File(root, "Pictures/2024/trip/day2").mkdirs()
    File(root, "Pictures/2024/trip/day2/b.zip").writeText("x")

    TreeViewScanner.clearCache()
    assertTrue("Pictures" !in folders(MediaScanOptions()))
    TreeViewScanner.clearCache()
    assertTrue("Pictures" !in folders(MediaScanOptions(includeImages = false, includeZipArchives = false)))
    TreeViewScanner.clearCache()
    val shown = folders(MediaScanOptions(includeImages = true, includeZipArchives = true))
    assertTrue(shown.toString(), shown.isNotEmpty())
    // Single-child chains flatten as for media folders, so the top level shown is Pictures or a flattened descendant.
    assertEquals(1, shown.size)
  }
}
