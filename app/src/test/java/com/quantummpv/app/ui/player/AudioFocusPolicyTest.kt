package com.quantummpv.app.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audio focus of detached playback (mpvRx 56a7deff). */
class AudioFocusPolicyTest {
  @Test
  fun aHeldFocusIsNeverRequestedAgain() {
    assertTrue(AudioFocusPolicy.answersWithoutAsking(ownsFocus = true, hasFocus = true, reclaim = false))
    assertTrue(AudioFocusPolicy.answersWithoutAsking(ownsFocus = true, hasFocus = true, reclaim = true))
  }

  @Test
  fun automaticStartsWaitForABorrowerButAPlayActionTakesFocusBack() {
    // Another app borrowed focus (assistant, navigation prompt): the request is still owned.
    assertTrue(AudioFocusPolicy.answersWithoutAsking(ownsFocus = true, hasFocus = false, reclaim = false))
    assertFalse(AudioFocusPolicy.answersWithoutAsking(ownsFocus = true, hasFocus = false, reclaim = true))
  }

  @Test
  fun focusLostForGoodIsAlwaysRequestedAgain() {
    assertFalse(AudioFocusPolicy.answersWithoutAsking(ownsFocus = false, hasFocus = false, reclaim = false))
    assertFalse(AudioFocusPolicy.answersWithoutAsking(ownsFocus = false, hasFocus = false, reclaim = true))
  }

  @Test
  fun onlyDetachedPlaybackThatStartsWithoutFocusMustTakeIt() {
    // The next file started on its own after an earlier pause gave focus away.
    assertTrue(AudioFocusPolicy.mustTakeFocusToPlay(paused = false, detached = true, hasFocus = false))
    assertFalse(AudioFocusPolicy.mustTakeFocusToPlay(paused = false, detached = true, hasFocus = true))
    assertFalse(AudioFocusPolicy.mustTakeFocusToPlay(paused = true, detached = true, hasFocus = false))
    // The player screen owns focus while it is in front; the service must not take it away.
    assertFalse(AudioFocusPolicy.mustTakeFocusToPlay(paused = false, detached = false, hasFocus = false))
  }
}
