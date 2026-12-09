package com.quantummpv.app.ui.player.controls.components

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackFormatBadgesTest {
  @Test
  fun hdrMovieGetsEveryLabel() {
    assertEquals(
      listOf("4K", "HEVC", "HDR10", "Dolby Digital+", "5.1"),
      playbackFormatBadges(3840, 2160, "hevc", "pq", "bt.2020-ncl", "eac3", 6),
    )
  }

  // mpv reports colormatrix "dolbyvision" while it applies Dolby Vision metadata; without it a PQ stream reads as HDR10.
  @Test
  fun dolbyVisionWinsOverPq() {
    assertEquals(listOf("Dolby Vision"), playbackFormatBadges(null, null, null, "pq", "dolbyvision", null, null))
  }

  @Test
  fun portraitVideoIsNamedByItsShortSide() {
    assertEquals(listOf("1080p", "H.264", "AAC", "Stereo"), playbackFormatBadges(1080, 1920, "h264", "bt.1886", null, "aac", 2))
  }

  @Test
  fun coverArtAndMissingPropertiesGiveNoBadges() {
    assertEquals(emptyList<String>(), playbackFormatBadges(null, null, null, null, null, null, null))
    assertEquals(listOf("FLAC"), playbackFormatBadges(0, 0, "mjpeg", null, null, "flac", 0))
  }
}
