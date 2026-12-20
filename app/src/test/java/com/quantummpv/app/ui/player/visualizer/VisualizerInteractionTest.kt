package com.quantummpv.app.ui.player.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualizerInteractionTest {
  @Test
  fun followsAPressInNormalizedCoordinatesAndReleasesSmoothly() {
    val interaction = VisualizerInteraction()
    interaction.update(1f, 0f, active = true, pressed = true)
    repeat(120) { interaction.advance(1f / 60f) }
    assertEquals(1f, interaction.x, 0.01f)
    assertEquals(1f, interaction.y, 0.01f)
    assertEquals(1f, interaction.strength, 0.01f)

    interaction.release()
    interaction.advance(1f / 60f)
    assertTrue("influence fades, it does not snap", interaction.strength in 0.01f..0.99f)
    repeat(300) { interaction.advance(1f / 60f) }
    assertEquals(0f, interaction.strength, 0.01f)
    assertEquals(0f, interaction.x, 0.01f)
  }

  @Test
  fun hoverIsWeakerThanAPress() {
    val interaction = VisualizerInteraction()
    interaction.update(0.5f, 0.5f, active = true, pressed = false)
    repeat(200) { interaction.advance(1f / 60f) }
    assertEquals(0.65f, interaction.strength, 0.02f)
  }
}

class FongMiPcmCaptureTest {
  private class FakeNative(var supported: Boolean) : PcmNative {
    val calls = mutableListOf<Boolean>()
    override fun supports(): Boolean = supported
    override fun setCaptureEnabled(enabled: Boolean): Int {
      calls += enabled
      return if (supported) 0 else -1
    }
    override fun read(buffer: java.nio.ByteBuffer, frameInfo: LongArray): Int = 0
  }

  @Test
  fun unsupportedNativeDoesNotEnableCapture() {
    val native = FakeNative(supported = false)
    val capture = FongMiPcmCapture(AudioFeatures(), native)
    assertTrue(!capture.start())
    assertTrue(native.calls.isEmpty())
  }

  @Test
  fun repeatedStartDoesNotRegisterDuplicateCapture() {
    val native = FakeNative(supported = true)
    val capture = FongMiPcmCapture(AudioFeatures(), native, pollIntervalMs = 1_000L)
    try {
      assertTrue(capture.start())
      assertTrue(!capture.start())
      assertEquals(listOf(true), native.calls)
    } finally {
      capture.stop()
      capture.stop()
    }
    assertEquals(listOf(true, false), native.calls)
  }

  @Test
  fun decodesInterleavedStereoPcm16ToMono() {
    val buffer = java.nio.ByteBuffer.allocateDirect(16).order(java.nio.ByteOrder.nativeOrder())
    buffer.putShort(16384)
    buffer.putShort(-16384)
    buffer.putShort(32767)
    buffer.putShort(0)
    val samples = PcmFrameDecoder.decode(buffer, LongArray(PCM_FRAME_INFO_COUNT), planeCount = 1, channels = 2, format = PcmFormat.S16, sampleCount = 2)
    assertEquals(2, samples.size)
    assertEquals(0f, samples[0], 0.001f)
    assertEquals(0.5f, samples[1], 0.001f)
  }

  @Test
  fun pcmSpectrumFindsToneAtItsFrequencyBin() {
    val sampleRate = 48000
    val toneHz = 4000
    val samples = FloatArray(512) { i ->
      kotlin.math.sin(2.0 * Math.PI * toneHz * i / sampleRate).toFloat()
    }
    val mags = PcmSpectrum.magnitudeSpectrum(samples)
    val peakBin = (1 until mags.size).maxByOrNull { mags[it] } ?: 0
    val peakHz = peakBin * (sampleRate / 2f) / mags.size
    assertEquals(toneHz.toFloat(), peakHz, 200f)
  }
}
