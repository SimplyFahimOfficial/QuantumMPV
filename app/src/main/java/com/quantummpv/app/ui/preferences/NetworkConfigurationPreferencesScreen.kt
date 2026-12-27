/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.preferences

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.R
import com.quantummpv.app.preferences.AdvancedPreferences
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.ui.preferences.components.SwitchPreference
import com.quantummpv.app.ui.tv.tvContentFocus
import com.quantummpv.app.ui.utils.LocalBackStack
import com.quantummpv.app.ui.utils.popSafely
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject

@Serializable
object NetworkConfigurationPreferencesScreen : ScrollableSettingsScreen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    if (!BuildConfig.ENABLE_YTDLP && !BuildConfig.ENABLE_TORRENT) {
      // Old saved navigation stacks may still contain this former settings destination.
      PreferencesScreen.Content()
      return
    }
    val backStack = LocalBackStack.current
    val preferences = koinInject<AdvancedPreferences>()
    val enableP2pStreaming by preferences.enableP2pStreaming.collectAsState()

    Scaffold(
      contentWindowInsets = settingsContentWindowInsets(),
      topBar = {
        SettingsTopAppBar(
          title = stringResource(R.string.ui_network),
          onBack = { backStack.popSafely() },
        )
      },
    ) { padding ->
      ProvideExpressivePreferenceLocals {
        val (settingsListState, settingsHighlight) =
          rememberSettingsSearchList(NetworkConfigurationPreferencesScreen, MaterialTheme.colorScheme.primary)
        LazyColumn(
          state = settingsListState,
          contentPadding = settingsContentPadding(PaddingValues(bottom = 24.dp)),
          modifier =
            Modifier
              .fillMaxSize()
              .tvContentFocus()
              .padding(padding)
              .then(settingsHighlight),
        ) {
          if (BuildConfig.ENABLE_YTDLP) {
            item(key = "ytdlp") { YtdlpManagerSections() }
          }

          if (BuildConfig.ENABLE_TORRENT) {
            item(key = "p2p_header") {
              PreferenceSectionHeader(
                position =
                  if (BuildConfig.ENABLE_YTDLP) {
                    PreferenceSectionPosition.Middle
                  } else {
                    PreferenceSectionPosition.First
                  },
                title = stringResource(R.string.pref_section_p2p_streaming),
                modifier = Modifier.settingsSearchTarget(R.string.pref_section_p2p_streaming),
              )
            }
            item(key = "p2p_settings") {
              PreferenceCard {
                SwitchPreference(
                  modifier = Modifier.settingsSearchTarget(R.string.pref_enable_p2p_streaming_title),
                  value = enableP2pStreaming,
                  onValueChange = preferences.enableP2pStreaming::set,
                  title = { Text(stringResource(R.string.pref_enable_p2p_streaming_title)) },
                  summary = {
                    Text(
                      stringResource(R.string.pref_enable_p2p_streaming_summary),
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  },
                )
              }
            }
          }
        }
      }
    }
  }
}
