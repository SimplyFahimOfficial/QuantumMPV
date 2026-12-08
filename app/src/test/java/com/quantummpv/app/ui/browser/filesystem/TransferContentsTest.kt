package com.quantummpv.app.ui.browser.filesystem

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class TransferContentsTest {
  @get:Rule val tmp = TemporaryFolder()

  @Test
  fun copyAndMoveKeepPicturesZipsAndNestedFoldersButSkipHiddenAndOtherFiles() {
    val root = tmp.newFolder("trip")
    fun put(path: String) = File(root, path).apply { parentFile!!.mkdirs() }.writeText("x")
    put("a.mkv")
    put("cover.jpg")
    put("notes.txt")
    put("day1/b.mp3")
    put("day1/deep/c.png")
    put("day1/deep/d.zip")
    put(".thumbs/e.jpg")
    put(".f.mp4")

    val contents = transferContents(root).mapValues { (_, files) -> files.map { it.displayName }.sorted() }

    assertEquals(
      mapOf("" to listOf("a.mkv", "cover.jpg"), "day1" to listOf("b.mp3"), "day1${File.separator}deep" to listOf("c.png", "d.zip")),
      contents,
    )
  }
}
