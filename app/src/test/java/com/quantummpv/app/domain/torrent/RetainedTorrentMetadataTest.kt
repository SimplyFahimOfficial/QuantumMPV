package com.quantummpv.app.domain.torrent

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RetainedTorrentMetadataTest {
  @get:Rule val tmp = TemporaryFolder()

  @Test
  fun keptMetadataIsFoundByItsMagnetOnly() {
    val store = RetainedTorrentMetadata(tmp.root)
    store.remember("magnet:?xt=urn:btih:aaaa", byteArrayOf(1, 2, 3))

    assertArrayEquals(byteArrayOf(1, 2, 3), store.read("magnet:?xt=urn:btih:aaaa"))
    assertNull(store.read("magnet:?xt=urn:btih:bbbb"))
    // A truncated file left by an interrupted write is rewritten.
    tmp.root.listFiles()!!.single().writeBytes(byteArrayOf(1))
    store.remember("magnet:?xt=urn:btih:aaaa", byteArrayOf(1, 2, 3))
    assertArrayEquals(byteArrayOf(1, 2, 3), store.read("magnet:?xt=urn:btih:aaaa"))
  }

  @Test
  fun theOldestFilesGoOnceTheCountOrSizeBoundIsReached() {
    val store = RetainedTorrentMetadata(tmp.root, maxFiles = 2, maxBytes = 10)
    store.remember("a", ByteArray(4))
    tmp.root.listFiles()!!.forEach { it.setLastModified(1_000L) }
    store.remember("b", ByteArray(4))
    tmp.root.listFiles()!!.filter { it.lastModified() != 1_000L }.forEach { it.setLastModified(2_000L) }
    store.remember("c", ByteArray(4))

    assertNull(store.read("a"))
    assertEquals(4, store.read("b")?.size)
    assertEquals(4, store.read("c")?.size)

    store.remember("big", ByteArray(11))
    assertNull(store.read("big"))
  }
}
