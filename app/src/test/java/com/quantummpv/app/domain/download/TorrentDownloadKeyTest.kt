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

  @Test
  fun eachTorrentFileGetsItsOwnDestination() {
    val root = java.io.File("/d")
    val key = "torrent:0123456789abcdef0123456789abcdef01234567:3"
    val free: (java.io.File) -> Boolean = { false }
    val (cd1, name1) = AppDownloadManager.torrentDestination(root, "Album", key, "Album/CD1/track01.mp3", free)
    val (cd2, name2) = AppDownloadManager.torrentDestination(root, "Album", key, "Album/CD2/track01.mp3", free)
    assertEquals("/d/Torrents/Album [01234567]/Album/CD1", cd1.path)
    assertEquals("track01.mp3", name1)
    org.junit.Assert.assertNotEquals(java.io.File(cd1, name1), java.io.File(cd2, name2))
    // An unsafe segment cannot climb out of the folder, and a taken name gets a numbered suffix.
    val (dir, name) = AppDownloadManager.torrentDestination(root, "A", key, "../x/a.mkv") { it.name == "a.mkv" }
    assertEquals("/d/Torrents/A [01234567]/x", dir.path)
    assertEquals("a (2).mkv", name)
  }
}
