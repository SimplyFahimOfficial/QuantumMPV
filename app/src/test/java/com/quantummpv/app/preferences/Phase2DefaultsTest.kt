package com.quantummpv.app.preferences

import org.junit.Assert.assertFalse
import org.junit.Test

/** Phase 2 adds options; none of them may change what a fresh install shows or does. */
class Phase2DefaultsTest {
  @Test
  fun theLayoutSwitchIsNotInAnyDefaultControlLayout() {
    listOf(
      AppearancePreferences.DEFAULT_TOP_RIGHT_CONTROLS,
      AppearancePreferences.DEFAULT_BOTTOM_RIGHT_CONTROLS,
      AppearancePreferences.DEFAULT_BOTTOM_LEFT_CONTROLS,
      AppearancePreferences.DEFAULT_PORTRAIT_BOTTOM_CONTROLS,
      AppearancePreferences.COMPACT_TOP_RIGHT_CONTROLS,
      AppearancePreferences.COMPACT_BOTTOM_RIGHT_CONTROLS,
      AppearancePreferences.COMPACT_BOTTOM_LEFT_CONTROLS,
      AppearancePreferences.COMPACT_PORTRAIT_BOTTOM_CONTROLS,
    ).forEach { layout -> assertFalse(layout, PlayerButton.SWITCH_PLAYER_LAYOUT.name in layout) }
  }
}
