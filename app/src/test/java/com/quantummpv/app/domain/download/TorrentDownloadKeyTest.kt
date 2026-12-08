package com.quantummpv.app.domain.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TorrentDownloadKeyTest {
  @Test
  fun aTorrentFileIsKeyedByItsInfoHashAndIndex() {
    val hash = "0123456789ABCDEF0123456789ABCDEF01234567"
    val key = AppDownloadManager.torrentDownloadKey("magnet:?xt=urn:btih:$hash&dn=x", 3)
    assertEquals("torrent:${hash.lowercase()}:3", key)
    assertEquals(3, AppDownloadManager.torrentFileIndex(key))
    assertNull(AppDownloadManager.torrentDownloadKey("https://example.com/a.mkv", 0))
    assertNull(AppDownloadManager.torrentDownloadKey("magnet:?xt=urn:btih:$hash", -1))
    assertNull(AppDownloadManager.torrentFileIndex("https://example.com/a.mkv"))
  }
}
