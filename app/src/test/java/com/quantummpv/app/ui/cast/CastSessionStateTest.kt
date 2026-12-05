package com.quantummpv.app.ui.cast

import com.google.android.gms.cast.MediaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastSessionStateTest {
  private val previous =
    CastSessionState(
      isConnecting = true,
      deviceName = "Living room",
      currentPosition = 42_000L,
      duration = 600_000L,
      playbackSpeed = 1.5f,
      title = "Old title",
    )

  private fun read(
    playerState: Int = MediaStatus.PLAYER_STATE_PLAYING,
    positionMs: Long = 50_000L,
    durationMs: Long? = 700_000L,
    hasMedia: Boolean = true,
    mediaTitle: String? = "Film",
    playbackRate: Double? = 2.0,
    deviceName: String? = "TV",
  ) = previous.withReceiverStatus(deviceName, playerState, positionMs, durationMs, hasMedia, mediaTitle, playbackRate, 0.4, true)

  @Test
  fun aReadingMarksTheSessionConnectedAndTakesTheReceiverValues() {
    val state = read()
    assertTrue(state.isConnected)
    assertFalse(state.isConnecting)
    assertTrue(state.isPlaying)
    assertEquals("TV", state.deviceName)
    assertEquals(50_000L, state.currentPosition)
    assertEquals(700_000L, state.duration)
    assertEquals("Film", state.title)
    assertEquals(2.0f, state.playbackSpeed)
    assertEquals(0.4, state.volume, 0.0)
    assertTrue(state.isMuted)
  }

  @Test
  fun unknownValuesKeepThePreviousOnes() {
    val state = read(positionMs = -1L, durationMs = 0L, hasMedia = false, mediaTitle = null, playbackRate = 0.0, deviceName = null)
    assertEquals("Living room", state.deviceName)
    assertEquals(42_000L, state.currentPosition)
    assertEquals(600_000L, state.duration)
    assertEquals("Old title", state.title)
    assertEquals(1.5f, state.playbackSpeed)
  }

  @Test
  fun loadingCountsAsBufferingAndPausedIsNotPlaying() {
    assertTrue(read(playerState = MediaStatus.PLAYER_STATE_LOADING).isBuffering)
    val paused = read(playerState = MediaStatus.PLAYER_STATE_PAUSED)
    assertTrue(paused.isPaused)
    assertFalse(paused.isPlaying)
  }

  @Test
  fun onlyCallbacksForAnotherTrackedSessionAreStale() {
    val current = Any()
    assertFalse(isStaleSession(null, current))
    assertFalse(isStaleSession(current, current))
    assertTrue(isStaleSession(Any(), current))
  }
}
