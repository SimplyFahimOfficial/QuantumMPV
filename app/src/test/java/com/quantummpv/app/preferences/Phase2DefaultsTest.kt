package com.quantummpv.app.preferences

import org.junit.Assert.assertFalse
import org.junit.Test

/** Phase 2 adds options; none of them may change what a fresh install shows or does. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest = org.robolectric.annotation.Config.NONE, sdk = [34])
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

  @Test
  fun newShelvesAndOptionalLooksAreOffOnAFreshInstall() {
    val store =
      com.quantummpv.app.preferences.preference.AndroidPreferenceStore(
        org.robolectric.RuntimeEnvironment.getApplication(),
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("phase2_defaults", 0).also { it.edit().clear().commit() },
      )
    assertFalse(AppearancePreferences(store).showRecentlyAddedShelf.get())
    assertFalse(AppearancePreferences(store).showMediaFormatBadges.get())
    org.junit.Assert.assertEquals(LandscapePlaybackControlsPosition.Center, AppearancePreferences(store).landscapePlaybackControlsPosition.get())
    assertFalse(AudioPreferences(store).lyricsMoreSources.get())
    assertFalse(AudioPreferences(store).floatingLyricsEnabled.get())
    assertFalse(AudioPreferences(store).onlineCoverArt.get())
    assertFalse(BrowserPreferences(store, org.robolectric.RuntimeEnvironment.getApplication()).grayscaleWatchedThumbnails.get())
    assertFalse(BrowserPreferences(store, org.robolectric.RuntimeEnvironment.getApplication()).showZipArchives.get())
    assertFalse(BrowserPreferences(store, org.robolectric.RuntimeEnvironment.getApplication()).showImages.get())
    assertFalse(parseProfileLayout("").first { it.section == ProfileSection.CONTINUE_WATCHING }.visible)
    assertFalse(GesturePreferences(store).useSingleTapForLeft.get())
    assertFalse(GesturePreferences(store).useSingleTapForRight.get())
    assertFalse(GesturePreferences(store).confirmBackToExit.get())
    // Kept as before: page swipes stay on.
    org.junit.Assert.assertTrue(GesturePreferences(store).mainPageSwipesEnabled.get())
  }
}
