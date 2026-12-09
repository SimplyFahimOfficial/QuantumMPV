package com.quantummpv.app.ui.browser.filesystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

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

  @Test
  fun linksAreNeitherFollowedNorCarried() {
    val outside = tmp.newFolder("outside").apply { File(this, "secret.mkv").writeText("x") }
    val root = tmp.newFolder("trip")
    File(root, "a.mkv").writeText("x")
    Files.createSymbolicLink(File(root, "linked").toPath(), outside.toPath())
    Files.createSymbolicLink(File(root, "linked.mkv").toPath(), File(outside, "secret.mkv").toPath())
    val linkedRoot = File(tmp.root, "alias").also { Files.createSymbolicLink(it.toPath(), root.toPath()) }

    assertEquals(mapOf("" to listOf("a.mkv")), transferContents(root).mapValues { (_, files) -> files.map { it.displayName } })
    assertTrue(transferContents(linkedRoot).isEmpty())
  }

  @Test
  fun aFolderCannotBeTransferredIntoItself() {
    val root = tmp.newFolder("trip")
    val inner = File(root, "day1").apply { mkdirs() }

    assertTrue(isTransferIntoItself(root, root))
    assertTrue(isTransferIntoItself(inner, root))
    assertTrue(isTransferIntoItself(File(tmp.root, "trip/../trip/day1"), root))
    assertFalse(isTransferIntoItself(tmp.root, root))
    assertFalse(isTransferIntoItself(tmp.newFolder("trip2"), root))
    assertEquals(listOf("trip", "day1", "deep"), transferFolderNames("trip", "day1${File.separator}deep"))
    assertEquals(listOf("trip"), transferFolderNames("trip", ""))
  }
}
