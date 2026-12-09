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
    // Reaching the queue end or (un)favouriting is a change the widget must redraw for.
    MediaWidget.publish(context, state.copy(hasNext = false, favorite = true))
    assertEquals(state.copy(hasNext = false, favorite = true), MediaWidget.last)
    MediaWidget.publish(context, null)
    assertNull(MediaWidget.last)
  }

  @Test
  fun artworkIsASmallOwnCopyMadeOncePerCover() {
    val context = RuntimeEnvironment.getApplication()
    val cover = android.graphics.Bitmap.createBitmap(1000, 500, android.graphics.Bitmap.Config.ARGB_8888)
    MediaWidget.publish(context, MediaWidgetState("Song", "Artist", paused = false, artwork = cover))
    val copy = MediaWidget.last!!.artwork!!
    assertEquals(192 to 96, copy.width to copy.height)
    org.junit.Assert.assertNotSame(cover, copy)
    MediaWidget.publish(context, MediaWidgetState("Song", "Artist", paused = true, artwork = cover))
    org.junit.Assert.assertSame(copy, MediaWidget.last!!.artwork)
    cover.recycle()
    org.junit.Assert.assertFalse(copy.isRecycled)
    val small = android.graphics.Bitmap.createBitmap(10, 10, android.graphics.Bitmap.Config.ARGB_8888)
    org.junit.Assert.assertNotSame(small, widgetArtwork(small))
    MediaWidget.publish(context, null)
  }
}
