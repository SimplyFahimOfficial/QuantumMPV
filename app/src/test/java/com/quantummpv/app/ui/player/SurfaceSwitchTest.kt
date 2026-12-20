package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class SurfaceSwitchTest {
  @Test
  fun replacesOnlyAnAttachedSurfaceOnTheSameFongmiOutput() {
    assertTrue(SurfaceSwitch.canReplace(true, true, "gpu-next", "gpu-next"))
    assertTrue(SurfaceSwitch.canReplace(true, true, MediaCodecEmbed.VO, MediaCodecEmbed.VO))
    assertFalse(SurfaceSwitch.canReplace(false, true, "gpu-next", "gpu-next"))
    assertFalse(SurfaceSwitch.canReplace(true, false, "gpu-next", "gpu-next"))
    assertFalse(SurfaceSwitch.canReplace(true, true, "gpu-next", "gpu"))
    assertFalse(SurfaceSwitch.canReplace(true, true, null, "gpu"))
    assertFalse(SurfaceSwitch.canReplace(true, true, "null", "null"))
  }

  @Test
  fun nativeCallbacksReturnBeforeJavaObserversRunAndRetainOrder() {
    val pending = mutableListOf<Runnable>()
    val queue = PlaybackEventQueue(Executor { pending += it })
    val observed = mutableListOf<Int>()
    queue.submit { observed += 1 }
    queue.submit { observed += 2 }
    // Native thread is free to acknowledge replaceSurface while the app lock is busy.
    assertTrue(observed.isEmpty())
    pending.forEach(Runnable::run)
    assertEquals(listOf(1, 2), observed)
  }

  @Test
  fun failedEventsDoNotBreakFollowingSerializedEvents() {
    val queue = PlaybackEventQueue(Executor(Runnable::run))
    val observed = mutableListOf<Int>()
    queue.submit { runCatching { observed += 1; error("failed event") } }
    queue.submit { runCatching { observed += 2 } }
    assertEquals(listOf(1, 2), observed)
  }

  @Test
  fun aDestroyedCoresQueuedEventsCannotMutateItsReplacement() {
    val pending = mutableListOf<Runnable>()
    val queue = PlaybackEventQueue(Executor { pending += it })
    val observed = mutableListOf<Int>()
    queue.submit { observed += 1 }
    val previousCore = queue.revision
    queue.invalidate()
    queue.submit { observed += 2 }
    assertTrue(previousCore != queue.revision)
    pending.forEach(Runnable::run)
    assertEquals(listOf(2), observed)
  }
}
