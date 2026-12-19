package com.quantummpv.app.utils.storage

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RecentlyAddedQueryTest {
  @get:Rule val temp = TemporaryFolder()

  /** A MediaStore stand-in that records the sort order and serves rows newest first. */
  class FakeMediaStore : ContentProvider() {
    companion object {
      var rows: List<Array<Any?>> = emptyList()
      var sortOrder: String? = null
      var selection: String? = null
    }

    override fun onCreate() = true

    override fun query(
      uri: Uri,
      projection: Array<out String>?,
      selection: String?,
      selectionArgs: Array<out String>?,
      sortOrder: String?,
    ): Cursor {
      Companion.sortOrder = sortOrder
      Companion.selection = selection
      return MatrixCursor(projection).apply { rows.forEach { row -> addRow(projection!!.map { row[columns.indexOf(it)] }) } }
    }

    private val columns =
      listOf(
        MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATA,
        MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.DATE_MODIFIED,
        MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.WIDTH,
        MediaStore.Video.Media.HEIGHT,
      )

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
  }

  @Test
  fun readsTheNewestIndexEntriesStopsAtTheLimitAndSkipsHiddenFolders() {
    fun file(path: String) = File(temp.root, path).apply { parentFile?.mkdirs(); writeText("x") }
    val shown = (1..4).map { file("Movies/v$it.mp4") }
    val hidden = file("Secret/.x/h.mp4").also { File(it.parentFile, ".nomedia").writeText("") }
    FakeMediaStore.rows =
      listOf(hidden, shown[0], shown[1], shown[2], shown[3]).mapIndexed { index, f ->
        arrayOf(index.toLong(), f.name, f.absolutePath, 1L, 1000L, 1L, 100L - index, "video/mp4", 1920, 1080)
      }
    Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
    val videos =
      runBlocking { VideoScanUtils.getRecentlyAddedVideos(RuntimeEnvironment.getApplication(), 3, MediaScanOptions()) }
    assertEquals(shown.take(3).map { it.name }, videos.map { it.displayName })
    assertEquals("${MediaStore.Video.Media.DATE_ADDED} DESC, ${MediaStore.Video.Media._ID} DESC", FakeMediaStore.sortOrder)
    assertEquals(null, FakeMediaStore.selection)
  }
}
