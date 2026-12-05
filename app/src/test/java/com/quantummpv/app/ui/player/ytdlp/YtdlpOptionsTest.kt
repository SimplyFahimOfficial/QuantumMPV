/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.ytdlp

import androidx.preference.PreferenceManager
import com.quantummpv.app.preferences.SubtitlesPreferences
import com.quantummpv.app.preferences.YtdlPreferences
import com.quantummpv.app.preferences.preference.AndroidPreferenceStore
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** yt-dlp subtitle options (mpvRx 9def3430). */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class YtdlpOptionsTest {
  private lateinit var ytdl: YtdlPreferences
  private lateinit var subtitles: SubtitlesPreferences

  @Before
  fun setUp() {
    val context = RuntimeEnvironment.getApplication()
    PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
    val store = AndroidPreferenceStore(context)
    ytdl = YtdlPreferences(store)
    subtitles = SubtitlesPreferences(store)
  }

  @Test
  fun preferredLanguagesBecomeFullMatchRegexesForRegionalAndOriginalTracks() {
    subtitles.preferredLanguages.set("eng, ja-JP,English,notalanguage")
    assertEquals("en(?:-.*)?,ja(?:-.*)?", YtdlpOptionSettings.fromPreferences(ytdl, subtitles).subtitleLanguages)
  }

  @Test
  fun explicitYtdlLanguagesAreKeptVerbatim() {
    subtitles.preferredLanguages.set("eng")
    ytdl.subtitleLanguages.set("en.*,ja")
    assertEquals("en.*,ja", YtdlpOptionSettings.fromPreferences(ytdl, subtitles).subtitleLanguages)
  }

  @Test
  fun noUsableLanguagesFallBackToAll() {
    subtitles.preferredLanguages.set("notalanguage")
    assertEquals("all", YtdlpOptionSettings.fromPreferences(ytdl, subtitles).subtitleLanguages)
  }

  @Test
  fun autoSubtitlesAreAlwaysExplicitlyEnabledOrDisabled() {
    val off = YtdlpOptionsBuilder.build(YtdlpOptionSettings(subtitleLanguages = "en(?:-.*)?,ja(?:-.*)?")).rawOptionItems
    assertTrue("no-write-auto-subs=" in off)
    assertFalse("write-auto-subs=" in off)
    assertTrue("sub-langs=\"en(?:-.*)?,ja(?:-.*)?\"" in off)

    val on = YtdlpOptionsBuilder.build(YtdlpOptionSettings(writeAutoSubs = true)).rawOptionItems
    assertTrue("write-auto-subs=" in on)
    assertFalse("no-write-auto-subs=" in on)
  }
}
