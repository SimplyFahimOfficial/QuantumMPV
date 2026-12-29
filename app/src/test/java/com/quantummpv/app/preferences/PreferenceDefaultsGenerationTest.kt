package com.quantummpv.app.preferences

import android.content.Context
import android.content.SharedPreferences
import com.quantummpv.app.preferences.preference.AndroidPreferenceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PreferenceDefaultsGenerationTest {
  private lateinit var context: Context
  private lateinit var prefs: SharedPreferences

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    prefs = context.getSharedPreferences("defaults_generation_test", Context.MODE_PRIVATE)
    prefs.edit().clear().commit()
  }

  private fun store() = AndroidPreferenceStore(context, prefs)

  @Test
  fun freshInstallGetsTheNewDefaults() {
    PreferenceDefaultsGeneration.apply(prefs, hasOtherAppData = false)

    assertEquals(setOf(PreferenceDefaultsGeneration.KEY), prefs.all.keys)
    assertEquals(PreferenceDefaultsGeneration.CURRENT, prefs.getInt(PreferenceDefaultsGeneration.KEY, 0))
  }

  @Test
  fun upgradedInstallKeepsQuantumMpvDefaultsAndStoredValues() {
    prefs
      .edit()
      .putInt(PreferenceDefaultsGeneration.KEY, 3)
      .putString("top_right_controls", "SUBTITLES")
      .putInt("enabled_stats_page", 6)
      .commit()

    PreferenceDefaultsGeneration.apply(prefs, hasOtherAppData = true)

    assertEquals("Dynamic", prefs.getString("app_theme", null))
    assertEquals("SUBTITLES", prefs.getString("top_right_controls", null))
    assertTrue("8.0" in prefs.getStringSet("default_speed_presets", emptySet()).orEmpty())
    assertEquals(7, prefs.getInt("enabled_stats_page", 0))
    // Cast and Clip are not forced back into a saved layout.
    val appearance = AppearancePreferences(store(), context)
    assertFalse("CAST" in appearance.topRightControls.get())
  }

  @Test
  fun compactLayoutDroppedByGenerationThreeGetsTheFullLayout() {
    prefs
      .edit()
      .putInt(PreferenceDefaultsGeneration.KEY, 2)
      .putString("bottom_left_controls", "LOCK_CONTROLS,PLAYBACK_SPEED")
      .commit()

    PreferenceDefaultsGeneration.apply(prefs, hasOtherAppData = true)

    assertEquals(
      "BACKGROUND_PLAYBACK,LOCK_CONTROLS,SCREEN_ROTATION,PLAYBACK_SPEED,REPEAT_MODE,SHUFFLE,AB_LOOP",
      prefs.getString("bottom_left_controls", null),
    )
  }

  @Test
  fun quantumMpvProfileLayoutBecomesAnOrderAndAHiddenSet() {
    prefs
      .edit()
      .putInt(PreferenceDefaultsGeneration.KEY, 3)
      .putString("profile_layout", "PLAYLISTS,-RECENTS,CONTINUE_WATCHING,STATISTICS")
      .putBoolean("show_recently_added_shelf", true)
      .commit()

    PreferenceDefaultsGeneration.apply(prefs, hasOtherAppData = true)
    val appearance = AppearancePreferences(store(), context)

    assertEquals("PLAYLISTS", appearance.profileSectionOrder.get().first())
    assertEquals(setOf("RECENTS"), appearance.profileHiddenSections.get())
    assertFalse(prefs.contains("profile_layout"))
  }

  @Test
  fun upgradedProfileWithoutASavedLayoutKeepsOptInShelvesOff() {
    prefs.edit().putInt(PreferenceDefaultsGeneration.KEY, 3).commit()

    PreferenceDefaultsGeneration.apply(prefs, hasOtherAppData = true)

    assertEquals(
      setOf("CONTINUE_WATCHING", "RECENTLY_ADDED"),
      AppearancePreferences(store(), context).profileHiddenSections.get(),
    )
  }

  @Test
  fun motionAndImageChoicesMoveToTheirNewKeys() {
    prefs.edit().putString("motion_style", "OFF").putBoolean("show_images_in_browser", true).commit()

    PreferenceDefaultsGeneration.apply(prefs, hasOtherAppData = true)

    assertTrue(prefs.getBoolean("reduce_motion", false))
    assertTrue(prefs.getBoolean("include_images_in_browser", false))
    assertFalse(prefs.contains("motion_style"))
  }

  @Test
  fun fiveBandEqualizerBecomesSevenBandsOnce() {
    prefs
      .edit()
      .putInt(PreferenceDefaultsGeneration.KEY, 3)
      .putBoolean("audio_eq5_enabled", true)
      .putString("audio_eq5_preset", "CUSTOM")
      .putString("audio_eq5_bands", "6,x,-15,0,15")
      .putInt("audio_eq5_volume_boost", 4)
      .commit()

    PreferenceDefaultsGeneration.apply(prefs, hasOtherAppData = true)
    val audio = AudioPreferences(store())

    assertTrue(audio.equalizerEnabled.get())
    assertEquals("MANUAL", audio.equalizerMode.get())
    assertEquals(4, audio.equalizerVolumeBoost.get())
    val bands = audio.equalizerBands.get()
    assertEquals(7, bands.size)
    assertEquals(6f, bands.first())
    assertEquals(12f, bands.last())
    assertFalse(prefs.all.keys.any { it.startsWith("audio_eq5_") })
  }

  @Test
  fun flatAndUniformCurvesStayFlatAndUniform() {
    assertEquals(List(7) { 0f }, PreferenceDefaultsGeneration.toSevenBands(List(5) { 0 }))
    assertEquals(List(7) { 3f }, PreferenceDefaultsGeneration.toSevenBands(List(5) { 3 }))
  }

  @Test
  fun retiredPlayerSettingsAreConvertedOnEveryStart() {
    prefs
      .edit()
      .putInt(PreferenceDefaultsGeneration.KEY, PreferenceDefaultsGeneration.CURRENT)
      .putBoolean("liquid_glass_player", true)
      .putBoolean("hide_player_buttons_background", true)
      .putString("landscape_playback_controls_position", "WithButtons")
      .commit()

    PreferenceDefaultsGeneration.apply(prefs, hasOtherAppData = true)

    assertTrue(prefs.getBoolean("liquid_glass_enabled", false))
    assertEquals(0f, prefs.getFloat("player_buttons_background_opacity", 1f))
    assertEquals("AboveSeekbar", prefs.getString("landscape_playback_controls_placement", null))
    assertFalse(prefs.contains("liquid_glass_player"))
  }

  @Test
  fun generationMarkerIsNotPartOfSettingsBackups() {
    assertTrue(SettingsBackupPolicy.isProtectedKey(PreferenceDefaultsGeneration.KEY))
  }
}
