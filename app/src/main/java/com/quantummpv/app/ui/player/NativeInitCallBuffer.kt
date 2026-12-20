/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

/**
 * Buffers runtime libmpv property writes and commands issued while a new core is initializing.
 *
 * libmpv rejects runtime APIs before `MPVLib.init()`, but shader stacks and other setup run from
 * the pre-init option callback so their options are parsed with mpv.conf. Pre-init *options* still
 * use the option API directly; runtime writes and commands wait here and flush in FIFO order right
 * after init, preserving Anime4K-before-HDR-Toys ordering and user overrides before the first load.
 */
class NativeInitCallBuffer(private val maxEntries: Int = 256) {
  sealed interface Call {
    data class Command(val args: List<String>) : Call

    data class StringProperty(val name: String, val value: String) : Call

    data class IntProperty(val name: String, val value: Int) : Call

    data class DoubleProperty(val name: String, val value: Double) : Call

    data class FloatProperty(val name: String, val value: Float) : Call

    data class BooleanProperty(val name: String, val value: Boolean) : Call
  }

  private val pending = ArrayDeque<Call>()

  var dropped: Int = 0
    private set

  val size: Int get() = pending.size

  val isEmpty: Boolean get() = pending.isEmpty()

  fun enqueue(call: Call) {
    if (pending.size >= maxEntries) {
      pending.removeFirst()
      dropped++
    }
    pending.addLast(call)
  }

  /** Runs every buffered call in the order it was issued and empties the buffer. */
  inline fun flush(apply: (Call) -> Unit) {
    while (!isEmpty) apply(removeFirst())
  }

  fun removeFirst(): Call = pending.removeFirst()

  fun clear() {
    pending.clear()
    dropped = 0
  }
}
