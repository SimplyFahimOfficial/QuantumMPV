/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.visualizer

import com.quantummpv.app.BuildConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/** Native entry points for the FongMi mpv decoded-PCM callback. */
interface PcmNative {
  fun supports(): Boolean

  fun setCaptureEnabled(enabled: Boolean): Int

  fun read(buffer: ByteBuffer, frameInfo: LongArray): Int
}

const val PCM_MAX_FRAME_BYTES = 64 * 1024
const val PCM_FRAME_INFO_COUNT = 8

object PcmFormat {
  const val U8 = 0
  const val S16 = 1
  const val S32 = 2
  const val F32 = 3
  const val S64 = 4
  const val F64 = 5

  fun sampleSize(format: Int): Int = when (format) {
    U8 -> 1
    S16 -> 2
    S32, F32 -> 4
    S64, F64 -> 8
    else -> 0
  }
}

/** Decodes one queued PCM frame into normalized mono samples in [-1, 1]. */
object PcmFrameDecoder {
  fun decode(
    buffer: ByteBuffer,
    frameInfo: LongArray,
    planeCount: Int,
    channels: Int,
    format: Int,
    sampleCount: Int,
  ): FloatArray {
    val sampleSize = PcmFormat.sampleSize(format)
    if (sampleCount <= 0 || channels <= 0 || sampleSize == 0) return FloatArray(0)
    val planeStrideBytes = sampleCount * sampleSize
    val source = buffer.duplicate().order(ByteOrder.nativeOrder())
    source.position(0)
    val planes = planeCount.coerceAtLeast(1)
    val requiredBytes = if (planes == 1) sampleCount * channels * sampleSize else planes * planeStrideBytes
    source.limit(minOf(source.capacity(), requiredBytes))
    val out = FloatArray(sampleCount)
    for (i in 0 until sampleCount) {
      var sum = 0f
      for (ch in 0 until channels) {
        val offset = if (planeCount == 1) {
          (i * channels + ch) * sampleSize
        } else {
          ch.coerceAtMost(planeCount - 1) * planeStrideBytes + i * sampleSize
        }
        sum += readSample(source, offset, format)
      }
      out[i] = sum / channels
    }
    return out
  }

  private fun readSample(buffer: ByteBuffer, offset: Int, format: Int): Float = when (format) {
    PcmFormat.U8 -> ((buffer.get(offset).toInt() and 0xFF) - 128) / 128f
    PcmFormat.S16 -> buffer.getShort(offset).toFloat() / 32768f
    PcmFormat.S32 -> buffer.getInt(offset).toFloat() / 2147483648f
    PcmFormat.F32 -> buffer.getFloat(offset)
    PcmFormat.S64 -> buffer.getLong(offset).toFloat() / 9223372036854775808f
    PcmFormat.F64 -> buffer.getDouble(offset).toFloat()
    else -> 0f
  }
}

/**
 * Reflection bridge over the FongMi [is.xyz.mpv.MPVLib] extensions. Standard and no-vulkan
 * builds do not ship these native methods, so availability is checked both by build flavor and
 * by the native library actually reporting support.
 */
object FongMiPcmNative : PcmNative {
  private val instance: Any? by lazy {
    runCatching {
      val clazz = Class.forName("is.xyz.mpv.MPVLib")
      clazz.getField("INSTANCE").get(null)
    }.getOrNull()
  }

  private fun method(name: String, vararg params: Class<*>): java.lang.reflect.Method? =
    runCatching { instance?.javaClass?.getMethod(name, *params) }.getOrNull()

  override fun supports(): Boolean {
    if (!BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS) return false
    val target = instance ?: return false
    val supportsMethod = method("supportsAudioPcm") ?: return false
    return runCatching { supportsMethod.invoke(target) as? Boolean == true }.getOrDefault(false)
  }

  override fun setCaptureEnabled(enabled: Boolean): Int {
    if (!BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS) return -1
    val target = instance ?: return -1
    val enableMethod = method("setAudioPcmCapture", java.lang.Boolean.TYPE) ?: return -1
    return runCatching { enableMethod.invoke(target, enabled) as? Int ?: -1 }.getOrDefault(-1)
  }

  override fun read(buffer: ByteBuffer, frameInfo: LongArray): Int {
    if (!BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS) return 0
    val target = instance ?: return 0
    val readMethod = method("readAudioPcm", ByteBuffer::class.java, LongArray::class.java) ?: return 0
    return runCatching { readMethod.invoke(target, buffer, frameInfo) as? Int ?: 0 }.getOrDefault(0)
  }
}

/**
 * Owns the decoded-PCM capture for one player session.
 *
 * Prefers the FongMi decoded-audio callback when the running native build actually supports it,
 * without needing RECORD_AUDIO. Calls are idempotent so surface or session recreation cannot
 * register duplicate readers, and [stop] releases the native queue when the player is hidden.
 */
class FongMiPcmCapture(
  private val features: AudioFeatures,
  private val native: PcmNative = FongMiPcmNative,
  private val pollIntervalMs: Long = 15L,
) {
  private val running = AtomicBoolean(false)
  private val lock = Any()
  private var thread: Thread? = null
  @Volatile private var generation = 0

  fun isSupported(): Boolean = native.supports()

  fun start(): Boolean = synchronized(lock) {
    if (running.get()) return false
    if (!native.supports()) return false
    if (native.setCaptureEnabled(true) != 0) return false
    val currentGeneration = ++generation
    running.set(true)
    features.markCaptureStarted()
    val worker = Thread({ readLoop(currentGeneration) }, "FongMiPcmCapture").apply { isDaemon = true }
    thread = worker
    worker.start()
    true
  }

  fun stop() = synchronized(lock) {
    if (!running.compareAndSet(true, false)) {
      if (thread == null) return
    }
    generation++
    thread?.interrupt()
    thread = null
    runCatching { native.setCaptureEnabled(false) }
    features.active = false
  }

  private fun readLoop(ownerGeneration: Int) {
    val buffer = ByteBuffer.allocateDirect(PCM_MAX_FRAME_BYTES).order(ByteOrder.nativeOrder())
    val info = LongArray(PCM_FRAME_INFO_COUNT)
    val analyzer = AudioSpectrumAnalyzer(features)
    while (running.get() && generation == ownerGeneration) {
      val bytes = native.read(buffer, info)
      if (bytes > 0) {
        val sampleRate = info[2].toInt().takeIf { it > 0 } ?: 48000
        val channels = info[3].toInt().takeIf { it > 0 } ?: 2
        val format = info[4].toInt()
        val planeCount = info[5].toInt().takeIf { it > 0 } ?: 1
        val sampleCount = info[6].toInt().takeIf { it > 0 } ?: 0
        val samples = PcmFrameDecoder.decode(buffer, info, planeCount, channels, format, sampleCount)
        if (samples.isNotEmpty()) {
          analyzer.processPcmFrame(samples, sampleRate)
        }
      } else {
        try {
          Thread.sleep(pollIntervalMs)
        } catch (_: InterruptedException) {
          return
        }
      }
    }
  }
}
