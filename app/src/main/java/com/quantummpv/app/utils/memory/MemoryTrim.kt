/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.utils.memory

import android.content.ComponentCallbacks2
import android.util.LruCache

/**
 * Gives decoded bitmaps back when Android asks (mpvRx ec569a6c, memory part): half once the UI is hidden or memory
 * runs low, all of it once the app is in the background list or memory is critical. Evicting only drops the cache's
 * reference; a bitmap still on screen stays valid and is decoded again on its next use.
 */
@Suppress("DEPRECATION") // RUNNING_* levels are only delivered before Android 14, and still mean what they say there.
internal fun LruCache<*, *>.trimFor(level: Int) {
  when {
    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> evictAll()
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> trimToSize(maxSize() / 2)
  }
}
