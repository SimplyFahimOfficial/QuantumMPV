package com.quantummpv.app.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenUnlockPlaybackControllerTest {
  @Test
  fun screenOffArmsResumeOnlyWhenPlayingInForeground() {
    val armed = ScreenUnlockPlaybackController()
    armed.onScreenTurnedOff(
      autoplayAfterScreenUnlockEnabled = true,
      wasPlayingBeforePause = true,
      isCurrentlyPaused = null,
      backgroundPlaybackActive = false,
      isUserFinishing = false,
      isFinishing = false,
    )
    assertTrue(armed.hasPendingResume())

    val disabled = ScreenUnlockPlaybackController()
    disabled.onScreenTurnedOff(true, false, true, false, false, false)
    assertFalse(disabled.hasPendingResume())

    val background = ScreenUnlockPlaybackController()
    background.onScreenTurnedOff(true, true, null, true, false, false)
    assertFalse(background.hasPendingResume())

    val finishing = ScreenUnlockPlaybackController()
    finishing.onScreenTurnedOff(true, true, null, false, true, false)
    assertFalse(finishing.hasPendingResume())
  }

  @Test
  fun resumeWaitsForUnlockAndIsConsumedOnce() {
    val controller = ScreenUnlockPlaybackController()
    controller.onScreenTurnedOff(true, true, null, false, false, false)

    assertFalse(controller.consumeResumeAfterUnlockIfReady(isDeviceLocked = true))
    assertTrue(controller.hasPendingResume())

    assertTrue(controller.consumeResumeAfterUnlockIfReady(isDeviceLocked = false))
    assertFalse(controller.consumeResumeAfterUnlockIfReady(isDeviceLocked = false))
    assertFalse(controller.hasPendingResume())
  }

  @Test
  fun unpausedPlaybackAtScreenOffIsResumedEvenIfNotReportedAsPlayingBefore() {
    val controller = ScreenUnlockPlaybackController()
    controller.onScreenTurnedOff(
      autoplayAfterScreenUnlockEnabled = true,
      wasPlayingBeforePause = false,
      isCurrentlyPaused = false,
      backgroundPlaybackActive = false,
      isUserFinishing = false,
      isFinishing = false,
    )
    assertTrue(controller.hasPendingResume())
  }
}
