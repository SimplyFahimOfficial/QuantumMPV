package com.quantummpv.app.utils.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class FolderDeletionTest {
  @get:Rule val temp = TemporaryFolder()

  private fun file(path: String) = File(temp.root, path).apply { parentFile?.mkdirs(); writeText("x") }

  @Test
  fun mediaModeRemovesMediaInSubfoldersAndKeepsEverythingElse() {
    file("show/a.mkv")
    file("show/s1/b.mp4")
    file("show/s1/notes.txt")
    file("show/empty/c.mkv")
    val outcome = FolderDeletion.deleteMatching(File(temp.root, "show")) { it.extension in setOf("mkv", "mp4") }
    assertEquals(FolderDeletion.Outcome(deletedAny = true, complete = true), outcome)
    assertTrue(File(temp.root, "show/s1/notes.txt").exists())
    assertFalse(File(temp.root, "show/s1/b.mp4").exists())
    assertFalse(File(temp.root, "show/empty").exists())
    assertTrue(File(temp.root, "show").exists())
  }

  @Test
  fun aLinkedFolderIsNeverEmptied() {
    val outside = file("outside/keep.mkv")
    file("show/a.mkv")
    Files.createSymbolicLink(File(temp.root, "show/link").toPath(), File(temp.root, "outside").toPath())
    FolderDeletion.deleteMatching(File(temp.root, "show")) { it.extension == "mkv" }
    assertTrue(outside.exists())
    val all = FolderDeletion.deleteAll(File(temp.root, "show"))
    assertTrue(all.complete)
    assertFalse(File(temp.root, "show").exists())
    assertTrue(outside.exists())
  }
}
