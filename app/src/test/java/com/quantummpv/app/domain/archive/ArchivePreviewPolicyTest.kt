package com.quantummpv.app.domain.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ArchivePreviewPolicyTest {
  private fun entry(
    name: String = "images/a.jpg",
    method: ZipMethod = ZipMethod.DEFLATED,
    size: Long = 1024,
    encrypted: Boolean = false,
  ) = ArchivePreviewEntry(name, method, size, size, encrypted)

  @Test
  fun storedEntriesReuseExistingRangeAndCompressedEntriesUseTempStorage() {
    assertEquals(PreviewPlan.StoredRange, ArchivePreviewPolicy.plan(entry(method = ZipMethod.STORED)))
    assertEquals(PreviewPlan.CompressedTemp(1024), ArchivePreviewPolicy.plan(entry(method = ZipMethod.DEFLATED)))
    assertTrue(ArchivePreviewPolicy.plan(entry(method = ZipMethod.UNKNOWN)) is PreviewPlan.Rejected)
  }

  @Test
  fun traversalEncryptionAndExpansionCapsAreRejected() {
    listOf("../evil.jpg", "/etc/passwd", "a/../../b", "C:/x", "a\\..\\b").forEach { name ->
      assertTrue(name, ArchivePreviewPolicy.plan(entry(name = name)) is PreviewPlan.Rejected)
    }
    assertTrue(ArchivePreviewPolicy.plan(entry(encrypted = true)) is PreviewPlan.Rejected)
    assertTrue(ArchivePreviewPolicy.plan(entry(size = 65L * 1024 * 1024)) is PreviewPlan.Rejected)
    assertTrue(
      ArchivePreviewPolicy.plan(entry(size = 1024), PreviewBudget(maxTotalExpandedBytes = 2000), alreadyExpandedBytes = 1500) is
        PreviewPlan.Rejected,
    )
  }

  @Test
  fun copyEnforcesCapAndDeletesPartialTempOnFailure() {
    var deleted = false
    val over = ArchivePreviewPolicy.copyToTemp(
      ByteArrayInputStream(ByteArray(200)),
      ByteArrayOutputStream(),
      maxBytes = 100,
      deleteTemp = { deleted = true },
    )
    assertTrue(over is ArchivePreviewPolicy.CopyResult.Rejected)
    assertTrue(deleted)

    deleted = false
    val cancelled = ArchivePreviewPolicy.copyToTemp(
      ByteArrayInputStream(ByteArray(50)),
      ByteArrayOutputStream(),
      maxBytes = 100,
      isCancelled = { true },
      deleteTemp = { deleted = true },
    )
    assertTrue(cancelled is ArchivePreviewPolicy.CopyResult.Rejected)
    assertTrue(deleted)

    val sink = ByteArrayOutputStream()
    val ok = ArchivePreviewPolicy.copyToTemp(ByteArrayInputStream(ByteArray(80)), sink, maxBytes = 100)
    assertEquals(ArchivePreviewPolicy.CopyResult.Written(80), ok)
    assertEquals(80, sink.size())
  }
}
