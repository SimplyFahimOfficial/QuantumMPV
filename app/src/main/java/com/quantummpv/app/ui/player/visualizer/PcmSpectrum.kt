/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.visualizer

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-Kotlin helpers for decoded PCM capture (FongMi mpv audio callback).
 *
 * Produces spectra in the same interleaved signed-byte layout as
 * `android.media.audiofx.Visualizer` so [AudioSpectrumAnalyzer] can share one feature pipeline.
 */
object PcmSpectrum {
  const val FFT_SIZE = 512

  fun fftBytes(samples: FloatArray): ByteArray {
    if (samples.isEmpty()) return ByteArray(FFT_SIZE)
    val n = FFT_SIZE
    val real = FloatArray(n)
    val imag = FloatArray(n)
    val count = min(samples.size, n)
    val tau = (2.0 * PI).toFloat()
    for (i in 0 until count) {
      val window = 0.5f * (1f - cos(tau * i / (count - 1).coerceAtLeast(1)))
      real[i] = samples[samples.size - count + i] * window
    }
    fft(real, imag)
    val out = ByteArray(n * 2)
    val scale = 2f / n * 128f
    for (k in 0 until n) {
      val re = (real[k] * scale).coerceIn(-128f, 127f).toInt().toByte()
      val im = (imag[k] * scale).coerceIn(-128f, 127f).toInt().toByte()
      out[k * 2] = re
      out[k * 2 + 1] = im
    }
    return out
  }

  private fun fft(real: FloatArray, imag: FloatArray) {
    val n = real.size
    var j = 0
    for (i in 1 until n) {
      var bit = n shr 1
      while (j and bit != 0) {
        j = j xor bit
        bit = bit shr 1
      }
      j = j xor bit
      if (i < j) {
        val tr = real[i]; real[i] = real[j]; real[j] = tr
        val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
      }
    }
    var len = 2
    while (len <= n) {
      val angle = -2.0 * PI / len
      val wlenR = cos(angle).toFloat()
      val wlenI = sin(angle).toFloat()
      var i = 0
      while (i < n) {
        var wr = 1f
        var wi = 0f
        for (k in 0 until len / 2) {
          val u = i + k
          val v = u + len / 2
          val tr = real[v] * wr - imag[v] * wi
          val ti = real[v] * wi + imag[v] * wr
          real[v] = real[u] - tr
          imag[v] = imag[u] - ti
          real[u] += tr
          imag[u] += ti
          val nr = wr * wlenR - wi * wlenI
          wi = wr * wlenI + wi * wlenR
          wr = nr
        }
        i += len
      }
      len = len shl 1
    }
  }

  fun magnitudeSpectrum(samples: FloatArray): FloatArray {
    val bytes = fftBytes(samples)
    val mags = FloatArray(FFT_SIZE / 2)
    for (k in 1 until FFT_SIZE / 2) {
      val re = bytes[k * 2].toFloat()
      val im = bytes[k * 2 + 1].toFloat()
      mags[k] = (hypot(re, im) / 128f).coerceIn(0f, 1f)
    }
    return mags
  }

  /** Maps FFT bin magnitudes onto 64 logarithmically spaced display bands. */
  fun logBands(magnitudes: FloatArray, sampleRate: Int): FloatArray {
    val nyquist = sampleRate / 2f
    val binHz = nyquist / magnitudes.size.coerceAtLeast(1)
    val out = FloatArray(64)
    val counts = IntArray(64)
    val minLogHz = 20f
    val maxLogHz = nyquist.coerceAtMost(20000f)
    if (maxLogHz <= minLogHz || nyquist <= 0f) return out
    val logRatio = ln(maxLogHz / minLogHz)
    for (k in 1 until magnitudes.size) {
      val freq = k * binHz
      if (freq !in minLogHz..maxLogHz) continue
      val idx = ((ln(freq / minLogHz) / logRatio) * 63.99f).toInt().coerceIn(0, 63)
      out[idx] += magnitudes[k]
      counts[idx]++
    }
    for (i in 0 until 64) {
      if (counts[i] > 0) out[i] /= counts[i]
    }
    return out
  }
}
