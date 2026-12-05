package com.quantummpv.app.ui.player

import com.quantummpv.app.ui.player.screenshot.ScreenshotSaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** MediaCodec's direct output: when it is used and where its Surface must sit (mpvRx 8c388a23, 0bdd6f33, 823afc1d). */
class MediaCodecEmbedTest {
  @Test
  fun startsOnlyWhenEveryRequirementHolds() {
    fun requested(
      build: Boolean = true,
      enabled: Boolean = true,
      hardware: Boolean = true,
      owned: Boolean = false,
    ) = MediaCodecEmbed.isRequested(build, enabled, hardware, owned)

    assertTrue(requested())
    // Off by default, and never on a build that cannot draw subtitles over it.
    assertFalse(requested(enabled = false))
    assertFalse(requested(build = false))
    // Software decoding cannot feed it; an mpv.conf that owns the decoder is left alone.
    assertFalse(requested(hardware = false))
    assertFalse(requested(owned = true))
  }

  @Test
  fun onlyThePlayersOwnSurfaceGetsDirectOutput() {
    assertEquals(MediaCodecEmbed.VO, MediaCodecEmbed.outputFor(MediaCodecEmbed.VO, hostsDirectOutput = true))
    // Mini player, external display and the glass texture cannot show it or its subtitle overlay.
    assertEquals("gpu", MediaCodecEmbed.outputFor(MediaCodecEmbed.VO, hostsDirectOutput = false))
    assertEquals("gpu-next", MediaCodecEmbed.outputFor("gpu-next", hostsDirectOutput = false))
    assertEquals("gpu-next", MediaCodecEmbed.outputFor("gpu-next", hostsDirectOutput = true))
  }

  @Test
  fun parsesTheRectAndRejectsAnythingElse() {
    assertEquals(MpvVideoRect(1920, 1080, 0, 140, 1920, 940), MpvVideoRect.parse("1920:1080:0:140:1920:940"))
    assertNull(MpvVideoRect.parse(null))
    assertNull(MpvVideoRect.parse(""))
    assertNull(MpvVideoRect.parse("1920:1080:0:140:1920"))
    assertNull(MpvVideoRect.parse("1920:1080:0:a:1920:940"))
    assertNull(MpvVideoRect.parse("0:1080:0:140:1920:940"))
    assertNull(MpvVideoRect.parse("1920:1080:100:140:100:940"))
  }

  @Test
  fun aLetterboxedVideoIsSizedToItsRectAndCentred() {
    // 2.40:1 film in a 16:9 viewport, shown in a container twice the viewport's size.
    val placement = MpvVideoRect.parse("1920:1080:0:140:1920:940")!!.placementIn(3840, 2160)!!
    assertEquals(3840, placement.width)
    assertEquals(1600, placement.height)
    assertEquals(0, placement.left)
    assertEquals(280, placement.top)
  }

  @Test
  fun aCroppedVideoExtendsPastTheContainerAndStaysCentred() {
    // Crop: the 4:3 picture is taller than the viewport and overflows above and below.
    val placement = MpvVideoRect.parse("1920:1080:0:-180:1920:1260")!!.placementIn(1920, 1080)!!
    assertEquals(1920, placement.width)
    assertEquals(1440, placement.height)
    assertEquals(-180, placement.top)
  }

  @Test
  fun anOffCentreRectKeepsItsPosition() {
    // Pillarboxed picture aligned to the left edge.
    val left = MpvVideoRect.parse("1920:1080:0:0:1440:1080")!!.placementIn(1920, 1080)!!
    assertEquals(1440, left.width)
    assertEquals(0, left.left)
    val right = MpvVideoRect.parse("1920:1080:480:0:1920:1080")!!.placementIn(1920, 1080)!!
    assertEquals(480, right.left)
    // Same-sized pan and offscreen placement must not be clamped to a centred bias.
    val panned = MpvVideoRect.parse("1920:1080:-100:240:1820:1320")!!.placementIn(1920, 1080)!!
    assertEquals(-100, panned.left)
    assertEquals(240, panned.top)
  }

  @Test
  fun noPlacementBeforeTheContainerIsLaidOut() {
    assertNull(MpvVideoRect.parse("1920:1080:0:140:1920:940")!!.placementIn(0, 0))
  }

  @Test
  fun directOutputScreenshotsUseTheDisplayedVideoSize() {
    assertEquals(1920 to 1080, ScreenshotSaver.directOutputFrameSize(1920, 1080, 0))
    assertEquals(1080 to 1920, ScreenshotSaver.directOutputFrameSize(1920, 1080, 90))
    assertEquals(1920 to 1080, ScreenshotSaver.directOutputFrameSize(1920, 1080, null))
    assertNull(ScreenshotSaver.directOutputFrameSize(null, 1080, 0))
    assertNull(ScreenshotSaver.directOutputFrameSize(0, 1080, 0))
  }
}
