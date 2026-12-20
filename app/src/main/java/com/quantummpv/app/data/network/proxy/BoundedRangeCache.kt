/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.network.proxy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Bounded range cache keyed by stream source, version and byte range. Re-registering or
 * disconnecting invalidates a source's entries and cancels its in-flight loads; a loader result
 * that arrives after invalidation is discarded instead of being stored.
 */
class BoundedRangeCache(
  private val maxBytes: Long,
  private val maxSlots: Int = Int.MAX_VALUE,
) {
  data class Key(val sourceId: String, val version: Long, val start: Long, val length: Int)

  data class Snapshot(val bytes: Long, val slots: Int, val inFlight: Int)

  private val entries = object : LinkedHashMap<Key, ByteArray>(16, 0.75f, true) {}
  private val inFlight = HashMap<Key, Job>()
  private val cancelledSources = HashMap<String, Long>()

  @Synchronized
  fun get(key: Key): ByteArray? = entries[key]

  @Synchronized
  fun snapshot(): Snapshot = Snapshot(bytes = totalBytes(), slots = entries.size, inFlight = inFlight.size)

  /** Removes every entry and in-flight load for [sourceId] (replacement, unregister, disconnect). */
  fun invalidate(sourceId: String) {
    val jobs: List<Job>
    synchronized(this) {
      cancelledSources[sourceId] = (cancelledSources[sourceId] ?: 0L) + 1
      val iterator = entries.keys.iterator()
      while (iterator.hasNext()) {
        if (iterator.next().sourceId == sourceId) iterator.remove()
      }
      jobs = inFlight.filterKeys { it.sourceId == sourceId }.values.toList()
      inFlight.keys.removeAll { it.sourceId == sourceId }
    }
    jobs.forEach { it.cancel() }
  }

  fun clear() {
    val jobs: List<Job>
    synchronized(this) {
      entries.clear()
      jobs = inFlight.values.toList()
      inFlight.clear()
    }
    jobs.forEach { it.cancel() }
  }

  suspend fun getOrLoad(key: Key, loader: suspend () -> ByteArray): ByteArray? {
    if (key.length <= 0 || key.length > maxBytes || maxSlots <= 0) return null
    synchronized(this) { entries[key] }?.let { return it }
    val myJob = currentCoroutineContext()[Job]
    val epoch = synchronized(this) {
      cancelledSources[key.sourceId]?.let { if (key.version < it) return null }
      inFlight[key] = myJob ?: Job()
      cancelledSources[key.sourceId] ?: 0L
    }
    val data =
      try {
        loader()
      } catch (cancel: CancellationException) {
        synchronized(this) { if (inFlight[key] === myJob) inFlight.remove(key) }
        throw cancel
      } catch (_: Throwable) {
        synchronized(this) { if (inFlight[key] === myJob) inFlight.remove(key) }
        return null
      }
    val store = synchronized(this) {
      if (inFlight[key] === myJob) inFlight.remove(key)
      if ((cancelledSources[key.sourceId] ?: 0L) != epoch) return null
      if (data.isEmpty() || data.size > maxBytes) return null
      entries.remove(key)
      entries[key] = data
      while (totalBytes() > maxBytes || entries.size > maxSlots) {
        val eldest = entries.keys.firstOrNull() ?: break
        entries.remove(eldest)
      }
      data
    }
    return store
  }

  private fun totalBytes(): Long = entries.values.sumOf { it.size.toLong() }
}
