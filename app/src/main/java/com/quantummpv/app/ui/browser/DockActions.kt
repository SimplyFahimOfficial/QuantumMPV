/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.browser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.unit.lerp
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
import com.quantummpv.app.ui.theme.AppMotion
import com.quantummpv.app.ui.utils.LocalBackStack
import com.quantummpv.app.ui.utils.LocalInlineSearchMorphModifier
import com.quantummpv.app.ui.utils.LocalSharedTransitionScope
import com.quantummpv.app.ui.utils.inlineSearchMorphKey
import com.quantummpv.app.ui.utils.navigateTo
import com.quantummpv.app.ui.utils.rememberSearchMorphModifier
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

  // Hides the dock button in the same frame the search bar appears, so the morph sees one end each.
  private val opening = mutableStateMapOf<MainScreen.MainTab, Boolean>()

  fun isAvailable(tab: MainScreen.MainTab): Boolean = registrations.containsKey(tab)

  fun isSearchActive(tab: MainScreen.MainTab): Boolean =
    registrations[tab]?.isSearchActive == true || opening[tab] == true

  fun request(tab: MainScreen.MainTab): Boolean {
    val registration = registrations[tab] ?: return false
    opening[tab] = true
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
    opening.remove(tab)
  }

  fun unregister(
    tab: MainScreen.MainTab,
    owner: Any,
  ) {
    if (registrations[tab]?.owner === owner) {
      registrations.remove(tab)
      opening.remove(tab)
    }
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

/**
 * Swaps a main tab's top bar for its inline search bar. While the dock owns Search the bar grows out
 * of the dock button and shrinks back into it; otherwise the two cross-fade. Outside the main tabs,
 * and under reduced motion, it is a plain swap.
 */
@Composable
internal fun DockSearchTopBarSwitcher(
  searchActive: Boolean,
  topBar: @Composable () -> Unit,
  searchBar: @Composable () -> Unit,
) {
  val tab = LocalMainSearchTab.current
  val sharedScope = LocalSharedTransitionScope.current
  if (tab == null || sharedScope == null || AppMotion.shouldReduceMotion()) {
    if (searchActive) searchBar() else topBar()
    return
  }
  val morphs = LocalMainSearchDockVisible.current
  AnimatedContent(
    targetState = searchActive,
    transitionSpec = {
      val transform =
        when {
          !morphs -> fadeIn(AppMotion.Effect.Alpha) togetherWith fadeOut(AppMotion.Effect.Alpha)

          // The bar arrives through the morph; only the outgoing title fades.
          targetState -> EnterTransition.None togetherWith fadeOut(AppMotion.Effect.Alpha)

          // The bar stays composed while it shrinks back into the button.
          else -> fadeIn(AppMotion.Effect.Alpha) togetherWith ExitTransition.KeepUntilTransitionsFinished
        }
      transform using SizeTransform(clip = false)
    },
    label = "dock_search_top_bar",
  ) { active ->
    if (active) {
      val morph = sharedScope.rememberSearchMorphModifier(this, inlineSearchMorphKey(tab.name))
      CompositionLocalProvider(LocalInlineSearchMorphModifier provides morph, content = searchBar)
    } else {
      topBar()
    }
  }
}

internal val DockActionSize = 48.dp
internal val DockActionGap = 8.dp

/** Outer margin of the dock and the gap between the pill and its buttons. */
internal data class DockSpacing(
  val margin: Dp,
  val gap: Dp,
)

/**
 * Tightens the margin and gap on narrow phones so every tab keeps a 48dp touch target. Pass the most
 * buttons the dock can show, so the spacing does not change when Search comes and goes.
 */
internal fun dockSpacing(
  availableWidth: Dp,
  tabCount: Int,
  buttonCount: Int,
): DockSpacing {
  val margin = NavigationBarState.floatingBarSpacing
  val pillWidth = availableWidth - margin * 2 - (DockActionSize + DockActionGap) * buttonCount
  return if (pillWidth >= DockActionSize * tabCount) {
    DockSpacing(margin, DockActionGap)
  } else {
    DockSpacing(8.dp, 4.dp)
  }
}

/** Width the dock's extra buttons take beside the navigation pill, including the gaps before them. */
internal fun dockActionsWidth(
  menu: Boolean,
  search: Boolean,
  gap: Dp = DockActionGap,
): Dp = (DockActionSize + gap) * listOf(menu, search).count { it }

/** The More menu and Search buttons beside the navigation pill, on the same glass or solid surface. */
@Composable
internal fun DockActions(
  showMenu: Boolean,
  onSearch: (() -> Unit)?,
  searchTab: MainScreen.MainTab,
  modifier: Modifier = Modifier,
  gap: Dp = DockActionGap,
) {
  val sharedScope = LocalSharedTransitionScope.current
  val reduceMotion = AppMotion.shouldReduceMotion()
  // A leaving button keeps the tab it was shown for, so it never flies to another tab's open search bar.
  val shownFor = remember { arrayOf(searchTab) }
  if (onSearch != null) shownFor[0] = searchTab
  val morphTab = shownFor[0]
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
    if (showMenu) MoreMenuButton()
    AnimatedVisibility(
      visible = onSearch != null,
      enter =
        if (reduceMotion) {
          EnterTransition.None
        } else {
          fadeIn(AppMotion.Effect.Alpha) + scaleIn(AppMotion.Spatial.Snappy, initialScale = 0.9f) +
            expandHorizontally(clip = false)
        },
      exit =
        if (reduceMotion) {
          ExitTransition.None
        } else {
          fadeOut(AppMotion.Effect.Alpha) + scaleOut(AppMotion.Spatial.Snappy, targetScale = 0.9f) +
            shrinkHorizontally(clip = false)
        },
    ) {
      val morph =
        if (sharedScope == null || reduceMotion) {
          Modifier
        } else {
          sharedScope.rememberSearchMorphModifier(this, inlineSearchMorphKey(morphTab.name))
        }
      DockButton(
        icon = Icons.RoundedFilled.Search,
        label = stringResource(R.string.settings_search_title),
        onClick = { onSearch?.invoke() },
        modifier = morph,
      )
    }
  }
}

@Composable
private fun DockButton(
  icon: AppIcon,
  label: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  val container = MaterialTheme.colorScheme.surfaceContainerHigh
  // While the mini player is docked the button grows to the pill's height and takes its corners, so
  // both sit the same distance below the player.
  val dock = NavigationBarState.dockProgress
  val shape =
    if (dock <= 0f) {
      CircleShape
    } else {
      val round = DockActionSize / 2
      val top = lerp(round, NavigationBarState.connectedDockCorner, dock)
      val bottom = lerp(round, 20.dp, dock)
      RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
    }
  LiquidGlassSurface(
    modifier = modifier,
    shape = shape,
    glassColor = container.copy(alpha = 0.34f),
    fallbackColor = container,
  ) {
    IconButton(
      onClick = onClick,
      shape = shape,
      modifier =
        Modifier.width(DockActionSize).animatedHeight {
          lerp(DockActionSize, NavigationBarState.navigationPillHeight, NavigationBarState.dockProgress)
        },
    ) {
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
