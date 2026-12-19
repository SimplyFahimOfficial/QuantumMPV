package com.quantummpv.app.ui.browser.videolist

import com.quantummpv.app.database.entities.PlaybackStateEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayedFractionTest {
  private fun state(
    position: Int,
    remaining: Int,
  ) = PlaybackStateEntity(
    mediaTitle = "archive://a.zip|v.mkv",
    lastPosition = position,
    playbackSpeed = 1.0,
    sid = -1,
    subDelay = 0,
    subSpeed = 1.0,
    aid = -1,
    audioDelay = 0,
    timeRemaining = remaining,
  )

  @Test
  fun anUnprobedZipEntryTakesItsLengthFromTheSavedState() {
    assertEquals(0.25f, playedFraction(durationMs = 0, state = state(position = 30, remaining = 90))!!, 0.001f)
    assertEquals(0.5f, playedFraction(durationMs = 200_000, state = state(position = 0, remaining = 100))!!, 0.001f)
    assertNull(playedFraction(durationMs = 0, state = state(position = 0, remaining = 0)))
    // Saved without a known length: a position alone does not mean it was played to the end.
    assertNull(playedFraction(durationMs = 0, state = state(position = 600, remaining = 0)))
  }
}
