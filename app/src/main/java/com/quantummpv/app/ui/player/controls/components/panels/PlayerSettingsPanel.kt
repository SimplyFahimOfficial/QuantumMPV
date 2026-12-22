/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.controls.components.panels

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.rememberNavBackStack
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.R
import com.quantummpv.app.domain.player.TvDecoderPickerPolicy
import com.quantummpv.app.domain.player.TvSettingsPolicy
import com.quantummpv.app.preferences.DecoderPreferences
import com.quantummpv.app.preferences.PlayerPreferences
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.presentation.Screen
import com.quantummpv.app.ui.icons.AppIcon
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.player.MediaCodecEmbed
import com.quantummpv.app.ui.player.RendererBackendPolicy
import com.quantummpv.app.ui.player.controls.panelCardsColors
import com.quantummpv.app.ui.preferences.AudioPreferencesScreen
import com.quantummpv.app.ui.preferences.DecoderPreferencesScreen
import com.quantummpv.app.ui.preferences.GesturePreferencesScreen
import com.quantummpv.app.ui.preferences.PlayerControlsPreferencesScreen
import com.quantummpv.app.ui.preferences.PlayerPreferencesScreen
import com.quantummpv.app.ui.preferences.PreferenceCard
import com.quantummpv.app.ui.preferences.PreferenceDivider
import com.quantummpv.app.ui.preferences.SearchablePreferences
import com.quantummpv.app.ui.preferences.SettingsSearchNavigation
import com.quantummpv.app.ui.preferences.SettingsSearchScreen
import com.quantummpv.app.ui.preferences.SubtitlesPreferencesScreen
import com.quantummpv.app.ui.utils.LocalBackStack
import com.quantummpv.app.ui.utils.LocalShowSettingsBackArrow
import com.quantummpv.app.ui.utils.ScreenNavDisplay
import com.quantummpv.app.ui.utils.navigateTo
import com.quantummpv.app.utils.device.DeviceFormFactor
import com.quantummpv.app.utils.device.VulkanCapabilities
import kotlinx.serialization.Serializable
import me.zhanghai.compose.preference.Preference
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import org.koin.compose.koinInject

/**
 * Player settings opened over the video, which keeps playing (mpvRx 26df448a). The drawer hosts
 * QuantumMPV's own settings screens on a back stack of its own, so every option, its mpv.conf
 * ownership notice and its search entry behave exactly as in Settings. Back walks that stack and
 * closes the drawer from its first page.
 */
@Composable
fun PlayerSettingsPanel(onDismissRequest: () -> Unit) {
  @Suppress("UNCHECKED_CAST")
  val backStack = rememberNavBackStack(PlayerSettingsHomeScreen) as NavBackStack<Screen>
  BackHandler {
    if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else onDismissRequest()
  }
  val isPortrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
  // Portrait: the lower part of the screen, so the picture stays visible above. Landscape: a side drawer.
  Box(Modifier.fillMaxSize(), contentAlignment = if (isPortrait) Alignment.BottomCenter else Alignment.CenterEnd) {
    Surface(
      modifier =
        if (isPortrait) {
          Modifier.fillMaxWidth().fillMaxHeight(PORTRAIT_HEIGHT_FRACTION)
        } else {
          Modifier.fillMaxHeight().widthIn(max = 440.dp).fillMaxWidth(LANDSCAPE_WIDTH_FRACTION)
        },
      shape = MaterialTheme.shapes.extraLarge,
      color = panelCardsColors().containerColor,
    ) {
      // Search inside the panel only offers the pages the panel hosts.
      CompositionLocalProvider(
        LocalBackStack provides backStack,
        com.quantummpv.app.ui.utils.LocalSettingsSearchScope provides playerSettingsScreens,
      ) {
        ScreenNavDisplay(backStack = backStack, modifier = Modifier.fillMaxSize()) { screen ->
          CompositionLocalProvider(LocalShowSettingsBackArrow provides (screen != PlayerSettingsHomeScreen)) {
            if (screen == PlayerSettingsHomeScreen) PlayerSettingsHome(onDismissRequest) else screen.Content()
          }
        }
      }
    }
  }
}

private const val PORTRAIT_HEIGHT_FRACTION = 0.72f
private const val LANDSCAPE_WIDTH_FRACTION = 0.6f

/** First page of the player settings drawer; a key on its back stack, drawn by [PlayerSettingsHome]. */
@Serializable
internal data object PlayerSettingsHomeScreen : Screen {
  @Composable
  override fun Content() = Unit
}

private data class PlayerSettingsEntry(
  val title: Int,
  val icon: AppIcon,
  val screen: Screen,
)

private val playerSettingsEntries =
  listOf(
    PlayerSettingsEntry(R.string.pref_player, Icons.RoundedFilled.Slideshow, PlayerPreferencesScreen),
    PlayerSettingsEntry(R.string.pref_layout_title, Icons.RoundedFilled.Tune, PlayerControlsPreferencesScreen),
    PlayerSettingsEntry(R.string.pref_gesture, Icons.RoundedFilled.Gesture, GesturePreferencesScreen),
    PlayerSettingsEntry(R.string.pref_subtitles, Icons.RoundedFilled.Subtitles, SubtitlesPreferencesScreen),
    PlayerSettingsEntry(R.string.pref_audio, Icons.RoundedFilled.Audiotrack, AudioPreferencesScreen),
    PlayerSettingsEntry(R.string.pref_decoder, Icons.RoundedFilled.DeveloperBoard, DecoderPreferencesScreen),
  )

internal val playerSettingsScreens: Set<Screen> = playerSettingsEntries.map { it.screen }.toSet()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun usesVulkanForDirectMediaCodec(): Boolean =
  RendererBackendPolicy.canUseDirectMediaCodec(
    usesVulkan =
      RendererBackendPolicy.canUseVulkan(
        buildIncludesVulkan = BuildConfig.MPV_SUPPORTS_VULKAN,
        deviceSupportsVulkan = VulkanCapabilities.isDeviceSupported(LocalContext.current),
        userEnabledVulkan = koinInject<DecoderPreferences>().useVulkan.get(),
        forceOpenGlFallback = false,
      ),
    buildSupportsMediaCodecVulkan = BuildConfig.MPV_SUPPORTS_MEDIACODEC_VULKAN,
  )

@Composable
private fun PlayerSettingsHome(onDismissRequest: () -> Unit) {
  val backStack = LocalBackStack.current
  val resources = LocalResources.current
  val favoritesPref = koinInject<PlayerPreferences>().playerSettingsFavorites
  val favoriteKeys by favoritesPref.collectAsState()
  val isTelevision = DeviceFormFactor.isTelevision(LocalContext.current)
  val eligibleScreens =
    remember(isTelevision) {
      if (!isTelevision) {
        null
      } else {
        TvSettingsPolicy
          .eligible(
            entries =
              playerSettingsEntries.map { entry ->
                TvSettingsPolicy.Entry(
                  id = entry.screen::class.simpleName.orEmpty(),
                  requiresTouchOnlyGesture = entry.screen is GesturePreferencesScreen,
                )
              },
            isPlaying = false,
          ).map { it.id }.toSet()
      }
    }
  val visibleEntries =
    playerSettingsEntries.filter { eligibleScreens == null || it.screen::class.simpleName.orEmpty() in eligibleScreens }
  val decoderPreferences = koinInject<DecoderPreferences>()
  val canUseDirectMediaCodec = usesVulkanForDirectMediaCodec()
  val listState = rememberLazyListState()
  var lastFocusedEntryId by rememberSaveable { mutableStateOf<String?>(null) }
  LaunchedEffect(visibleEntries, isTelevision) {
    if (isTelevision) {
      val tvEntries = visibleEntries.map { TvSettingsPolicy.Entry(id = it.screen::class.simpleName.orEmpty()) }
      val target = TvSettingsPolicy.restoreFocus(lastFocusedEntryId, tvEntries)
      if (target >= 0) listState.scrollToItem(target + 1)
    }
  }
  val favorites =
    remember(favoriteKeys, resources, eligibleScreens) {
      SearchablePreferences
        .favorites(favoriteKeys, resources::getResourceEntryName)
        .filter { it.screen in playerSettingsScreens && (eligibleScreens == null || it.screen::class.simpleName.orEmpty() in eligibleScreens) }
    }
  Scaffold(
    containerColor = Color.Transparent,
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.player_settings_title)) },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
          IconButton(onClick = onDismissRequest) {
            Icon(Icons.RoundedFilled.Close, contentDescription = stringResource(R.string.ui_close))
          }
        },
        actions = {
          IconButton(onClick = { backStack.navigateTo(SettingsSearchScreen) }) {
            Icon(Icons.RoundedFilled.Search, contentDescription = stringResource(R.string.player_settings_search))
          }
        },
      )
    },
  ) { padding ->
    ProvidePreferenceLocals {
      LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(padding)) {
        item {
          Text(
            text = stringResource(R.string.player_settings_favorites),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
          )
          if (favorites.isEmpty()) {
            Text(
              text = stringResource(R.string.player_settings_pin_hint),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 24.dp),
            )
          } else {
            PreferenceCard {
              favorites.forEachIndexed { index, preference ->
                if (index > 0) PreferenceDivider()
                Preference(
                  title = { Text(preference.titleRes?.let { stringResource(it) } ?: preference.title.orEmpty()) },
                  icon = { Icon(Icons.RoundedFilled.Favorite, contentDescription = null) },
                  onClick = {
                    SettingsSearchNavigation.open(preference)
                    backStack.navigateTo(preference.screen)
                  },
                )
              }
            }
          }
        }
        item {
          PreferenceCard {
            visibleEntries.forEachIndexed { index, entry ->
              if (index > 0) PreferenceDivider()
              val entryId = entry.screen::class.simpleName.orEmpty()
              if (isTelevision && entry.screen is DecoderPreferencesScreen) {
                val hardwareDecoding by decoderPreferences.tryHWDecoding.collectAsState()
                val embedsDecoder by decoderPreferences.mediaCodecEmbed.collectAsState()
                val choice = TvDecoderPickerPolicy.currentChoice(hardwareDecoding, embedsDecoder, canUseDirectMediaCodec)
                Preference(
                  modifier =
                    Modifier.onFocusChanged { focusState ->
                      if (focusState.isFocused) lastFocusedEntryId = entryId
                    },
                  title = { Text(stringResource(entry.title) + " · " + TvDecoderPickerPolicy.describe(choice)) },
                  icon = { Icon(entry.icon, contentDescription = null) },
                  onClick = {
                    val next = TvDecoderPickerPolicy.step(choice, 1, canUseDirectMediaCodec)
                    TvDecoderPickerPolicy.switchesFor(next)?.let { switches ->
                      decoderPreferences.tryHWDecoding.set(switches.hardwareDecodingEnabled)
                      if (MediaCodecEmbed.isBuildSupported) {
                        decoderPreferences.mediaCodecEmbed.set(switches.embedsDecoder)
                      }
                    }
                  },
                )
              } else {
                Preference(
                  modifier =
                    Modifier.onFocusChanged { focusState ->
                      if (focusState.isFocused) lastFocusedEntryId = entryId
                    },
                  title = { Text(stringResource(entry.title)) },
                  icon = { Icon(entry.icon, contentDescription = null) },
                  onClick = { backStack.navigateTo(entry.screen) },
                )
              }
            }
          }
        }
        item {
          Text(
            text = stringResource(R.string.player_settings_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
          )
        }
      }
    }
  }
}
