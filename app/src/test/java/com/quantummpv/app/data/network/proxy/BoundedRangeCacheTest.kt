package com.quantummpv.app.data.network.proxy

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoundedRangeCacheTest {
  private fun key(source: String = "s", version: Long = 1, start: Long = 0, length: Int = 4) =
    BoundedRangeCache.Key(source, version, start, length)

  @Test
  fun loadsThenServesFromCache() = runBlocking {
    val cache = BoundedRangeCache(maxBytes = 8)
    var loads = 0
    val first = cache.getOrLoad(key()) { loads++; byteArrayOf(1, 2, 3, 4) }
    val second = cache.getOrLoad(key()) { loads++; byteArrayOf(9, 9, 9, 9) }
    assertArrayEquals(byteArrayOf(1, 2, 3, 4), first)
    assertArrayEquals(byteArrayOf(1, 2, 3, 4), second)
    assertEquals(1, loads)
    assertEquals(BoundedRangeCache.Snapshot(bytes = 4, slots = 1, inFlight = 0), cache.snapshot())
  }

  @Test
  fun evictsLeastRecentlyUsedToStayBounded() = runBlocking {
    val cache = BoundedRangeCache(maxBytes = 8)
    cache.getOrLoad(key(start = 0, length = 4)) { byteArrayOf(1, 1, 1, 1) }
    cache.getOrLoad(key(start = 4, length = 4)) { byteArrayOf(2, 2, 2, 2) }
    // Touch the first entry so the second becomes the eldest.
    cache.get(key(start = 0, length = 4))
    cache.getOrLoad(key(start = 8, length = 4)) { byteArrayOf(3, 3, 3, 3) }
    assertArrayEquals(byteArrayOf(1, 1, 1, 1), cache.get(key(start = 0, length = 4)))
    assertNull(cache.get(key(start = 4, length = 4)))
    assertEquals(8L, cache.snapshot().bytes)
  }

  @Test
  fun oversizedAndZeroLengthRangesAreNotStored() = runBlocking {
    val cache = BoundedRangeCache(maxBytes = 4)
    assertNull(cache.getOrLoad(key(length = 0)) { byteArrayOf() })
    assertNull(cache.getOrLoad(key(length = 5)) { ByteArray(5) })
    assertEquals(0, cache.snapshot().slots)
  }

  @Test
  fun invalidateDropsEntriesOnlyForThatSourceAndCancelsInFlight() = runBlocking {
    val cache = BoundedRangeCache(maxBytes = 100)
    cache.getOrLoad(key(source = "a", version = 1, length = 4)) { byteArrayOf(1, 2, 3, 4) }
    cache.getOrLoad(key(source = "b", version = 1, length = 4)) { byteArrayOf(5, 6, 7, 8) }

    val started = CompletableDeferred<Unit>()
    val gate = CompletableDeferred<Unit>()
    val pending =
      async(Dispatchers.Default) {
        cache.getOrLoad(key(source = "a", version = 2, length = 4)) {
          started.complete(Unit)
          gate.await()
          byteArrayOf(7, 7, 7, 7)
        }
      }
    withTimeout(5_000) { started.await() }
    assertEquals(1, cache.snapshot().inFlight)

    cache.invalidate("a")
    assertNull(cache.get(key(source = "a", version = 1, length = 4)))
    assertArrayEquals(byteArrayOf(5, 6, 7, 8), cache.get(key(source = "b", version = 1, length = 4)))
    assertEquals(0, cache.snapshot().inFlight)

    gate.complete(Unit)
    val result = runCatching { withTimeout(5_000) { pending.await() } }
    assertNull(result.getOrNull())
    assertNull(cache.get(key(source = "a", version = 2, length = 4)))
    assertEquals(1, cache.snapshot().slots)
  }

  @Test
  fun resultFinishingAfterInvalidationIsDiscarded() = runBlocking {
    val cache = BoundedRangeCache(maxBytes = 100)
    val started = CompletableDeferred<Unit>()
    val gate = CompletableDeferred<Unit>()
    val pending =
      async(Dispatchers.Default) {
        // Loader that ignores cancellation and still returns data.
        cache.getOrLoad(key(source = "revoked", version = 1, length = 4)) {
          started.complete(Unit)
          gate.await()
          byteArrayOf(4, 4, 4, 4)
        }
      }
    withTimeout(5_000) { started.await() }
    cache.invalidate("revoked")
    gate.complete(Unit)
    val result = runCatching { withTimeout(5_000) { pending.await() } }
    assertNull(result.getOrNull())
    assertEquals(0, cache.snapshot().slots)
  }

  @Test
  fun loaderFailureDoesNotConsumeASlot() = runBlocking {
    val cache = BoundedRangeCache(maxBytes = 100)
    val result = cache.getOrLoad(key()) { throw IllegalStateException("offline") }
    assertNull(result)
    assertEquals(BoundedRangeCache.Snapshot(bytes = 0, slots = 0, inFlight = 0), cache.snapshot())
  }
}
