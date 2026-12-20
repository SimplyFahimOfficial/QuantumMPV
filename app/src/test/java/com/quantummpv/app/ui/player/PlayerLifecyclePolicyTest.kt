package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLifecyclePolicyTest {
  @Test
  fun launchPreparationInitializesOrReusesCoreByPhase() {
    assertEquals(
      PlaybackLaunchPreparation.INITIALIZE_CORE,
      PlayerLifecyclePolicy.launchPreparation(false, PlaybackPhase.IDLE, attachCurrentMedia = false),
    )
    assertEquals(
      PlaybackLaunchPreparation.INITIALIZE_CORE,
      PlayerLifecyclePolicy.launchPreparation(true, PlaybackPhase.UNINITIALIZED, attachCurrentMedia = false),
    )
    assertEquals(
      PlaybackLaunchPreparation.ATTACH_CURRENT_MEDIA,
      PlayerLifecyclePolicy.launchPreparation(true, PlaybackPhase.READY, attachCurrentMedia = true),
    )
    assertEquals(
      PlaybackLaunchPreparation.REPLACE_CURRENT_MEDIA,
      PlayerLifecyclePolicy.launchPreparation(true, PlaybackPhase.READY, attachCurrentMedia = false),
    )
    assertEquals(
      PlaybackLaunchPreparation.WAIT_FOR_STOP,
      PlayerLifecyclePolicy.launchPreparation(true, PlaybackPhase.STOPPING, attachCurrentMedia = false),
    )
    assertEquals(
      PlaybackLaunchPreparation.REUSE_CORE,
      PlayerLifecyclePolicy.launchPreparation(true, PlaybackPhase.ERROR, attachCurrentMedia = false),
    )
  }

  @Test
  fun pipNavigationOnlyForPlayableVideo() {
    assertTrue(PlayerLifecyclePolicy.shouldEnterPipOnNavigation(true, true, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldEnterPipOnNavigation(false, true, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldEnterPipOnNavigation(true, false, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldEnterPipOnNavigation(true, true, true, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldEnterPipOnNavigation(true, true, false, true, false))
    assertFalse(PlayerLifecyclePolicy.shouldEnterPipOnNavigation(true, true, false, false, true))
  }

  @Test
  fun pauseAndBackgroundRulesRespectPipAndScreenOff() {
    assertTrue(PlayerLifecyclePolicy.shouldPauseOnPause(false, false, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldPauseOnPause(true, false, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldPauseOnPause(false, false, false, true, false))
    assertTrue(PlayerLifecyclePolicy.shouldPauseOnPause(false, false, false, true, true))
    assertTrue(PlayerLifecyclePolicy.shouldPauseOnPause(false, false, true, false, false))

    assertTrue(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnBack(true, true))
    assertFalse(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnBack(false, true))
    assertFalse(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnBack(true, false))

    assertTrue(PlayerLifecyclePolicy.shouldKeepBackgroundPlaybackAliveOnDestroy(true, true))
    assertFalse(PlayerLifecyclePolicy.shouldKeepBackgroundPlaybackAliveOnDestroy(true, false))
    assertFalse(PlayerLifecyclePolicy.shouldKeepBackgroundPlaybackAliveOnDestroy(false, true))
  }

  @Test
  fun pipDismissalIgnoredForConfigChangeOrScreenOff() {
    assertTrue(PlayerLifecyclePolicy.shouldTreatStopAsPipDismissal(true, false, false, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldTreatStopAsPipDismissal(true, false, false, true, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldTreatStopAsPipDismissal(true, false, false, false, true, false))
    assertFalse(PlayerLifecyclePolicy.shouldTreatStopAsPipDismissal(true, true, false, false, false, false))
    assertTrue(PlayerLifecyclePolicy.shouldTreatStopAsPipDismissal(true, false, true, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldTreatStopAsPipDismissal(true, false, false, false, false, true))
  }

  @Test
  fun stopStartsBackgroundSessionUnlessFinishingOrPip() {
    assertTrue(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnStop(true, false, false, false, false, false))
    assertTrue(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnStop(true, false, false, false, true, true))
    assertFalse(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnStop(true, false, false, false, true, false))
    assertFalse(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnStop(false, false, false, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnStop(true, true, false, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnStop(true, false, true, false, false, false))
    assertFalse(PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnStop(true, false, false, true, false, false))
  }
}
