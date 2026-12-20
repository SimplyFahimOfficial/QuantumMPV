package com.quantummpv.app.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvControlPolicyTest {
  @Test
  fun scrubStepIsClampedToOneThroughOneTwentySeconds() {
    val policy = TvScrubPolicy(stepSeconds = 500)
    assertEquals(120, policy.clampedStep(500))
    assertEquals(1, policy.clampedStep(0))
    assertEquals(120, policy.stepDelta(1, 0))
    assertEquals(-120, policy.stepDelta(-1, 0))
    assertEquals(0, policy.stepDelta(0, 3))
  }

  @Test
  fun holdRepeatsAccelerateToTheFloorAndClampToDuration() {
    val policy = TvScrubPolicy(initialRepeatDelayMs = 400, minRepeatIntervalMs = 80)
    assertEquals(400, policy.repeatDelayMs(0))
    assertEquals(300, policy.repeatDelayMs(1))
    assertEquals(80, policy.repeatDelayMs(40))
    assertEquals(30, policy.stepDelta(1, 8))
    assertEquals(100, policy.targetSeconds(90, 1, 0, durationSeconds = 100))
    assertEquals(0, policy.targetSeconds(5, -1, 0, durationSeconds = 100))
  }

  @Test
  fun decoderPickerOffersAllFourModesInOrder() {
    assertEquals(
      listOf("HW+", "HW", "SW", "Auto"),
      TvDecoderChoice.entries.map { it.label },
    )
    assertTrue(TvDecoderChoice.entries.any { it.mpvValue == "no" })
  }

  @Test
  fun tvSettingsHidePlaybackOnlyAndTouchOnlyEntriesAndRestoreFocus() {
    val entries = listOf(
      TvSettingsPolicy.Entry("general"),
      TvSettingsPolicy.Entry("subtitles", requiresPlayback = true),
      TvSettingsPolicy.Entry("gestures", requiresTouchOnlyGesture = true),
      TvSettingsPolicy.Entry("hidden", visible = false),
    )
    val idle = TvSettingsPolicy.eligible(entries, isPlaying = false)
    assertEquals(listOf("general"), idle.map { it.id })
    val playing = TvSettingsPolicy.eligible(entries, isPlaying = true)
    assertEquals(listOf("general", "subtitles"), playing.map { it.id })
    assertEquals(1, TvSettingsPolicy.restoreFocus("subtitles", playing))
    assertEquals(0, TvSettingsPolicy.restoreFocus("missing", playing))
    assertEquals(-1, TvSettingsPolicy.restoreFocus("x", emptyList()))
  }
}
