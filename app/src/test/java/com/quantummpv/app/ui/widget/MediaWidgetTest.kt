package com.quantummpv.app.ui.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// Unit tests have no app resources, so rendering is left to the device; this covers what the service publishes.
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MediaWidgetTest {
  @Test
  fun withNoWidgetPlacedPublishingOnlyRecordsTheStateAndStoppingClearsIt() {
    val context = RuntimeEnvironment.getApplication()
    val state = MediaWidgetState("Song", "Artist", paused = false)
    MediaWidget.publish(context, state)
    assertEquals(state, MediaWidget.last)
    MediaWidget.publish(context, state.copy())
    assertEquals(state, MediaWidget.last)
    MediaWidget.publish(context, null)
    assertNull(MediaWidget.last)
  }
}
