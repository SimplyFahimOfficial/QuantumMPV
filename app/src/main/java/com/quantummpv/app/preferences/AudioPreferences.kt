/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.preferences

import androidx.annotation.StringRes
import com.quantummpv.app.R
import com.quantummpv.app.preferences.preference.PreferenceStore
import com.quantummpv.app.preferences.preference.getEnum
import com.quantummpv.app.ui.player.controls.components.sheets.EqualizerPreset

class AudioPreferences(
  preferenceStore: PreferenceStore,
) {
  val preferredLanguages = preferenceStore.getString("audio_preferred_languages")
  val defaultAudioDelay = preferenceStore.getInt("audio_delay_default")
  val pickerPath = preferenceStore.getString("audio_picker_path")
  val audioPitchCorrection = preferenceStore.getBoolean("audio_pitch_correction", true)
  val audioChannels = preferenceStore.getEnum("audio_channels", AudioChannels.AutoSafe)
  val audioOutput = preferenceStore.getEnum("audio_output", AudioOutput.Auto)
  val audioPassthrough = preferenceStore.getEnum("audio_passthrough", AudioPassthrough.Off)

  /** Do not override a config-owned passthrough policy just to select an app-owned output. */
  fun mpvAudioOutput(): String =
    (if (MpvConfigOverridePolicy.isOwnedByMpvConf("audio-spdif")) AudioPassthrough.Off else audioPassthrough.get())
      .audioOutput(audioOutput.get())
  val volumeBoostCap = preferenceStore.getInt("audio_volume_boost_cap", 30)

  // eq5: upstream stores a different 7-band shape under audio_equalizer_* (D014).
  val equalizerEnabled = preferenceStore.getBoolean("audio_eq5_enabled", false)
  val equalizerPreset = preferenceStore.getEnum("audio_eq5_preset", EqualizerPreset.FLAT)
  val equalizerBands = preferenceStore.getString("audio_eq5_bands", "0,0,0,0,0")
  val equalizerVolumeBoost = preferenceStore.getInt("audio_eq5_volume_boost", 0)

  // Mix with other apps instead of taking audio focus (mpvRx fd7e000ff). Off by default.
  val ignoreAudioFocus = preferenceStore.getBoolean("ignore_audio_focus", false)
  val backgroundPlayback = preferenceStore.getBoolean("automatic_background_playback", false)

  /** Audio-player-only background playback; video retains [backgroundPlayback]. */
  val audioBackgroundPlayback = preferenceStore.getBoolean("audio_player_background_playback", false)
  val volumeNormalization = preferenceStore.getBoolean("audio_volume_normalization", false)
  val drcEnabled = preferenceStore.getBoolean("audio_drc_enabled", false)

  /** Stereo widening for two-channel sources. Off by default. */
  val spatialAudio = preferenceStore.getBoolean("audio_spatial_audio", false)
  val autoEqProfile = preferenceStore.getString("audio_autoeq_profile", "")
  val autoEqEnabled = preferenceStore.getBoolean("audio_autoeq_enabled", true)
  val eqTargetInEar = preferenceStore.getBoolean("audio_eq_target_in_ear", false)
  val showAudioVisualizer = preferenceStore.getBoolean("show_audio_visualizer", true)
  val audioVisualizerStyle = preferenceStore.getEnum("audio_visualizer_style", AudioVisualizerStyle.Blob)
  val audioOrientation = preferenceStore.getEnum("audio_player_orientation", AudioPlayerOrientation.Auto)

  /** Queue and lyrics beside the music player in tablet landscape (mpvRx 5f9584b6). On by default, as before. */
  val dualPaneForTablet = preferenceStore.getBoolean("audio_dual_pane_for_tablet", true)
  val audioAmbientMode = preferenceStore.getBoolean("audio_ambient_mode", true)
  val audioWavySeekbar = preferenceStore.getBoolean("audio_wavy_seekbar", true)
  val enabledMusicTabs = preferenceStore.getStringSet(
    "enabled_music_tabs",
    setOf("SONGS", "ALBUMS", "ARTISTS", "PLAYLISTS", "FOLDERS"),
  )
  val musicTabOrder = preferenceStore.getObject(
    key = "music_tab_order",
    defaultValue = listOf("SONGS", "ALBUMS", "ARTISTS", "PLAYLISTS", "FOLDERS"),
    serializer = { list -> list.joinToString(",") },
    deserializer = { str ->
      val parsed = str.split(",").map { it.trim() }.filter { it.isNotEmpty() }
      val missing = listOf("SONGS", "ALBUMS", "ARTISTS", "PLAYLISTS", "FOLDERS") - parsed.toSet()
      parsed + missing
    },
  )

  /** A cover from Apple's iTunes Search for tracks with none. Off by default: each lookup sends the title, artist and album there. */
  val onlineCoverArt = preferenceStore.getBoolean("online_cover_art", false)

  /** One lyric line over other apps while music plays in the background. Off by default; needs "Display over other apps". */
  val floatingLyricsEnabled = preferenceStore.getBoolean("floating_lyrics_enabled", false)

  /** LRC.red and Better Lyrics after LRCLIB finds nothing. Off by default: each lookup sends the title and artist there. */
  val lyricsMoreSources = preferenceStore.getBoolean("lyrics_more_sources", false)
  val lyricsAutoTranslate = preferenceStore.getBoolean("lyrics_auto_translate", false)
  val lyricsTargetLanguage = preferenceStore.getString("lyrics_target_language", "en")
  val lyricsTranslationDisplayMode = preferenceStore.getEnum("lyrics_translation_display_mode", LyricsTranslationDisplayMode.DualLine)

  init {
    // Consolidate the old audio-only screen-lock switch into the single global setting.
    val legacyScreenLockPlayback = preferenceStore.getBoolean("play_audio_after_screen_lock", false)
    if (legacyScreenLockPlayback.get()) backgroundPlayback.set(true)
    if (legacyScreenLockPlayback.isSet()) legacyScreenLockPlayback.delete()
  }
}

enum class LyricsTranslationDisplayMode(
  @StringRes val title: Int,
) {
  DualLine(R.string.pref_lyrics_display_dual_line),
  Replace(R.string.pref_lyrics_display_replace),
}

enum class AudioPlayerOrientation(
  @StringRes val titleRes: Int,
) {
  Auto(R.string.pref_audio_channels_auto),
  Portrait(R.string.pref_player_orientation_portrait),
  Landscape(R.string.pref_player_orientation_landscape),
}

enum class AudioVisualizerStyle(
  @StringRes val title: Int,
) {
  Blob(R.string.pref_audio_visualizer_style_blob),
  Galaxy(R.string.pref_audio_visualizer_style_galaxy),
  Cuboid(R.string.pref_audio_visualizer_style_cuboid),
  Particle(R.string.pref_audio_visualizer_style_particle),
}

enum class AudioChannels(
  @StringRes val title: Int,
  val property: String,
  val value: String,
) {
  /** Let mpv prefer the source layout when the output device reports that it is supported. */
  Auto(R.string.pref_audio_channels_auto, "audio-channels", "auto"),

  /** Use the system-preferred layout and safely fall back to stereo. This is mpv's default. */
  AutoSafe(R.string.pref_audio_channels_auto_safe, "audio-channels", "auto-safe"),
  Mono(R.string.pref_audio_channels_mono, "audio-channels", "mono"),
  Stereo(R.string.pref_audio_channels_stereo, "audio-channels", "stereo"),
  ReverseStereo(R.string.pref_audio_channels_stereo_reversed, "af", "pan=[stereo|c0=c1|c1=c0]"),
}
