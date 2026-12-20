package com.quantummpv.app.utils.storage

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafeFileTransferTest {
  @get:Rule val temp = TemporaryFolder()

  private fun file(path: String, content: String = "payload"): File =
    File(temp.root, path).apply { parentFile?.mkdirs(); writeText(content) }

  @Test
  fun copyWritesDestinationAndKeepsSource() {
    val source = file("src/a.txt", "hello world")
    val root = File(temp.root, "dst").apply { mkdirs() }
    val result = SafeFileTransfer.copy(source, File(root, "a.txt"), root)
    assertTrue(result is SafeFileTransfer.Result.Success)
    assertEquals("hello world", File(root, "a.txt").readText())
    assertTrue(source.exists())
  }

  @Test
  fun insufficientSpaceLeavesNothingBehind() {
    val source = file("src/a.txt", "0123456789")
    val root = File(temp.root, "dst").apply { mkdirs() }
    val result =
      SafeFileTransfer.copy(source, File(root, "a.txt"), root, availableBytes = { 5L })
    assertEquals(SafeFileTransfer.Result.Failure(SafeFileTransfer.Reason.INSUFFICIENT_SPACE), result)
    assertFalse(File(root, "a.txt").exists())
    assertTrue(root.listFiles()!!.isEmpty())
  }

  @Test
  fun destinationOutsideRootIsRejectedBeforeWriting() {
    val source = file("src/a.txt")
    val root = File(temp.root, "dst").apply { mkdirs() }
    val outside = File(temp.root, "outside/a.txt")
    val result = SafeFileTransfer.copy(source, outside, root)
    assertEquals(SafeFileTransfer.Result.Failure(SafeFileTransfer.Reason.DESTINATION_OUTSIDE_ROOT), result)
    assertFalse(outside.exists())
  }

  @Test
  fun existingDestinationNeedsExplicitOverwrite() {
    val source = file("src/a.txt", "new")
    val root = File(temp.root, "dst").apply { mkdirs() }
    val dest = file("dst/a.txt", "old")
    assertEquals(
      SafeFileTransfer.Result.Failure(SafeFileTransfer.Reason.DESTINATION_EXISTS),
      SafeFileTransfer.copy(source, dest, root),
    )
    assertEquals("old", dest.readText())
    val overwrite = SafeFileTransfer.copy(source, dest, root, overwrite = true)
    assertTrue(overwrite is SafeFileTransfer.Result.Success)
    assertEquals("new", dest.readText())
  }

  @Test
  fun writeFailureRollsBackTempAndKeepsSource() {
    val source = file("src/a.txt", "data")
    val root = File(temp.root, "dst").apply { mkdirs() }
    val dest = File(root, "a.txt")
    val result =
      SafeFileTransfer.copy(source, dest, root, afterWrite = { throw IOException("disk full") })
    assertEquals(SafeFileTransfer.Reason.IO_ERROR, (result as SafeFileTransfer.Result.Failure).reason)
    assertFalse(dest.exists())
    assertTrue(root.listFiles()!!.isEmpty())
    assertTrue(source.exists())
  }

  @Test
  fun moveRemovesSourceOnlyAfterSuccess() {
    val source = file("src/a.txt", "data")
    val root = File(temp.root, "dst").apply { mkdirs() }
    val dest = File(root, "a.txt")
    val failed = SafeFileTransfer.move(source, dest, root, afterWrite = { throw IOException("fail") })
    assertTrue(failed is SafeFileTransfer.Result.Failure)
    assertTrue(source.exists())

    val ok = SafeFileTransfer.move(source, dest, root)
    assertTrue(ok is SafeFileTransfer.Result.Success)
    assertFalse(source.exists())
    assertEquals("data", dest.readText())
  }
}
