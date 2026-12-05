package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SeekCoalescerTest {
  @Test
  fun onlyTheNewestWorkerTakesTheTaps() {
    val coalescer = SeekCoalescer()
    val first = coalescer.add(10, loadGeneration = 1)
    val second = coalescer.add(10, loadGeneration = 1)
    // The first worker woke after the second tap: it must neither apply nor clear the taps.
    assertNull(coalescer.take(first))
    assertEquals(SeekCoalescer.Pending(20, 1), coalescer.take(second))
    assertNull(coalescer.take(second))
  }

  @Test
  fun tapsForThePreviousFileAreDropped() {
    val coalescer = SeekCoalescer()
    coalescer.add(10, loadGeneration = 1)
    val ticket = coalescer.add(-5, loadGeneration = 2)
    assertEquals(SeekCoalescer.Pending(-5, 2), coalescer.take(ticket))
  }

  @Test
  fun anAbsoluteSeekCancelsOnlyEarlierTaps() {
    val coalescer = SeekCoalescer()
    val before = coalescer.add(10, loadGeneration = 1)
    coalescer.cancel()
    assertNull(coalescer.take(before))
    val after = coalescer.add(5, loadGeneration = 1)
    assertEquals(SeekCoalescer.Pending(5, 1), coalescer.take(after))
  }

  @Test
  fun concurrentTapsAreNeitherLostNorAppliedTwice() {
    val coalescer = SeekCoalescer()
    val applied = AtomicInteger()
    val pool = Executors.newFixedThreadPool(8)
    val done = CountDownLatch(2_000)
    repeat(2_000) {
      pool.execute {
        val ticket = coalescer.add(1, loadGeneration = 1)
        coalescer.take(ticket)?.let { applied.addAndGet(it.offset) }
        done.countDown()
      }
    }
    done.await(30, TimeUnit.SECONDS)
    pool.shutdown()
    // Whatever the newest worker left behind is still pending, never dropped.
    val rest = coalescer.take(coalescer.add(0, loadGeneration = 1))?.offset ?: 0
    assertEquals(2_000, applied.get() + rest)
  }
}
