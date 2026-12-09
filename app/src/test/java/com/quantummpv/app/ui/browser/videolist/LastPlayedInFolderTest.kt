package com.quantummpv.app.ui.browser.videolist

import android.net.Uri
import com.quantummpv.app.database.entities.RecentlyPlayedEntity
import com.quantummpv.app.domain.media.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class LastPlayedInFolderTest {
  private fun video(path: String) =
    Video(
      id = 1L, title = "t", displayName = "t.mp4", path = path, uri = Uri.parse("file://$path"),
      duration = 1L, durationFormatted = "0:01", size = 1L, sizeFormatted = "1 B", dateModified = 0L,
      dateAdded = 0L, mimeType = "video/mp4", bucketId = "1", bucketDisplayName = "b", width = 1,
      height = 1, fps = 1f, resolution = "1x1",
    )

  private fun played(path: String) = RecentlyPlayedEntity(filePath = path, fileName = path.substringAfterLast('/'), timestamp = 0L)

  private val history = listOf(played("/other/x.mp4"), played("/shows/b.mp4"), played("/shows/a.mp4"))

  @Test
  fun theNewestEntryInTheListedFolderWins() {
    assertEquals("/shows/b.mp4", lastPlayedInFolder(listOf(video("/shows/a.mp4")), history))
  }

  @Test
  fun nothingUntilTheFolderHasLoaded() {
    assertNull(lastPlayedInFolder(emptyList(), history))
  }
}
