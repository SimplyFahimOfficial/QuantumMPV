package com.quantummpv.app.utils.memory

import android.content.ComponentCallbacks2
import android.util.LruCache
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MemoryTrimTest {
  @Test
  fun hiddenUiHalvesTheCacheAndBackgroundEmptiesIt() {
    val cache = LruCache<Int, Int>(10)
    (1..10).forEach { cache.put(it, it) }
    cache.trimFor(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
    assertEquals(5, cache.size())
    cache.trimFor(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
    assertEquals(0, cache.size())
  }
}
