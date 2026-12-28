package com.quantummpv.app.utils.media

import com.quantummpv.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A playlist comes from anyone; it must not open the Secure Folder or other private files. */
@RunWith(RobolectricTestRunner::class)
class M3UPrivatePathTest {
  @Test
  fun entriesInsidePrivateStorageAreDropped() {
    val secret = "/data/user/0/${BuildConfig.APPLICATION_ID}/files/secure_media/a.mp4"
    val result =
      M3UParser.parseContent("#EXTM3U\n$secret\nfile://$secret\n/storage/emulated/0/Movies/b.mp4\n") as M3UParseResult.Success

    assertEquals(listOf("/storage/emulated/0/Movies/b.mp4"), result.items.map { it.url })
  }
}
