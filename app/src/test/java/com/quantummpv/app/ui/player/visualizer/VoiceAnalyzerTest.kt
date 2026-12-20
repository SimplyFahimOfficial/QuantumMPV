package com.quantummpv.app.ui.player.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

class VoiceAnalyzerTest {
  private fun voiceTone(count: Int = 64, sampleRate: Float = 44100f): FloatArray {
    val range = VoiceAnalyzer.voiceBandRange(count, sampleRate)
    return FloatArray(count) { i -> if (i in range) 0.8f else 0.05f }
  }

  private fun bassTone(count: Int = 64, sampleRate: Float = 44100f): FloatArray {
    val range = VoiceAnalyzer.voiceBandRange(count, sampleRate)
    return FloatArray(count) { i -> if (i in range) 0.02f else 0.8f }
  }

  @Test
  fun voiceBandCoversSpeechRangeOnly() {
    val range = VoiceAnalyzer.voiceBandRange(64, 44100f)
    assertTrue(range.first in 0 until 64)
    assertTrue(range.last in range.first until 64)
    assertTrue(range.last - range.first in 10..30)
  }

  @Test
  fun voiceShapedInputRaisesLevelAndBassDoesNot() {
    var state = VoiceAnalyzer.State.IDLE
    repeat(30) { state = VoiceAnalyzer.update(state, voiceTone(), 44100f, 1f / 60f) }
    assertTrue(state.voiceLevel > 0.5f)
    assertTrue(state.voiceActive)

    var bass = VoiceAnalyzer.State.IDLE
    repeat(30) { bass = VoiceAnalyzer.update(bass, bassTone(), 44100f, 1f / 60f) }
    assertFalse(bass.voiceActive)
    assertTrue(bass.voiceLevel < 0.05f)
  }

  @Test
  fun silenceDecaysToIdle() {
    var state = VoiceAnalyzer.State.IDLE
    repeat(30) { state = VoiceAnalyzer.update(state, voiceTone(), 44100f, 1f / 60f) }
    val silence = FloatArray(64)
    repeat(120) { state = VoiceAnalyzer.update(state, silence, 44100f, 1f / 60f) }
    assertTrue(state.voiceLevel < 0.01f)
    assertFalse(state.voiceActive)
  }

  @Test
  fun decayIsFrameRateIndependent() {
    val oneStep = VoiceAnalyzer.smoothingAlpha(1f / 30f, 0.18f)
    val twoHalfSteps =
      1f - (1f - VoiceAnalyzer.smoothingAlpha(1f / 60f, 0.18f)) * (1f - VoiceAnalyzer.smoothingAlpha(1f / 60f, 0.18f))
    assertEquals(oneStep, twoHalfSteps, 0.01f)

    val slow = VoiceAnalyzer.decayedMotion(1f, 1f / 30f, 0.5f)
    val fast =
      VoiceAnalyzer.decayedMotion(1f, 1f / 120f, 0.5f) *
        VoiceAnalyzer.decayedMotion(1f, 3f / 120f, 0.5f)
    assertEquals(0.5f.pow(1f / 30f), slow, 0.001f)
    assertEquals(slow, fast, 0.01f)
    assertTrue(abs(VoiceAnalyzer.decayedMotion(1f, 0f, 0.5f) - 1f) < 0.0001f)
  }
}
