package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackResumePolicyTest {
  @Test
  fun savedPositionRestoresOnlyPastThresholdAndOutsideEndWindow() {
    assertFalse(PlaybackResumePolicy.shouldRestore(lastPositionSeconds = 0, timeRemainingSeconds = 100))
    assertFalse(PlaybackResumePolicy.shouldRestore(lastPositionSeconds = 3, timeRemainingSeconds = 100))
    assertTrue(PlaybackResumePolicy.shouldRestore(lastPositionSeconds = 4, timeRemainingSeconds = 100))
    assertFalse(PlaybackResumePolicy.shouldRestore(lastPositionSeconds = 100, timeRemainingSeconds = 5))
    assertFalse(PlaybackResumePolicy.shouldRestore(lastPositionSeconds = 100, timeRemainingSeconds = 1))
    assertTrue(PlaybackResumePolicy.shouldRestore(lastPositionSeconds = 100, timeRemainingSeconds = 6))
    assertTrue(PlaybackResumePolicy.shouldRestore(lastPositionSeconds = 100, timeRemainingSeconds = 0))
  }

  @Test
  fun fastLoadStartAppliesOnlyToAlwaysResumeOfVideo() {
    assertEquals(
      42.0,
      PlaybackResumePolicy.initialPositionSeconds(42, savePositionOnQuit = true, ResumePlaybackMode.Always, audioOnly = false),
    )
    assertNull(
      PlaybackResumePolicy.initialPositionSeconds(3, savePositionOnQuit = true, ResumePlaybackMode.Always, audioOnly = false),
    )
    assertNull(
      PlaybackResumePolicy.initialPositionSeconds(42, savePositionOnQuit = false, ResumePlaybackMode.Always, audioOnly = false),
    )
    assertNull(
      PlaybackResumePolicy.initialPositionSeconds(42, savePositionOnQuit = true, ResumePlaybackMode.Ask, audioOnly = false),
    )
    assertNull(
      PlaybackResumePolicy.initialPositionSeconds(42, savePositionOnQuit = true, ResumePlaybackMode.Never, audioOnly = false),
    )
    assertNull(
      PlaybackResumePolicy.initialPositionSeconds(42, savePositionOnQuit = true, ResumePlaybackMode.Always, audioOnly = true),
    )
    assertNull(
      PlaybackResumePolicy.initialPositionSeconds(null, savePositionOnQuit = true, ResumePlaybackMode.Always, audioOnly = false),
    )
  }
}
