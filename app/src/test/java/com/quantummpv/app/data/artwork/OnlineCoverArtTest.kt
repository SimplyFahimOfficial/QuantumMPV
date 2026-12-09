package com.quantummpv.app.data.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineCoverArtTest {
  @Test
  fun anAppleImageUrlIsAskedForTheLargeCover() {
    assertEquals(
      "https://is1-ssl.mzstatic.com/image/thumb/Music/ab/cd/x.jpg/1200x1200bb.jpg",
      itunesCoverUrl("https://is1-ssl.mzstatic.com/image/thumb/Music/ab/cd/x.jpg/100x100bb.jpg"),
    )
  }

  @Test
  fun anyOtherHostOrSchemeIsRefused() {
    assertNull(itunesCoverUrl("http://is1-ssl.mzstatic.com/a/100x100bb.jpg"))
    assertNull(itunesCoverUrl("https://evil.example/a/100x100bb.jpg"))
    assertNull(itunesCoverUrl("https://mzstatic.com.evil.example/a/100x100bb.jpg"))
    assertNull(itunesCoverUrl("not a url"))
  }
}
