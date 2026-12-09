package com.quantummpv.app.utils.media

import org.junit.Assert.assertEquals
import org.junit.Test

class ProbedFpsTest {
  @Test
  fun aMissingProbeValueKeepsTheKnownFrameRate() {
    assertEquals(23.976f, probedFps(23.976f, 30f), 0f)
    assertEquals(30f, probedFps(Float.NaN, 30f), 0f)
    assertEquals(30f, probedFps(0f, 30f), 0f)
    assertEquals(0f, probedFps(Float.NaN, Float.NaN), 0f)
    assertEquals(0f, probedFps(-1f, 0f), 0f)
  }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest = org.robolectric.annotation.Config.NONE, sdk = [34])
class ProbeMergeTest {
  @Test
  fun everyEnrichmentPathKeepsTheMediaStoreSizeAndFillsOnlyAMissingOne() {
    val known = com.quantummpv.app.domain.media.plainFileVideo(java.io.File("/sdcard/a.mkv"), "video/x-matroska").copy(width = 1920, height = 1080)
    val blankProbe = MediaInfoOps.VideoMetadata(sizeBytes = 1, durationMs = 1000, width = 0, height = 0, fps = 0f, hasEmbeddedSubtitles = false)

    val kept = MetadataRetrieval.withProbe(known, blankProbe)
    assertEquals(1920 to 1080, kept.width to kept.height)

    val filled = MetadataRetrieval.withProbe(known.copy(width = 0, height = 0), blankProbe.copy(width = 1280, height = 720))
    assertEquals(1280 to 720, filled.width to filled.height)
    val partly = MetadataRetrieval.withProbe(known.copy(width = 1920, height = 0, duration = 60_000), blankProbe.copy(height = 1080, durationMs = 0))
    assertEquals(1920 to 1080, partly.width to partly.height)
    assertEquals(60_000L, partly.duration)
  }
}
