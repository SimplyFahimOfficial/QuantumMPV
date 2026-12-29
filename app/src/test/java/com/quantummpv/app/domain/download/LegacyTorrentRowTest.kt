package com.quantummpv.app.domain.download

import com.quantummpv.app.database.entities.DownloadItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LegacyTorrentRowTest {
  private val hash = "0123456789abcdef0123456789abcdef01234567"

  @Test
  fun a2xTorrentRowGetsItsFileIndexIntoTheMagnet() {
    val old =
      DownloadItemEntity(
        url = "magnet:?xt=urn:btih:$hash&dn=x&so=0",
        dirPath = "/d",
        fileName = "x.mkv",
        source = DownloadSources.TORRENT,
        sourceUrl = "torrent:$hash:3",
      )

    val upgraded = AppDownloadManager.upgradedTorrentRow(old)!!

    assertEquals("magnet:?xt=urn:btih:$hash&so=3", upgraded.sourceUrl)
    assertEquals("&so=3", upgraded.url.takeLast(5))
    assertEquals("the old selection is gone", 1, Regex("[?&]so=").findAll(upgraded.url).count())
    assertNull("already upgraded", AppDownloadManager.upgradedTorrentRow(upgraded))
  }
}
