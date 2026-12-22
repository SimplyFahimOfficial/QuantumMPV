package com.quantummpv.app.ui.player.clip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipPayloadPlannerTest {
  private val tracks = listOf(
    ContainerTrack(mpvId = 1, containerIndex = 0, format = "h264"),
    ContainerTrack(mpvId = 2, containerIndex = 1, format = "aac"),
    ContainerTrack(mpvId = 3, containerIndex = 2, format = "ass"),
    ContainerTrack(mpvId = 4, containerIndex = 3, format = "hdmv_pgs_subtitle"),
  )

  @Test
  fun mapsSelectionToContainerStreamsAndClampsEndpoints() {
    val plan = ClipPayloadPlanner.plan(
      startMs = -500,
      endMs = 20_000,
      mediaDurationMs = 10_000,
      audioMpvId = 2,
      subtitleMpvId = 3,
      tracks = tracks,
      crop = NormalizedCrop(0.1f, 0f, 0.9f, 1f),
      subtitleDelayMs = 250,
    ) as ClipExportPlanResult.Ready
    assertEquals(1, plan.audioStreamIndex)
    assertEquals(2, plan.subtitleStreamIndex)
    assertEquals(0L, plan.startUs)
    assertEquals(10_000_000L, plan.endUs)
    assertEquals(250L, plan.subtitleDelayMs)
  }

  @Test
  fun invalidRangesAndMissingTracksAreRejected() {
    assertTrue(ClipPayloadPlanner.plan(5_000, 5_000, 10_000, null, null, tracks) is ClipExportPlanResult.Invalid)
    assertTrue(ClipPayloadPlanner.plan(0, 5_000, 0, null, null, tracks) is ClipExportPlanResult.Invalid)
    assertTrue(ClipPayloadPlanner.plan(0, 5_000, 10_000, 99, null, tracks) is ClipExportPlanResult.Invalid)
    assertTrue(
      ClipPayloadPlanner.plan(0, 5_000, 10_000, null, null, tracks, NormalizedCrop(0.9f, 0f, 0.1f, 1f)) is
        ClipExportPlanResult.Invalid,
    )
  }

  @Test
  fun bitmapSubtitleBurnInIsDisclosedBeforeExport() {
    val result = ClipPayloadPlanner.plan(0, 5_000, 10_000, 2, 4, tracks) as ClipExportPlanResult.UnsupportedBurnIn
    assertTrue(result.disclosure.contains("bitmap"))
    assertTrue(ClipPayloadPlanner.isBitmapSubtitle("PGS"))
  }

  @Test
  fun embeddedAssCuesHonorDelayAndStripOverrides() {
    val ass = """
      [Events]
      Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
      Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,{\i1}Hello\Nworld{\i0}
    """.trimIndent()
    val cues = (EmbeddedCueLoader.load("ass", { ass.toByteArray() }, delayMs = 500) as EmbeddedCueLoader.Result.Loaded).cues
    assertEquals(1, cues.size)
    assertEquals(1_500L, cues.single().startMs)
    assertEquals(3_000L, cues.single().endMs)
    assertEquals("Hello\nworld", cues.single().text)
  }

  @Test
  fun embeddedLoaderIsBoundedAndHonorsCancellation() {
    val cancelled = EmbeddedCueLoader.load("srt", { "x".toByteArray() }, isCancelled = { true })
    assertTrue(cancelled is EmbeddedCueLoader.Result.Rejected)
    val bitmap = EmbeddedCueLoader.load("hdmv_pgs_subtitle", { "x".toByteArray() })
    assertTrue(bitmap is EmbeddedCueLoader.Result.Rejected)
    val oversized = EmbeddedCueLoader.load("srt", { ByteArray((EmbeddedCueLoader.MAX_BYTES + 1).toInt()) })
    assertTrue(oversized is EmbeddedCueLoader.Result.Rejected)
  }
}
