package com.quantummpv.app.ui.player.screenshot

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ScreenshotTemplateTest {
  private fun name(
    filename: String?,
    path: String?,
    mediaTitle: String? = null,
    sessionTitle: String? = null,
  ) = ScreenshotTemplate.buildFileName(
    template = "%F",
    extension = "png",
    filename = filename,
    filenameNoExt = filename?.substringBeforeLast('.'),
    mediaTitle = mediaTitle,
    sessionTitle = sessionTitle,
    path = path,
  )

  @Test
  fun `a stream is named by its title, not its query-laden file name`() {
    assertEquals(
      "My Talk.png",
      name("videoplayback?expire=1&sig=abc", "https://host/videoplayback?expire=1&sig=abc", sessionTitle = "My Talk"),
    )
  }

  @Test
  fun `a stream without a title skips generic segments`() {
    assertEquals("video.png", name("master.m3u8", "https://cdn/live/master.m3u8"))
    assertEquals("Episode 4.png", name("Episode%204.mp4?token=x", "https://cdn/Episode%204.mp4?token=x"))
  }

  @Test
  fun `an ampersand in a local file name is not a stream`() {
    assertEquals("Tom & Jerry.png", name("Tom & Jerry.mkv", "/sdcard/Tom & Jerry.mkv", mediaTitle = "Other"))
  }

  @Test
  fun `a local file keeps its file name over the title`() {
    assertEquals("Movie.2020.png", name("Movie.2020.mkv", "/sdcard/Movie.2020.mkv", mediaTitle = "Some Title"))
  }
}
