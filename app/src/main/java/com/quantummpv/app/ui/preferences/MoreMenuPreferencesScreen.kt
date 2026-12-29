/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.preferences

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.preferences.AppearancePreferences
import com.quantummpv.app.preferences.MoreMenuShortcut
import com.quantummpv.app.preferences.MultiChoiceSegmentedButton
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.presentation.Screen
import com.quantummpv.app.presentation.components.ConfirmDialog
import com.quantummpv.app.ui.browser.moreMenuShortcutIcon
import com.quantummpv.app.ui.browser.moreMenuShortcutLabel
import com.quantummpv.app.ui.icons.AppIcon
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.preferences.components.SwitchPreference
import com.quantummpv.app.ui.utils.LocalBackStack
import com.quantummpv.app.ui.utils.popSafely
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import me.zhanghai.compose.preference.Preference
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import org.koin.compose.koinInject

/** Settings → Appearance → Customize More menu: picks the optional rows of the dock's ⋮ menu. */
@Serializable
object MoreMenuPreferencesScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    val preferences = koinInject<AppearancePreferences>()
    val enabledNames by preferences.moreMenuShortcuts.collectAsState()
    val showSettings by preferences.showMoreMenuSettings.collectAsState()
    val showSupport by preferences.showMoreMenuSupport.collectAsState()
    val showButton by preferences.showMoreMenuButton.collectAsState()
    val showCustomize by preferences.showMoreMenuCustomize.collectAsState()
    // Set when the user removes the last row: nothing changes until they decide about the button.
    var pendingLastRemoval by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Re-reads the stored values so two quick toggles never overwrite each other with stale state.
    fun toggle(
      enabled: Boolean,
      willBeEmpty: () -> Boolean,
      apply: (Boolean) -> Unit,
    ) {
      if (!enabled && showButton && willBeEmpty()) {
        pendingLastRemoval = { apply(false) }
      } else {
        apply(enabled)
      }
    }

    pendingLastRemoval?.let { removeLastRow ->
      ConfirmDialog(
        title = stringResource(R.string.pref_more_menu_empty_title),
        subtitle = stringResource(R.string.pref_more_menu_empty_message),
        onConfirm = {
          pendingLastRemoval = null
          removeLastRow()
          preferences.showMoreMenuButton.set(false)
        },
        onCancel = { pendingLastRemoval = null },
      )
    }

    Scaffold(
      topBar = {
        SettingsTopAppBar(
          title = stringResource(R.string.pref_more_menu_title),
          onBack = { backStack.popSafely() },
        )
      },
    ) { padding ->
      ProvidePreferenceLocals {
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
          item {
            PreferenceCard {
              SwitchPreference(
                value = showButton,
                onValueChange = preferences::setMoreMenuButtonVisible,
                title = { Text(stringResource(R.string.pref_more_menu_button_title)) },
                summary = {
                  Text(stringResource(R.string.pref_more_menu_button_summary), color = MaterialTheme.colorScheme.outline)
                },
                icon = { ShortcutIcon(Icons.RoundedFilled.MoreVert) },
              )
              MoreMenuPlacementChoice(preferences)
            }
          }

          item {
            PreferenceCard {
              SwitchPreference(
                value = showSettings,
                onValueChange = { enabled ->
                  toggle(
                    enabled,
                    willBeEmpty = {
                      !MoreMenuShortcut.hasItems(
                        false,
                        preferences.showMoreMenuSupport.get(),
                        preferences.moreMenuShortcuts.get(),
                        preferences.showMoreMenuCustomize.get(),
                      )
                    },
                  ) { preferences.showMoreMenuSettings.set(it) }
                },
                title = { Text(stringResource(R.string.ui_settings)) },
                icon = { ShortcutIcon(Icons.RoundedFilled.Settings) },
              )
              PreferenceDivider()
              SwitchPreference(
                value = showSupport,
                onValueChange = { enabled ->
                  toggle(
                    enabled,
                    willBeEmpty = {
                      !MoreMenuShortcut.hasItems(
                        preferences.showMoreMenuSettings.get(),
                        false,
                        preferences.moreMenuShortcuts.get(),
                        preferences.showMoreMenuCustomize.get(),
                      )
                    },
                  ) { preferences.showMoreMenuSupport.set(it) }
                },
                title = { Text(stringResource(R.string.help_support_title)) },
                icon = { ShortcutIcon(Icons.RoundedFilled.HelpOutline) },
              )
            }
          }

          item { PreferenceSectionHeader(title = stringResource(R.string.pref_more_menu_optional_header)) }

          item {
            PreferenceCard {
              MoreMenuShortcut.entries.forEachIndexed { index, shortcut ->
                if (index > 0) PreferenceDivider()
                SwitchPreference(
                  value = shortcut.name in enabledNames,
                  onValueChange = { enabled ->
                    toggle(
                      enabled,
                      willBeEmpty = {
                        !MoreMenuShortcut.hasItems(
                          preferences.showMoreMenuSettings.get(),
                          preferences.showMoreMenuSupport.get(),
                          preferences.moreMenuShortcuts.get() - shortcut.name,
                          preferences.showMoreMenuCustomize.get(),
                        )
                      },
                    ) { on ->
                      val current = preferences.moreMenuShortcuts.get()
                      preferences.moreMenuShortcuts.set(if (on) current + shortcut.name else current - shortcut.name)
                    }
                  },
                  title = { Text(moreMenuShortcutLabel(shortcut)) },
                  icon = { ShortcutIcon(moreMenuShortcutIcon(shortcut)) },
                )
              }
            }
          }

          item {
            PreferenceCard {
              SwitchPreference(
                value = showCustomize,
                onValueChange = { enabled ->
                  toggle(
                    enabled,
                    willBeEmpty = {
                      !MoreMenuShortcut.hasItems(
                        preferences.showMoreMenuSettings.get(),
                        preferences.showMoreMenuSupport.get(),
                        preferences.moreMenuShortcuts.get(),
                      )
                    },
                  ) { preferences.showMoreMenuCustomize.set(it) }
                },
                title = { Text(stringResource(R.string.pref_more_menu_customize)) },
                summary = {
                  Text(stringResource(R.string.pref_more_menu_customize_summary), color = MaterialTheme.colorScheme.outline)
                },
                icon = { ShortcutIcon(Icons.RoundedFilled.Tune) },
              )
            }
          }

          item {
            PreferenceCard {
              Preference(
                title = { Text(stringResource(R.string.pref_more_menu_reset)) },
                summary = {
                  Text(stringResource(R.string.pref_more_menu_reset_summary), color = MaterialTheme.colorScheme.outline)
                },
                icon = { ShortcutIcon(Icons.RoundedFilled.Refresh) },
                onClick = { preferences.resetMoreMenu() },
              )
            }
          }
        }
      }
    }
  }
}

/** Beside the navigation bar or inside it. Folds away while the button is off or the classic bar is on. */
@Composable
internal fun MoreMenuPlacementChoice(preferences: AppearancePreferences) {
  val showButton by preferences.showMoreMenuButton.collectAsState()
  val legacyBar by preferences.legacyNavigationBar.collectAsState()
  val inBar by preferences.moreMenuInNavigationBar.collectAsState()
  AnimatedVisibility(visible = showButton && !legacyBar) {
    MultiChoiceSegmentedButton(
      choices =
        persistentListOf(
          stringResource(R.string.pref_more_menu_placement_separate),
          stringResource(R.string.pref_more_menu_placement_bar),
        ),
      selectedIndices = persistentListOf(if (inBar) 1 else 0),
      onClick = { index, _ -> preferences.moreMenuInNavigationBar.set(index == 1) },
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
  }
}

@Composable
private fun ShortcutIcon(icon: AppIcon) {
  Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
}
