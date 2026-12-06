package com.quantummpv.app.ui.browser.profile

import android.net.Uri
import com.quantummpv.app.domain.media.model.Video
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class RecentlyAddedShelfTest {
  private fun video(
    path: String,
    added: Long,
    audio: Boolean = false,
  ) = Video(
    id = path.hashCode().toLong(),
    title = path,
    displayName = path,
    path = path,
    uri = mockk<Uri>(relaxed = true),
    duration = 0,
    durationFormatted = "",
    size = 0,
    sizeFormatted = "",
    dateModified = 0,
    dateAdded = added,
    mimeType = "video/mp4",
    bucketId = "",
    bucketDisplayName = "",
    width = 0,
    height = 0,
    fps = 0f,
    resolution = "",
    isAudio = audio,
  )

  @Test
  fun newestVideosFirstWithoutMusicAndAStableOrderForTies() {
    val list = listOf(video("/a", 1), video("/song", 9, audio = true), video("/c", 5), video("/b", 5), video("/d", 3))
    assertEquals(listOf("/b", "/c", "/d"), newestVideos(list, 3).map { it.path })
  }
}
