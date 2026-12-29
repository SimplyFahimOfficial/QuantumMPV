package com.quantummpv.app.domain.archive

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ZipLegacyUriTest {
  @Test
  fun historyUrisFromQuantumMpv2StillResolveAndUnsafeOnesDoNot() {
    assertEquals("dir/v.mp4", ZipArchiveMedia.entryPathOf("archive:///sdcard/a.zip|/dir/v.mp4"))
    assertEquals("dir/v.mp4", ZipArchiveMedia.entryPathOf("archive:///sdcard/a.zip|dir/v.mp4"))
    assertNull(ZipArchiveMedia.entryPathOf("archive:///sdcard/a.zip|//etc/v.mp4"))
    assertNull(ZipArchiveMedia.entryPathOf("archive:///sdcard/a.zip|/../v.mp4"))
  }
}
