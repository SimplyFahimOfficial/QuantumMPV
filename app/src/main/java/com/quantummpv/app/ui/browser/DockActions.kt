/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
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
  /** Widest a button beside the pill may be. */
  val buttonSize: Dp = DockActionSize,
)

/**
 * Buttons are as wide as the pill is tall. On narrow phones the margin and gap tighten, then the
 * buttons narrow, so every tab keeps a 48dp touch target. Pass the most buttons the dock can show, so
 * the spacing does not change when Search comes and goes.
 */
internal fun dockSpacing(
  availableWidth: Dp,
  tabCount: Int,
  buttonCount: Int,
  buttonSize: Dp = DockActionSize,
): DockSpacing {
  val margin = NavigationBarState.floatingBarSpacing
  val pillWidth = availableWidth - margin * 2 - (buttonSize + DockActionGap) * buttonCount
  if (pillWidth >= DockActionSize * tabCount) return DockSpacing(margin, DockActionGap, buttonSize)
  val tight = DockSpacing(8.dp, 4.dp, buttonSize)
  if (buttonCount == 0) return tight
  val room = (availableWidth - tight.margin * 2 - DockActionSize * tabCount) / buttonCount - tight.gap
  return tight.copy(buttonSize = room.coerceIn(DockActionSize, buttonSize))
}

/** Width the dock's extra buttons take beside the navigation pill, including the gaps before them. */
internal fun dockActionsWidth(
  menu: Boolean,
  search: Boolean,
  gap: Dp = DockActionGap,
  buttonSize: Dp = DockActionSize,
): Dp = (buttonSize + gap) * listOf(menu, search).count { it }

/** The More menu and Search buttons beside the navigation pill, on the same glass or solid surface. */
@Composable
internal fun DockActions(
  showMenu: Boolean,
  onSearch: (() -> Unit)?,
  searchTab: MainScreen.MainTab,
  moreMenu: MoreMenuState,
  modifier: Modifier = Modifier,
  gap: Dp = DockActionGap,
  buttonSize: Dp = DockActionSize,
) {
  val sharedScope = LocalSharedTransitionScope.current
  val reduceMotion = AppMotion.shouldReduceMotion()
  // A leaving button keeps the tab it was shown for, so it never flies to another tab's open search bar.
  val shownFor = remember { arrayOf(searchTab) }
  if (onSearch != null) shownFor[0] = searchTab
  val morphTab = shownFor[0]
  // Both buttons come and go the same way.
  val enter =
    if (reduceMotion) {
      EnterTransition.None
    } else {
      fadeIn(AppMotion.Effect.Alpha) + scaleIn(AppMotion.Spatial.Snappy, initialScale = 0.9f) +
        expandHorizontally(clip = false)
    }
  val exit =
    if (reduceMotion) {
      ExitTransition.None
    } else {
      fadeOut(AppMotion.Effect.Alpha) + scaleOut(AppMotion.Spatial.Snappy, targetScale = 0.9f) +
        shrinkHorizontally(clip = false)
    }
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
    AnimatedVisibility(visible = showMenu, enter = enter, exit = exit) {
      // A button on its way out must not report its position: the pill's item owns the menu by then.
      MoreMenuButton(moreMenu, buttonSize, active = showMenu)
    }
    AnimatedVisibility(visible = onSearch != null, enter = enter, exit = exit) {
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
        maxWidth = buttonSize,
      )
    }
  }
}

/** A button beside the pill. It is as tall as the pill and folds down with it on scroll. */
@Composable
private fun DockButton(
  icon: AppIcon,
  label: String,
  maxWidth: Dp,
  modifier: Modifier = Modifier,
  iconModifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  val container = MaterialTheme.colorScheme.surfaceContainerHigh
  val labels = rememberNavLabelMetrics()
  val height = { MainNavigationCollapsedHeight + labels.height * labels.fraction.value }
  // While the mini player is docked the button takes the pill's corners, so both sit the same
  // distance below the player.
  val dock = NavigationBarState.dockProgress
  val shape =
    if (dock <= 0f) {
      CircleShape
    } else {
      val round = NavigationBarState.navigationPillHeight / 2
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
      modifier = Modifier.animatedSize(width = { minOf(height(), maxWidth) }, height = height),
    ) {
      Icon(icon, contentDescription = label, modifier = iconModifier.size(mainNavigationIconSize()))
    }
  }
}

/** An exact size that may change every frame: the lambdas are read while measuring, not composing. */
private fun Modifier.animatedSize(
  width: () -> Dp,
  height: () -> Dp,
): Modifier =
  layout { measurable, constraints ->
    val widthPx = width().roundToPx()
    val heightPx = height().roundToPx()
    val placeable = measurable.measure(Constraints.fixed(widthPx, heightPx))
    layout(widthPx, heightPx) { placeable.place(0, 0) }
  }

/** Turns the three dots on their side while the menu is open, with a small overshoot. */
@Composable
internal fun Modifier.menuRotation(open: Boolean): Modifier {
  val angle by animateFloatAsState(
    targetValue = if (open) 90f else 0f,
    animationSpec = if (AppMotion.shouldReduceMotion()) snap() else AppMotion.Spatial.Snappy,
    label = "more_menu_rotation",
  )
  return graphicsLayer { rotationZ = angle }
}

private class MoreMenuRow(
  val icon: AppIcon,
  val label: String,
  val screen: Screen,
)

/** The More menu's open state, shared by whichever control opens it and the menu drawn on glass. */
internal class MoreMenuState {
  /** Bounds of the More control in root coordinates while the glass menu is open, null otherwise. */
  var anchor by mutableStateOf<Rect?>(null)

  /** The popup used without Liquid Glass. */
  var popupOpen by mutableStateOf(false)

  val isOpen: Boolean get() = anchor != null || popupOpen

  /** The More control, which gets keyboard focus back when the menu closes. */
  val buttonFocus = FocusRequester()

  // Kept current by [MoreMenuAnchor], so gestures can open the menu without composing anything.
  var bounds = Rect.Zero
  var glass = false

  fun open() {
    if (glass) anchor = bounds else popupOpen = true
  }

  fun close() {
    anchor = null
    popupOpen = false
  }
}

@Composable
private fun rememberMoreMenuRows(): List<MoreMenuRow> {
  val preferences = koinInject<AppearancePreferences>()
  val showSettings by preferences.showMoreMenuSettings.collectAsState()
  val showSupport by preferences.showMoreMenuSupport.collectAsState()
  val shortcuts by preferences.moreMenuShortcuts.collectAsState()
  val showCustomize by preferences.showMoreMenuCustomize.collectAsState()
  return buildList {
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
    if (showCustomize) {
      add(
        MoreMenuRow(
          Icons.RoundedFilled.Tune,
          stringResource(R.string.pref_more_menu_customize),
          com.quantummpv.app.ui.preferences.MoreMenuPreferencesScreen,
        ),
      )
    }
  }
}

/** Wraps the control that opens the More menu: tracks where it is and hosts the popup. */
@Composable
internal fun MoreMenuAnchor(
  state: MoreMenuState,
  modifier: Modifier = Modifier,
  active: Boolean = true,
  content: @Composable () -> Unit,
) {
  val glass by koinInject<AppearancePreferences>().liquidGlassEnabled.collectAsState()
  val backStack = LocalBackStack.current
  SideEffect { state.glass = glass }

  val tracking =
    if (active) {
      Modifier.onGloballyPositioned { state.bounds = it.boundsInRoot() }.focusRequester(state.buttonFocus)
    } else {
      Modifier
    }
  Box(modifier.then(tracking).focusGroup()) {
    content()
    AppDropdownMenu(expanded = active && state.popupOpen, onDismissRequest = { state.popupOpen = false }) {
      val rows = rememberMoreMenuRows()
      rows.forEachIndexed { index, row ->
        AppDropdownMenuItem(
          index = index,
          itemCount = rows.size,
          text = { Text(row.label) },
          leadingIcon = { Icon(row.icon, contentDescription = null) },
          onClick = {
            state.popupOpen = false
            backStack.navigateTo(row.screen)
          },
        )
      }
    }
  }
}

@Composable
private fun MoreMenuButton(
  state: MoreMenuState,
  maxWidth: Dp,
  active: Boolean,
) {
  MoreMenuAnchor(state, active = active) {
    DockButton(
      icon = Icons.RoundedFilled.MoreVert,
      label = stringResource(R.string.ui_menu),
      maxWidth = maxWidth,
      iconModifier = Modifier.menuRotation(state.isOpen),
      onClick = state::open,
    )
  }
}

/**
 * The More menu on glass. A popup is a separate window and cannot sample the screen behind it, so this
 * is drawn over the screen itself, just above the button. Tapping outside or going back closes it.
 */
@Composable
internal fun GlassMoreMenu(
  state: MoreMenuState,
  modifier: Modifier = Modifier,
) {
  val anchor = state.anchor
  // Kept through the exit animation.
  var shownAnchor by remember { mutableStateOf(Rect.Zero) }
  if (anchor != null) shownAnchor = anchor
  var origin by remember { mutableStateOf(Offset.Zero) }
  val reduceMotion = AppMotion.shouldReduceMotion()
  val backStack = LocalBackStack.current
  val menuLabel = stringResource(R.string.ui_menu)
  val closeLabel = stringResource(R.string.generic_close)
  val close = {
    state.close()
    val _ = state.buttonFocus.requestFocus()
  }

  // Registered only while open, so it sits above the back handlers of the pages underneath.
  if (anchor != null) BackHandler(onBack = close)
  val statusBars = WindowInsets.statusBars
  Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
    AnimatedVisibility(
      visible = anchor != null,
      enter = if (reduceMotion) EnterTransition.None else fadeIn(AppMotion.Effect.Alpha),
      exit = if (reduceMotion) ExitTransition.None else fadeOut(AppMotion.Effect.Alpha),
    ) {
      Box(Modifier.fillMaxSize()) {
        Box(
          Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { close() } }
            .semantics {
              contentDescription = closeLabel
              onClick {
                close()
                true
              }
            },
        )
        LiquidGlassSurface(
          shape = RoundedCornerShape(GlassMenuCorner),
          cornerRadius = GlassMenuCorner,
          glassColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
          fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier =
            Modifier
              .layout { measurable, constraints ->
                val gap = 8.dp.roundToPx()
                // The mini player draws above this screen, so the menu has to end above it.
                val playerTop = NavigationBarState.miniPlayerTopPx
                val floor =
                  if (NavigationBarState.isMiniPlayerVisible && playerTop > 0f) {
                    minOf(shownAnchor.top, playerTop)
                  } else {
                    shownAnchor.top
                  }
                val bottom = (floor - origin.y).toInt() - gap
                val room = (bottom - statusBars.getTop(this)).coerceAtLeast(0)
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = room))
                layout(constraints.maxWidth, constraints.maxHeight) {
                  val start = (shownAnchor.right - origin.x).toInt() - placeable.width
                  placeable.place(
                    start.coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0)),
                    (bottom - placeable.height).coerceAtLeast(0),
                  )
                }
              }
              // After the placement above, so the menu grows out of its own corner by the button.
              .animateEnterExit(
                enter =
                  if (reduceMotion) {
                    EnterTransition.None
                  } else {
                    scaleIn(AppMotion.Spatial.Snappy, initialScale = 0.6f, transformOrigin = TransformOrigin(1f, 1f))
                  },
                exit =
                  if (reduceMotion) {
                    ExitTransition.None
                  } else {
                    scaleOut(AppMotion.Effect.Alpha, targetScale = 0.8f, transformOrigin = TransformOrigin(1f, 1f))
                  },
              ).semantics {
                paneTitle = menuLabel
                isTraversalGroup = true
              },
        ) {
          val menuFocus = remember { FocusRequester() }
          LaunchedEffect(Unit) { val _ = menuFocus.requestFocus() }
          Column(
            Modifier
              .focusRequester(menuFocus)
              // A popup would trap keyboard focus; this has to do it itself while open.
              .focusProperties { onExit = { if (state.anchor != null) cancelFocusChange() } }
              .focusGroup()
              .width(IntrinsicSize.Max)
              .widthIn(min = 200.dp, max = 320.dp)
              .verticalScroll(rememberScrollState())
              .padding(vertical = 8.dp),
          ) {
            rememberMoreMenuRows().forEach { row ->
              DropdownMenuItem(
                text = { Text(row.label) },
                leadingIcon = { Icon(row.icon, contentDescription = null) },
                onClick = {
                  close()
                  backStack.navigateTo(row.screen)
                },
              )
            }
          }
        }
      }
    }
  }
}

private val GlassMenuCorner = 24.dp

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
