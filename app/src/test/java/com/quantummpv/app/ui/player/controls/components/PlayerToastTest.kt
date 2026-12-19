package com.quantummpv.app.ui.player.controls.components

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerToastTest {
  @Test
  fun withoutAVisiblePlayerTheMessageGoesToAndroidsToast() {
    val toasts = MutableStateFlow<PlayerToast?>(null)
    assertFalse(toasts.offer("Saved"))
    assertNull(toasts.value)
  }

  @Test
  fun aVisiblePlayerShowsRepeatedMessagesAgain() =
    runBlocking {
      val toasts = MutableStateFlow<PlayerToast?>(null)
      val collector = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { toasts.collect {} }
      assertTrue(toasts.offer("Saved"))
      val first = toasts.value
      assertTrue(toasts.offer("Saved"))
      assertEquals("Saved", toasts.value?.message)
      assertTrue(toasts.value != first)
      collector.cancel()
    }
}
