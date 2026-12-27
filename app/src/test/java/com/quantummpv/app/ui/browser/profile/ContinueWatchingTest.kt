package com.quantummpv.app.ui.browser.profile

import android.net.Uri
import com.quantummpv.app.domain.media.model.Video
import com.quantummpv.app.ui.browser.videolist.VideoWithPlaybackInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class ContinueWatchingTest {
  private fun video(path: String) =
    Video(
      id = 1L, title = "t", displayName = "t.mp4", path = path, uri = Uri.parse("file://$path"),
      duration = 1L, durationFormatted = "0:01", size = 1L, sizeFormatted = "1 B", dateModified = 0L,
      dateAdded = 0L, mimeType = "video/mp4", bucketId = "1", bucketDisplayName = "b", width = 1,
      height = 1, fps = 1f, resolution = "1x1",
    )

  @Test
  fun onlyStartedUnfinishedVideosInHistoryOrder() {
    val history = listOf("/a", "/b", "/c", "/d", "/a").map(::video)
    val info =
      mapOf(
        "/a" to VideoWithPlaybackInfo(video("/a"), progressPercentage = 0.4f),
        "/b" to VideoWithPlaybackInfo(video("/b"), progressPercentage = 0.97f, isWatched = true),
        "/c" to VideoWithPlaybackInfo(video("/c"), progressPercentage = 0f),
        "/d" to VideoWithPlaybackInfo(video("/d"), progressPercentage = 0.1f),
      )
    assertEquals(listOf("/a", "/d"), continueWatching(history, info, limit = 15).map { it.path })
    assertEquals(listOf("/a"), continueWatching(history, info, limit = 1).map { it.path })
  }
}
