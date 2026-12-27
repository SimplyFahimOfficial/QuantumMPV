/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.preferences.AppearancePreferences
import com.quantummpv.app.preferences.MoreMenuShortcut
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.presentation.Screen
import com.quantummpv.app.presentation.components.AppDropdownMenu
import com.quantummpv.app.presentation.components.AppDropdownMenuItem
import com.quantummpv.app.presentation.components.LiquidGlassSurface
import com.quantummpv.app.ui.icons.AppIcon
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.utils.LocalBackStack
import com.quantummpv.app.ui.utils.navigateTo
import org.koin.compose.koinInject

/**
 * Routes the dock's Search button to the search each main tab already owns. Registrations are keyed by
 * tab because neighbouring pager pages stay composed offscreen.
 */
@Stable
internal class MainSearchActionController {
  private data class Registration(
    val owner: Any,
    val isSearchActive: Boolean,
    val action: () -> Unit,
  )

  private val registrations = mutableStateMapOf<MainScreen.MainTab, Registration>()

  fun isAvailable(tab: MainScreen.MainTab): Boolean = registrations.containsKey(tab)

  fun isSearchActive(tab: MainScreen.MainTab): Boolean = registrations[tab]?.isSearchActive == true

  fun request(tab: MainScreen.MainTab): Boolean {
    val registration = registrations[tab] ?: return false
    registration.action()
    return true
  }

  /** [owner] prevents an old page from clearing a newer one. */
  fun register(
    tab: MainScreen.MainTab,
    owner: Any,
    isSearchActive: Boolean,
    action: () -> Unit,
  ) {
    registrations[tab] = Registration(owner, isSearchActive, action)
  }

  fun unregister(
    tab: MainScreen.MainTab,
    owner: Any,
  ) {
    if (registrations[tab]?.owner === owner) registrations.remove(tab)
  }
}

/** Present only around pages hosted by [MainScreen]. */
internal val LocalMainSearchActionController = staticCompositionLocalOf<MainSearchActionController?> { null }

/** The main tab a pager page belongs to. */
internal val LocalMainSearchTab = staticCompositionLocalOf<MainScreen.MainTab?> { null }

/** True while MainScreen shows the floating dock that owns Search. */
internal val LocalMainSearchDockVisible = staticCompositionLocalOf { false }

/**
 * Registers [onSearch] with the dock's Search button and returns null, so the top bar shows no duplicate.
 * Outside the dock [onSearch] comes back unchanged.
 */
@Composable
internal fun mainTabSearchAction(
  isSearchActive: Boolean,
  onSearch: () -> Unit,
): (() -> Unit)? {
  val controller = LocalMainSearchActionController.current
  val tab = LocalMainSearchTab.current
  val dockOwnsSearch = controller != null && tab != null && LocalMainSearchDockVisible.current
  val latestAction = rememberUpdatedState(onSearch)
  val owner = remember { Any() }
  DisposableEffect(controller, tab, isSearchActive, dockOwnsSearch) {
    if (controller != null && tab != null && dockOwnsSearch) {
      controller.register(tab, owner, isSearchActive) { latestAction.value() }
    }
    onDispose { if (controller != null && tab != null) controller.unregister(tab, owner) }
  }
  return if (dockOwnsSearch) null else onSearch
}

internal val DockActionSize = 48.dp
internal val DockActionGap = 8.dp

/** Width the dock's extra buttons take beside the navigation pill, including the gaps before them. */
internal fun dockActionsWidth(
  menu: Boolean,
  search: Boolean,
): Dp = (DockActionSize + DockActionGap) * listOf(menu, search).count { it }

/** The More menu and Search buttons beside the navigation pill, on the same glass or solid surface. */
@Composable
internal fun DockActions(
  showMenu: Boolean,
  onSearch: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(DockActionGap)) {
    if (showMenu) MoreMenuButton()
    if (onSearch != null) {
      DockButton(Icons.RoundedFilled.Search, stringResource(R.string.settings_search_title), onSearch)
    }
  }
}

@Composable
private fun DockButton(
  icon: AppIcon,
  label: String,
  onClick: () -> Unit,
) {
  val container = MaterialTheme.colorScheme.surfaceContainerHigh
  LiquidGlassSurface(shape = CircleShape, glassColor = container.copy(alpha = 0.34f), fallbackColor = container) {
    IconButton(onClick = onClick, modifier = Modifier.size(DockActionSize)) {
      Icon(icon, contentDescription = label)
    }
  }
}

private class MoreMenuRow(
  val icon: AppIcon,
  val label: String,
  val screen: Screen,
)

@Composable
private fun MoreMenuButton() {
  val preferences = koinInject<AppearancePreferences>()
  val backStack = LocalBackStack.current
  val showSettings by preferences.showMoreMenuSettings.collectAsState()
  val showSupport by preferences.showMoreMenuSupport.collectAsState()
  val shortcuts by preferences.moreMenuShortcuts.collectAsState()
  var expanded by remember { mutableStateOf(false) }

  Box {
    DockButton(Icons.RoundedFilled.MoreVert, stringResource(R.string.ui_menu)) { expanded = true }
    AppDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      val rows =
        buildList {
          if (showSettings) {
            add(
              MoreMenuRow(
                Icons.RoundedFilled.Settings,
                stringResource(R.string.ui_settings),
                com.quantummpv.app.ui.preferences.PreferencesScreen,
              ),
            )
          }
          if (showSupport) {
            add(
              MoreMenuRow(
                Icons.RoundedFilled.HelpOutline,
                stringResource(R.string.help_support_title),
                com.quantummpv.app.ui.preferences.HelpSupportScreen,
              ),
            )
          }
          MoreMenuShortcut.resolve(shortcuts).forEach {
            add(MoreMenuRow(moreMenuShortcutIcon(it), moreMenuShortcutLabel(it), moreMenuShortcutScreen(it)))
          }
        }
      rows.forEachIndexed { index, row ->
        AppDropdownMenuItem(
          index = index,
          itemCount = rows.size,
          text = { Text(row.label) },
          leadingIcon = { Icon(row.icon, contentDescription = null) },
          onClick = {
            expanded = false
            backStack.navigateTo(row.screen)
          },
        )
      }
    }
  }
}

@Composable
internal fun moreMenuShortcutLabel(shortcut: MoreMenuShortcut): String =
  stringResource(
    when (shortcut) {
      MoreMenuShortcut.APPEARANCE -> R.string.pref_appearance_title
      MoreMenuShortcut.PLAYER -> R.string.pref_player
      MoreMenuShortcut.DECODER -> R.string.pref_decoder
      MoreMenuShortcut.AUDIO -> R.string.pref_audio
      MoreMenuShortcut.SUBTITLES -> R.string.pref_subtitles
      MoreMenuShortcut.GESTURES -> R.string.pref_gesture
      MoreMenuShortcut.LIBRARY_INSIGHTS -> R.string.library_insights_title
      MoreMenuShortcut.RECENTS -> R.string.ui_recents
      MoreMenuShortcut.PLAYLISTS -> R.string.ui_playlists
    },
  )

internal fun moreMenuShortcutIcon(shortcut: MoreMenuShortcut) =
  when (shortcut) {
    MoreMenuShortcut.APPEARANCE -> Icons.RoundedFilled.Palette
    MoreMenuShortcut.PLAYER -> Icons.RoundedFilled.Slideshow
    MoreMenuShortcut.DECODER -> Icons.RoundedFilled.DeveloperBoard
    MoreMenuShortcut.AUDIO -> Icons.RoundedFilled.Audiotrack
    MoreMenuShortcut.SUBTITLES -> Icons.RoundedFilled.Subtitles
    MoreMenuShortcut.GESTURES -> Icons.RoundedFilled.Gesture
    MoreMenuShortcut.LIBRARY_INSIGHTS -> Icons.RoundedFilled.Insights
    MoreMenuShortcut.RECENTS -> Icons.RoundedFilled.History
    MoreMenuShortcut.PLAYLISTS -> Icons.RoundedFilled.PlaylistPlay
  }

private fun moreMenuShortcutScreen(shortcut: MoreMenuShortcut): Screen =
  when (shortcut) {
    MoreMenuShortcut.APPEARANCE -> com.quantummpv.app.ui.preferences.AppearancePreferencesScreen
    MoreMenuShortcut.PLAYER -> com.quantummpv.app.ui.preferences.PlayerPreferencesScreen
    MoreMenuShortcut.DECODER -> com.quantummpv.app.ui.preferences.DecoderPreferencesScreen
    MoreMenuShortcut.AUDIO -> com.quantummpv.app.ui.preferences.AudioPreferencesScreen
    MoreMenuShortcut.SUBTITLES -> com.quantummpv.app.ui.preferences.SubtitlesPreferencesScreen
    MoreMenuShortcut.GESTURES -> com.quantummpv.app.ui.preferences.GesturePreferencesScreen
    MoreMenuShortcut.LIBRARY_INSIGHTS -> com.quantummpv.app.ui.browser.insights.LibraryInsightsScreen
    MoreMenuShortcut.RECENTS -> com.quantummpv.app.ui.browser.recentlyplayed.RecentlyPlayedScreen
    MoreMenuShortcut.PLAYLISTS -> com.quantummpv.app.ui.browser.playlist.PlaylistScreen
  }
