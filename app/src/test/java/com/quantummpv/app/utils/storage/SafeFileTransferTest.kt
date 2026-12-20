package com.quantummpv.app.utils.storage

import java.io.File
import java.io.IOException
import com.quantummpv.app.ui.browser.filesystem.TransferConfirmationPolicy
import com.quantummpv.app.ui.browser.filesystem.TransferSummary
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

class TreeTransferPolicyTest {
  @Test
  fun overlappingRootsOnSameVolumeAreDetected() {
    val primary = TreeTransferPolicy.parseTreeDocumentId("primary:Movies")!!
    val child = TreeTransferPolicy.parseTreeDocumentId("primary:Movies/2026")!!
    val sibling = TreeTransferPolicy.parseTreeDocumentId("primary:Movies2")!!
    val sdCard = TreeTransferPolicy.parseTreeDocumentId("ABCD-1234:Movies")!!
    assertTrue(TreeTransferPolicy.overlaps(primary, primary))
    assertTrue(TreeTransferPolicy.overlaps(primary, child))
    assertTrue(TreeTransferPolicy.overlaps(child, primary))
    assertFalse(TreeTransferPolicy.overlaps(primary, sibling))
    assertFalse(TreeTransferPolicy.overlaps(primary, sdCard))
    assertFalse(TreeTransferPolicy.overlaps(child, TreeTransferPolicy.parseTreeDocumentId("primary:Movies/2026/Clips")!!).not())
  }

  @Test
  fun traversalDocumentIdsAreRejected() {
    assertEquals(null, TreeTransferPolicy.parseTreeDocumentId("primary:Movies/../Music"))
    assertEquals(null, TreeTransferPolicy.parseTreeDocumentId("primary:../Secret"))
    assertEquals(null, TreeTransferPolicy.parseTreeDocumentId("no-volume"))
    assertEquals(null, TreeTransferPolicy.normalizeSegments("a/../b"))
  }

  @Test
  fun sourceUnderDestinationTreeIsDetected() {
    assertTrue(TreeTransferPolicy.isSourceUnderTree("/storage/emulated/0/Movies/a.mp4", "primary:Movies"))
    assertTrue(TreeTransferPolicy.isSourceUnderTree("/storage/emulated/0/Movies/2026/a.mp4", "primary:Movies/2026"))
    assertFalse(TreeTransferPolicy.isSourceUnderTree("/storage/emulated/0/Movies2/a.mp4", "primary:Movies"))
    assertFalse(TreeTransferPolicy.isSourceUnderTree("/storage/ABCD-1234/Movies/a.mp4", "ABCD-1234:Movies").not())
    assertFalse(TreeTransferPolicy.isSourceUnderTree("/storage/emulated/0/Movies/a.mp4", "ABCD-1234:Movies"))
  }

  @Test
  fun revokedGrantAndUnsafeChildNamesAreRejected() {
    val treeUri = "content://com.android.externalstorage.documents/tree/primary%3AMovies"
    assertTrue(TreeTransferPolicy.hasActiveGrant(setOf(treeUri), treeUri))
    assertFalse(TreeTransferPolicy.hasActiveGrant(emptySet(), treeUri))
    assertFalse(TreeTransferPolicy.isValidChildName(".."))
    assertFalse(TreeTransferPolicy.isValidChildName("a/b"))
    assertFalse(TreeTransferPolicy.isValidChildName(""))
    assertTrue(TreeTransferPolicy.isValidChildName("Season 1"))
  }

  @Test
  fun moveFailureKeepsSourceAndCleansDestination() {
    val temp = TemporaryFolder()
    temp.create()
    try {
      val source = File(temp.root, "src/a.txt").apply { parentFile?.mkdirs(); writeText("data") }
      val root = File(temp.root, "dst").apply { mkdirs() }
      val dest = File(root, "a.txt")
      val failed = SafeFileTransfer.move(source, dest, root, availableBytes = { 1L })
      assertEquals(SafeFileTransfer.Result.Failure(SafeFileTransfer.Reason.INSUFFICIENT_SPACE), failed)
      assertTrue(source.exists())
      assertFalse(dest.exists())
      assertTrue(root.listFiles()!!.isEmpty())
    } finally {
      temp.delete()
    }
  }
}

class TransferConfirmationPolicyTest {
  @Test
  fun summaryCountsExactSelectionAndFormatsSize() {
    val summary = TransferSummary(
      fileCount = 1,
      folderCount = 1,
      totalBytes = 1536L,
      destinationPath = "/storage/emulated/0/Movies",
      isMove = true,
    )
    assertEquals(2, summary.itemCount)
    assertTrue(summary.isDestructive)
    assertEquals("1.5 KB", TransferConfirmationPolicy.formatBytes(1536L))
    val text = TransferConfirmationPolicy.describe(summary)
    assertTrue(text.startsWith("Move 1 file and 1 folder"))
    assertTrue(text.contains("/storage/emulated/0/Movies"))
    val copy = TransferConfirmationPolicy.describe(summary.copy(fileCount = 0, folderCount = 0, isMove = false))
    assertTrue(copy.startsWith("Copy 0 items"))
  }
}
