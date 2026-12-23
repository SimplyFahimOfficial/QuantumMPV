package com.quantummpv.app.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

  @Test
  fun decoderPickerCyclesAvailableModesAndMapsToHwdecValues() {
    val all = TvDecoderPickerPolicy.availableChoices(canUseDirectMediaCodec = true)
    assertEquals(TvDecoderChoice.entries, all)
    val fallback = TvDecoderPickerPolicy.availableChoices(canUseDirectMediaCodec = false)
    assertEquals(
      listOf(TvDecoderChoice.HARDWARE, TvDecoderChoice.SOFTWARE, TvDecoderChoice.AUTO),
      fallback,
    )
    assertEquals(TvDecoderChoice.HARDWARE_PLUS, TvDecoderPickerPolicy.currentChoice(true, true))
    assertEquals(TvDecoderChoice.HARDWARE, TvDecoderPickerPolicy.currentChoice(true, false))
    assertEquals(TvDecoderChoice.SOFTWARE, TvDecoderPickerPolicy.currentChoice(false, true))
    assertEquals(TvDecoderChoice.HARDWARE_PLUS, TvDecoderPickerPolicy.currentChoice(true, true, true))
    assertEquals(TvDecoderChoice.HARDWARE, TvDecoderPickerPolicy.currentChoice(true, true, false))
    assertEquals(TvDecoderChoice.HARDWARE, TvDecoderPickerPolicy.currentChoice(true, false, true))
    assertEquals(TvDecoderChoice.SOFTWARE, TvDecoderPickerPolicy.currentChoice(false, true, true))
    assertEquals(
      TvDecoderPickerPolicy.DecoderSwitches(true, true),
      TvDecoderPickerPolicy.switchesFor(TvDecoderChoice.HARDWARE_PLUS),
    )
    assertEquals(
      TvDecoderPickerPolicy.DecoderSwitches(true, false),
      TvDecoderPickerPolicy.switchesFor(TvDecoderChoice.HARDWARE),
    )
    assertEquals(
      TvDecoderPickerPolicy.DecoderSwitches(false, false),
      TvDecoderPickerPolicy.switchesFor(TvDecoderChoice.SOFTWARE),
    )
    assertNull(TvDecoderPickerPolicy.switchesFor(TvDecoderChoice.AUTO))
    assertEquals("mediacodec,mediacodec-copy,no", TvDecoderPickerPolicy.hwdecValue(TvDecoderChoice.HARDWARE_PLUS, true))
    assertEquals("mediacodec-copy,no", TvDecoderPickerPolicy.hwdecValue(TvDecoderChoice.HARDWARE_PLUS, false))
    assertEquals("no", TvDecoderPickerPolicy.hwdecValue(TvDecoderChoice.SOFTWARE, true))
    assertEquals("auto-safe", TvDecoderPickerPolicy.hwdecValue(TvDecoderChoice.AUTO, true))
    assertEquals(TvDecoderChoice.SOFTWARE, TvDecoderPickerPolicy.step(TvDecoderChoice.HARDWARE_PLUS, 1, false))
    assertEquals(TvDecoderChoice.AUTO, TvDecoderPickerPolicy.step(TvDecoderChoice.HARDWARE, -1, false))
    assertEquals(TvDecoderChoice.HARDWARE, TvDecoderPickerPolicy.step(TvDecoderChoice.HARDWARE_PLUS, 1, true))
    assertTrue(TvDecoderPickerPolicy.updatesHardwareDecoding(TvDecoderChoice.SOFTWARE))
    assertTrue(!TvDecoderPickerPolicy.updatesHardwareDecoding(TvDecoderChoice.AUTO))
  }

  @Test
  fun reorderMovesEntriesWithinBoundsAndFocusFollowsTheMovedItem() {
    val entries = listOf(
      TvSettingsPolicy.Entry("general"),
      TvSettingsPolicy.Entry("video"),
      TvSettingsPolicy.Entry("audio"),
    )
    val moved = TvSettingsPolicy.moveEntry(entries, 0, 1)
    assertEquals(listOf("video", "general", "audio"), moved.map { it.id })
    assertEquals(1, TvSettingsPolicy.restoreFocus("general", moved))
    assertEquals(entries, TvSettingsPolicy.moveEntry(entries, 0, -1))
    assertEquals(entries, TvSettingsPolicy.moveEntry(entries, 2, 1))
    assertEquals(entries, TvSettingsPolicy.moveEntry(entries, 5, 1))
    assertEquals(entries, TvSettingsPolicy.moveEntry(entries, 1, 0))
  }
}
