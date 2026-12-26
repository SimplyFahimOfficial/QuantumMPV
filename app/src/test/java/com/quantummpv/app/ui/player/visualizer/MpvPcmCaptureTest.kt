package com.quantummpv.app.ui.player.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/** Feeds chunks to the private capture run, so the upstream file needs no test-only changes. */
class MpvPcmCaptureTest {
  private val tone = FloatArray(SAMPLES) { (0.5 * sin(2.0 * PI * TONE_BIN * it / SAMPLES)).toFloat() }

  @Test
  fun packedStereoS16PutsTheToneInItsBin() =
    assertTone(format = 2, planes = 1, bytes = SAMPLES * 4) { chunk ->
      tone.forEachIndexed { i, sample ->
        val value = (sample * 32767).toInt().toShort()
        chunk.putShort(i * 4, value).putShort(i * 4 + 2, value)
      }
    }

  @Test
  fun planarStereoFloatPutsTheToneInItsBin() =
    assertTone(format = 5, planes = 2, bytes = SAMPLES * 8) { chunk ->
      tone.forEachIndexed { i, sample -> chunk.putFloat(i * 4, sample).putFloat((SAMPLES + i) * 4, sample) }
    }

  private fun assertTone(
    format: Int,
    planes: Int,
    bytes: Int,
    fill: (ByteBuffer) -> Unit,
  ) {
    var fft = ByteArray(0)
    val type = Class.forName("${MpvPcmCapture::class.java.name}\$Run")
    val run =
      type.declaredConstructors.first { it.parameterCount == 3 }.apply { isAccessible = true }
        .newInstance({ _: ByteArray -> }, { data: ByteArray -> fft = data }, { _: Int -> })

    fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }

    fun call(
      name: String,
      arg: Any,
    ) = type.declaredMethods.first { it.name == name }.apply { isAccessible = true }.invoke(run, arg)

    fill(field("chunk").get(run) as ByteBuffer)
    val endUs = SAMPLES * 1_000_000L / RATE
    longArrayOf(0L, endUs, RATE.toLong(), 2L, format.toLong(), planes.toLong(), SAMPLES.toLong(), 1L)
      .copyInto(field("frame").get(run) as LongArray)
    field("running").setBoolean(run, true)
    call("append", bytes)
    val rate = call("cut", endUs) as Int
    assertEquals(RATE, rate)
    call("deliver", rate)

    val magnitudes = FloatArray(SAMPLES / 2) { if (it == 0) 0f else hypot(fft[2 * it].toFloat(), fft[2 * it + 1].toFloat()) }
    assertEquals(TONE_BIN, magnitudes.indices.maxByOrNull { magnitudes[it] })
    val noise = magnitudes.filterIndexed { bin, _ -> bin != TONE_BIN }.max()
    assertTrue("other bins stay quiet, got $noise", noise < magnitudes[TONE_BIN] / 10)
  }

  private companion object {
    const val SAMPLES = 1024
    const val TONE_BIN = 32
    const val RATE = 48_000
  }
}
