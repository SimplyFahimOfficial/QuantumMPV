package com.quantummpv.app.ui.player

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPlayerRemotePolicyTest {
  @Test
  fun hiddenControlsRespondToDpadDirectly() {
    assertEquals(
      TvPlayerRemoteAction.SHOW_CONTROLS,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_DPAD_UP, controlsVisible = false, overlayVisible = false),
    )
    assertEquals(
      TvPlayerRemoteAction.SEEK_BACKWARD,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_DPAD_LEFT, controlsVisible = false, overlayVisible = false),
    )
    assertEquals(
      TvPlayerRemoteAction.SEEK_FORWARD,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_DPAD_RIGHT, controlsVisible = false, overlayVisible = false),
    )
    assertEquals(
      TvPlayerRemoteAction.TOGGLE_PLAYBACK,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_DPAD_CENTER, controlsVisible = false, overlayVisible = false),
    )
    assertEquals(
      TvPlayerRemoteAction.TOGGLE_PLAYBACK,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_BUTTON_A, controlsVisible = false, overlayVisible = false),
    )
  }

  @Test
  fun visibleControlsOrOverlayReceiveFocusDelegation() {
    assertEquals(
      TvPlayerRemoteAction.DELEGATE,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_DPAD_DOWN, controlsVisible = true, overlayVisible = false),
    )
    assertEquals(
      TvPlayerRemoteAction.DELEGATE,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_DPAD_RIGHT, controlsVisible = false, overlayVisible = true),
    )
    assertEquals(
      TvPlayerRemoteAction.DELEGATE,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_DPAD_CENTER, controlsVisible = true, overlayVisible = false),
    )
    assertEquals(
      TvPlayerRemoteAction.DELEGATE,
      TvPlayerRemotePolicy.actionFor(KeyEvent.KEYCODE_BACK, controlsVisible = false, overlayVisible = false),
    )
  }

  @Test
  fun navigationKeysMatchPolicyHandledKeys() {
    assertTrue(TvPlayerRemotePolicy.isNavigationKey(KeyEvent.KEYCODE_DPAD_UP))
    assertTrue(TvPlayerRemotePolicy.isNavigationKey(KeyEvent.KEYCODE_DPAD_LEFT))
    assertTrue(TvPlayerRemotePolicy.isNavigationKey(KeyEvent.KEYCODE_DPAD_RIGHT))
    assertTrue(TvPlayerRemotePolicy.isNavigationKey(KeyEvent.KEYCODE_DPAD_CENTER))
    assertTrue(TvPlayerRemotePolicy.isNavigationKey(KeyEvent.KEYCODE_BUTTON_START))
    assertFalse(TvPlayerRemotePolicy.isNavigationKey(KeyEvent.KEYCODE_BACK))
    assertFalse(TvPlayerRemotePolicy.isNavigationKey(KeyEvent.KEYCODE_MENU))
  }
}
