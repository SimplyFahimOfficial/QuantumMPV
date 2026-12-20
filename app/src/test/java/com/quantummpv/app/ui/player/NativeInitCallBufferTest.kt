/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeInitCallBufferTest {
  @Test
  fun flushesRuntimeWritesInIssueOrderSoAnime4KPrecedesHdrToys() {
    val buffer = NativeInitCallBuffer()
    buffer.enqueue(NativeInitCallBuffer.Call.StringProperty("glsl-shaders", "/anime4k.glsl"))
    buffer.enqueue(NativeInitCallBuffer.Call.Command(listOf("change-list", "glsl-shaders", "append", "/hdr-toys.glsl")))

    val applied = mutableListOf<NativeInitCallBuffer.Call>()
    buffer.flush { applied += it }

    assertEquals(
      listOf(
        NativeInitCallBuffer.Call.StringProperty("glsl-shaders", "/anime4k.glsl"),
        NativeInitCallBuffer.Call.Command(listOf("change-list", "glsl-shaders", "append", "/hdr-toys.glsl")),
      ),
      applied,
    )
    assertTrue(buffer.isEmpty)
  }

  @Test
  fun preservesEveryPropertyTypeAndValue() {
    val buffer = NativeInitCallBuffer()
    buffer.enqueue(NativeInitCallBuffer.Call.IntProperty("vid", 2))
    buffer.enqueue(NativeInitCallBuffer.Call.DoubleProperty("speed", 1.25))
    buffer.enqueue(NativeInitCallBuffer.Call.FloatProperty("volume", 80f))
    buffer.enqueue(NativeInitCallBuffer.Call.BooleanProperty("pause", true))

    val applied = mutableListOf<NativeInitCallBuffer.Call>()
    buffer.flush { applied += it }

    assertEquals(4, applied.size)
    assertEquals(NativeInitCallBuffer.Call.IntProperty("vid", 2), applied[0])
    assertEquals(NativeInitCallBuffer.Call.DoubleProperty("speed", 1.25), applied[1])
    assertEquals(NativeInitCallBuffer.Call.FloatProperty("volume", 80f), applied[2])
    assertEquals(NativeInitCallBuffer.Call.BooleanProperty("pause", true), applied[3])
  }

  @Test
  fun clearDropsPendingCallsWhenInitializationAborts() {
    val buffer = NativeInitCallBuffer()
    buffer.enqueue(NativeInitCallBuffer.Call.Command(listOf("stop")))
    buffer.clear()

    var flushed = 0
    buffer.flush { flushed++ }

    assertEquals(0, flushed)
    assertTrue(buffer.isEmpty)
  }

  @Test
  fun boundsMemoryAndReportsDroppedCalls() {
    val buffer = NativeInitCallBuffer(maxEntries = 2)
    buffer.enqueue(NativeInitCallBuffer.Call.Command(listOf("first")))
    buffer.enqueue(NativeInitCallBuffer.Call.Command(listOf("second")))
    buffer.enqueue(NativeInitCallBuffer.Call.Command(listOf("third")))

    val applied = mutableListOf<NativeInitCallBuffer.Call>()
    buffer.flush { applied += it }

    assertEquals(1, buffer.dropped)
    assertEquals(
      listOf(
        NativeInitCallBuffer.Call.Command(listOf("second")),
        NativeInitCallBuffer.Call.Command(listOf("third")),
      ),
      applied,
    )
  }
}
