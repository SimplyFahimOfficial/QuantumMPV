/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.preferences

import android.content.SharedPreferences
import com.quantummpv.app.preferences.preference.PreferenceKind
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Lets new installs get better defaults without changing anything for people who already use the app.
 *
 * A preference that was never written follows whatever default the code declares, so changing a default in
 * code would silently change the app for every existing user who never touched that setting. Each
 * generation below records the defaults it replaced. On first start after upgrading, an existing install
 * gets those old values written explicitly for every key it has not stored, so it keeps behaving exactly as
 * before; a fresh install skips straight to the current generation and sees the new defaults.
 */
internal object PreferenceDefaultsGeneration {
  const val KEY = "defaults_generation"

  /** Installs from before this mechanism existed. */
  private const val LEGACY = 1

  /** Defaults that generation `n` replaced, keyed by the generation that introduced the new value. */
  private val replacedDefaults: Map<Int, Map<String, Any>> =
    mapOf(
      2 to
        mapOf(
          // Recommended player HUD (fewer buttons, no scroll row) and no controls drawer.
          "top_right_controls" to "CAST,CURRENT_CHAPTER,DECODER,AUDIO_TRACK,SUBTITLES,MORE_OPTIONS",
          "bottom_right_controls" to "FRAME_NAVIGATION,CLIP,SCOPES,VIDEO_ZOOM,PICTURE_IN_PICTURE,ASPECT_RATIO",
          "bottom_left_controls" to
            "BACKGROUND_PLAYBACK,LOCK_CONTROLS,SCREEN_ROTATION,PLAYBACK_SPEED,REPEAT_MODE,SHUFFLE,AB_LOOP",
          "portrait_bottom_controls" to
            "CAST,SCREEN_ROTATION,DECODER,AUDIO_TRACK,SUBTITLES,BOOKMARKS_CHAPTERS,PLAYBACK_SPEED," +
            "BACKGROUND_PLAYBACK,REPEAT_MODE,SHUFFLE,VIDEO_ZOOM,FRAME_NAVIGATION,CLIP,SCOPES,ASPECT_RATIO," +
            "PICTURE_IN_PICTURE,LOCK_CONTROLS,MORE_OPTIONS",
          "show_controls_drawer" to true,
        ),
      // mpvRx 3.4.0 declares other defaults; these are the ones QuantumMPV installs were using.
      4 to
        mapOf(
          "app_theme" to "Dynamic",
          "profile_hidden_sections" to setOf("CONTINUE_WATCHING", "RECENTLY_ADDED"),
          "top_left_controls" to "BACK_ARROW,VIDEO_TITLE",
          "top_right_controls" to "CAST,CURRENT_CHAPTER,DECODER,AUDIO_TRACK,SUBTITLES,MORE_OPTIONS",
          "bottom_right_controls" to "FRAME_NAVIGATION,CLIP,SCOPES,VIDEO_ZOOM,PICTURE_IN_PICTURE,ASPECT_RATIO",
          "bottom_left_controls" to
            "BACKGROUND_PLAYBACK,LOCK_CONTROLS,SCREEN_ROTATION,PLAYBACK_SPEED,REPEAT_MODE,SHUFFLE,AB_LOOP",
          "portrait_bottom_controls" to
            "CAST,SCREEN_ROTATION,DECODER,AUDIO_TRACK,SUBTITLES,BOOKMARKS_CHAPTERS,PLAYBACK_SPEED," +
            "BACKGROUND_PLAYBACK,REPEAT_MODE,SHUFFLE,VIDEO_ZOOM,FRAME_NAVIGATION,CLIP,SCOPES,ASPECT_RATIO," +
            "PICTURE_IN_PICTURE,LOCK_CONTROLS,MORE_OPTIONS",
          "controls_anim_style" to "Default",
          "default_speed_presets" to
            setOf(
              "0.25", "0.5", "0.75", "1.0", "1.25", "1.5", "1.75", "2.0", "2.5", "3.0", "3.5", "4.0",
              "5.0", "6.0", "7.0", "8.0",
            ),
          "hdr_screen_mode" to "OFF",
          "hdr_last_selected_mode" to "BT_2020",
          "motion_interpolation_target_fps" to 0,
          "show_duration_field" to true,
          "show_folder_path" to true,
          "show_size_chip" to true,
          "show_total_size_chip" to true,
          "grayscale_watched_thumbnails" to false,
          "show_media_format_badges" to false,
          "thumbnail_generator" to "Native",
        ),
    )

  /** mpvRx adds these buttons to stored layouts once; QuantumMPV users already chose whether to keep them. */
  private val buttonMigrationFlags = listOf("cast_button_migration_complete", "clip_button_migration_complete")

  /**
   * Generation 3 makes the full layout the default again. It writes nothing for existing installs, because
   * a preference they never stored should follow the new default. It only drops stored copies of the
   * generation-2 compact layout (see [dropStoredCompactLayout]). Generation 4 is the move to mpvRx 3.4.0.
   */
  const val CURRENT: Int = 4

  private val compactLayout: Map<String, String> =
    mapOf(
      "top_right_controls" to "SUBTITLES,AUDIO_TRACK,MORE_OPTIONS",
      "bottom_right_controls" to "SCREEN_ROTATION,PICTURE_IN_PICTURE,ASPECT_RATIO",
      "bottom_left_controls" to "LOCK_CONTROLS,PLAYBACK_SPEED",
      "portrait_bottom_controls" to
        "LOCK_CONTROLS,SUBTITLES,AUDIO_TRACK,PLAYBACK_SPEED,SCREEN_ROTATION,MORE_OPTIONS",
    )

  /** Keys QuantumMPV 2.x backups carry that nothing declares any more, so import can still accept them. */
  val retiredKinds: Map<String, PreferenceKind> =
    buildMap {
      listOf("motion_style", "audio_eq5_preset", "audio_eq5_bands", "profile_layout")
        .forEach { put(it, PreferenceKind.STRING) }
      listOf(
        "portrait_playback_controls_position",
        "landscape_playback_controls_position",
      ).forEach { put(it, PreferenceKind.STRING) }
      listOf(
        "online_cover_art",
        "performance_mode",
        "show_images_in_browser",
        "liquid_glass_player",
        "hide_player_buttons_background",
        "show_recently_added_shelf",
        "audio_eq5_enabled",
      ).forEach { put(it, PreferenceKind.BOOLEAN) }
      put("audio_eq5_volume_boost", PreferenceKind.INT)
      put("ytdl_prefer_h264", PreferenceKind.BOOLEAN)
    }

  /**
   * Converts the retired settings of one imported backup into [editor], which already holds [imported].
   * Only the backup is consulted, so its choices win over whatever this install had.
   */
  fun convertImported(
    imported: Map<String, Any>,
    backupVersion: String,
    editor: SharedPreferences.Editor,
  ) {
    convertRetiredSettings(imported, editor)
    // At startup only an old "on" carries over; a backup's "off" is a choice too and must apply.
    mapOf(
      "online_cover_art" to "audio_high_quality_artwork",
      "show_images_in_browser" to "include_images_in_browser",
    ).forEach { (old, new) ->
      val value = imported[old] as? Boolean
      if (value != null && new !in imported) editor.putBoolean(new, value)
    }
    val motion = imported["motion_style"]
    if (motion != null && "reduce_motion" !in imported) {
      editor.putBoolean("reduce_motion", motion in setOf("REDUCED", "OFF"))
    }
    convertProfileLayout(imported, editor)
    val major = backupVersion.substringBefore('.').toIntOrNull()
    if (major != null && major < 3) remapStatsPage(imported, editor)
  }

  /** mpvRx's stats.lua pages: QuantumMPV's time and network readout (6) is page 7, its console (7) is off. */
  private fun remapStatsPage(
    stored: Map<String, *>,
    editor: SharedPreferences.Editor,
  ) {
    when (stored["enabled_stats_page"]) {
      6 -> editor.putInt("enabled_stats_page", 7)
      7 -> editor.putInt("enabled_stats_page", 0)
    }
  }

  /** Old defaults an existing install keeps, in case a caller needs to show or test them. */
  fun legacyDefault(key: String): Any? =
    replacedDefaults.entries
      .sortedBy { it.key }
      .firstNotNullOfOrNull { (_, defaults) -> defaults[key] }

  /**
   * Brings [preferences] to [CURRENT]. [hasOtherAppData] reports data outside these preferences (for
   * example the media database) so an install whose preferences are empty but which has been used before
   * is still treated as existing. Settings whose key or shape changed are converted on every call, so an
   * imported QuantumMPV backup is converted too.
   *
   * @return the generation the preferences were at before this call.
   */
  fun apply(
    preferences: SharedPreferences,
    hasOtherAppData: Boolean,
  ): Int {
    val stored = preferences.all
    val from =
      when (val value = stored[KEY]) {
        is Int -> value
        else -> if (stored.isEmpty() && !hasOtherAppData) CURRENT else LEGACY
      }
    val editor = preferences.edit()
    convertRetiredSettings(stored, editor)

    if (from < CURRENT) {
      val dropped = if (from < 3) dropStoredCompactLayout(stored, editor) else emptySet()
      // Later generations win over earlier ones for the same key; a stored value always wins.
      val defaults =
        replacedDefaults
          .filterKeys { it > from }
          .toSortedMap()
          .values
          .fold(emptyMap<String, Any>()) { all, next -> all + next }
      defaults.forEach { (key, value) ->
        if (key !in stored || key in dropped) editor.put(key, value)
      }
      buttonMigrationFlags.forEach { editor.putBoolean(it, true) }
      remapStatsPage(stored, editor)
    }
    // After the defaults, so a saved QuantumMPV profile layout wins over them.
    convertProfileLayout(stored, editor)
    if (from < CURRENT || KEY !in stored) editor.putInt(KEY, CURRENT)
    editor.apply()
    return from
  }

  private fun convertRetiredSettings(
    stored: Map<String, *>,
    editor: SharedPreferences.Editor,
  ) {
    // The one Liquid Glass switch now covers the player controls too.
    if (stored["liquid_glass_player"] == true) editor.putBoolean("liquid_glass_enabled", true)
    if (stored["hide_player_buttons_background"] == true && "player_buttons_background_opacity" !in stored) {
      editor.putFloat("player_buttons_background_opacity", 0f)
    }
    mapOf(
      "portrait_playback_controls_position" to "portrait_playback_controls_placement",
      "landscape_playback_controls_position" to "landscape_playback_controls_placement",
    ).forEach { (old, new) ->
      val placement =
        when (stored[old]) {
          "BelowSeekbar" -> "BelowSeekbar"
          "AboveSeekbar", "WithButtons" -> "AboveSeekbar"
          else -> null
        }
      if (placement != null && new !in stored) editor.putString(new, placement)
    }
    // mpvRx has one Reduce motion switch and its own image-browsing key.
    if (stored["motion_style"] in setOf("REDUCED", "OFF") && "reduce_motion" !in stored) {
      editor.putBoolean("reduce_motion", true)
    }
    if (stored["show_images_in_browser"] == true && "include_images_in_browser" !in stored) {
      editor.putBoolean("include_images_in_browser", true)
    }
    convertEqualizer(stored, editor)
    // 2.x's older H.264 switch, from before it had a codec choice.
    if (stored["ytdl_prefer_h264"] == true && stored["ytdl_codec_preference"].let { it == null || it == "AUTO" }) {
      editor.putString("ytdl_codec_preference", "H264")
    }
    // QuantumMPV's opt-in online cover art is upstream's high quality artwork.
    if (stored["online_cover_art"] == true && "audio_high_quality_artwork" !in stored) {
      editor.putBoolean("audio_high_quality_artwork", true)
    }
    listOf(
      "ytdl_prefer_h264",
      "online_cover_art",
      "motion_style",
      "performance_mode",
      "show_images_in_browser",
      "liquid_glass_player",
      "hide_player_buttons_background",
      "portrait_playback_controls_position",
      "landscape_playback_controls_position",
    ).filter(stored::containsKey).forEach(editor::remove)
  }

  /**
   * QuantumMPV kept the profile shelves in one `RECENTS,-PLAYLISTS,...` value (`-` hides) plus a separate
   * Recently added switch; mpvRx keeps an order and a hidden set.
   */
  private fun convertProfileLayout(
    stored: Map<String, *>,
    editor: SharedPreferences.Editor,
  ) {
    val layout = stored["profile_layout"] as? String
    val recentlyAdded = stored["show_recently_added_shelf"] as? Boolean
    if (layout == null && recentlyAdded == null) return
    val saved = layout.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty)
    if (saved.isNotEmpty()) {
      editor.putString("profile_section_order", saved.joinToString(",") { it.removePrefix("-") })
    }
    if ("profile_hidden_sections" !in stored) {
      val hidden = saved.filter { it.startsWith("-") }.map { it.removePrefix("-") }.toMutableSet()
      // Continue watching was off unless the layout showed it; Recently added follows its own switch.
      if ("CONTINUE_WATCHING" !in saved) hidden += "CONTINUE_WATCHING"
      if (recentlyAdded == true) hidden -= "RECENTLY_ADDED" else hidden += "RECENTLY_ADDED"
      editor.putStringSet("profile_hidden_sections", hidden)
    }
    editor.remove("profile_layout")
    editor.remove("show_recently_added_shelf")
  }

  /** D014: QuantumMPV's 5-band equalizer (`audio_eq5_*`) becomes mpvRx's 7-band one in manual mode. */
  private fun convertEqualizer(
    stored: Map<String, *>,
    editor: SharedPreferences.Editor,
  ) {
    val oldKeys = stored.keys.filter { it.startsWith("audio_eq5_") }
    if (oldKeys.isEmpty()) return
    if ("audio_equalizer_bands" !in stored) {
      // QuantumMPV fell back to the preset's gains for a missing or unreadable band.
      val preset = eq5Presets[stored["audio_eq5_preset"]] ?: List(5) { 0 }
      val saved = (stored["audio_eq5_bands"] as? String).orEmpty().split(',')
      val gains = List(5) { (saved.getOrNull(it)?.trim()?.toIntOrNull() ?: preset[it]).coerceIn(-15, 15) }
      editor.putString("audio_equalizer_bands", toSevenBands(gains).joinToString(","))
      editor.putString("audio_equalizer_mode", "MANUAL")
      editor.putBoolean("audio_equalizer_enabled", stored["audio_eq5_enabled"] == true)
      editor.putInt("audio_equalizer_volume_boost", (stored["audio_eq5_volume_boost"] as? Int ?: 0).coerceIn(0, 10))
    }
    oldKeys.forEach(editor::remove)
  }

  /** Reads the old curve at the new centre frequencies, linearly over log frequency; the ends are held. */
  internal fun toSevenBands(gains: List<Int>): List<Float> {
    val from = listOf(60.0, 230.0, 910.0, 3_600.0, 14_000.0)
    return listOf(60.0, 150.0, 400.0, 1_000.0, 2_500.0, 6_000.0, 14_000.0).map { frequency ->
      val upper = from.indexOfFirst { it >= frequency }.coerceAtLeast(1)
      val t = (ln(frequency / from[upper - 1]) / ln(from[upper] / from[upper - 1])).coerceIn(0.0, 1.0)
      val gain = gains[upper - 1] + (gains[upper] - gains[upper - 1]) * t
      ((gain * 10).roundToInt() / 10f).coerceIn(-12f, 12f)
    }
  }

  private val eq5Presets =
    mapOf(
      "ROCK" to listOf(4, 2, -1, 2, 4),
      "POP" to listOf(-1, 2, 4, 2, -1),
      "JAZZ" to listOf(3, 2, -1, 2, 3),
      "CLASSICAL" to listOf(3, 1, -1, 2, 3),
      "ELECTRONIC" to listOf(5, 3, 0, 2, 4),
      "BASS_BOOST" to listOf(5, 3, 0, -1, -2),
      "TREBLE_BOOST" to listOf(-2, -1, 0, 3, 5),
      "VOICE_BOOST" to listOf(2, 4, 5, 3, 1),
      "LOUDNESS" to listOf(4, 2, 0, 2, 4),
    )

  /**
   * The layout editor saves its list whenever it closes, so an install that merely opened it has the compact
   * layout stored without ever choosing it. Dropping a value that is exactly the old compact default lets that
   * region follow the new default; any other stored value is a real customization and stays.
   * Shortcut: this also drops a compact layout picked on purpose with "Use recommended layout"; that button
   * still sets it again.
   */
  private fun dropStoredCompactLayout(
    stored: Map<String, *>,
    editor: SharedPreferences.Editor,
  ): Set<String> =
    compactLayout
      .filter { (key, compact) -> stored[key] == compact }
      .keys
      .onEach(editor::remove)

  private fun SharedPreferences.Editor.put(
    key: String,
    value: Any,
  ) {
    when (value) {
      is String -> putString(key, value)
      is Boolean -> putBoolean(key, value)
      is Int -> putInt(key, value)
      is Long -> putLong(key, value)
      is Float -> putFloat(key, value)
      is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
      else -> error("Unsupported default type for $key")
    }
  }
}
