/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.controls.components.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.preferences.CustomFilterPreset
import com.quantummpv.app.preferences.DecoderPreferences
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.presentation.components.ConfirmDialog
import com.quantummpv.app.presentation.components.ExpandableCard
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.player.FilterPreset
import com.quantummpv.app.ui.player.PlaybackSession
import com.quantummpv.app.ui.player.controls.CARDS_MAX_WIDTH
import com.quantummpv.app.ui.player.controls.panelCardsColors
import com.quantummpv.app.ui.theme.spacing
import com.quantummpv.app.ui.utils.currentMpvConfigOverrideOptions
import org.koin.compose.koinInject
import com.quantummpv.app.presentation.components.AppDropdownMenu as DropdownMenu
import com.quantummpv.app.presentation.components.AppDropdownMenuItem as DropdownMenuItem

/** Writes the six filter values to the preferences and to mpv; shared by built-in and custom presets. */
private fun applyFilterValues(
  decoderPreferences: DecoderPreferences,
  brightness: Int,
  saturation: Int,
  contrast: Int,
  gamma: Int,
  hue: Int,
  sharpness: Int,
) {
  decoderPreferences.brightnessFilter.set(brightness)
  decoderPreferences.saturationFilter.set(saturation)
  decoderPreferences.contrastFilter.set(contrast)
  decoderPreferences.gammaFilter.set(gamma)
  decoderPreferences.hueFilter.set(hue)
  decoderPreferences.sharpnessFilter.set(sharpness)

  // Apply to MPV
  PlaybackSession.setPropertyInt("brightness", brightness)
  PlaybackSession.setPropertyInt("saturation", saturation)
  PlaybackSession.setPropertyInt("contrast", contrast)
  PlaybackSession.setPropertyInt("gamma", gamma)
  PlaybackSession.setPropertyInt("hue", hue)
  PlaybackSession.setPropertyInt("sharpen", sharpness)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoSettingsFilterPresetsCard(modifier: Modifier = Modifier) {
  val decoderPreferences = koinInject<DecoderPreferences>()
  val configOwnedOptions = currentMpvConfigOverrideOptions()
  val presetOptions = setOf("brightness", "saturation", "contrast", "gamma", "hue", "sharpen")
  val presetsEnabled = presetOptions.none(configOwnedOptions::contains)
  var isExpanded by remember { mutableStateOf(true) }

  // Collect current filter values
  val brightness by decoderPreferences.brightnessFilter.collectAsState()
  val saturation by decoderPreferences.saturationFilter.collectAsState()
  val contrast by decoderPreferences.contrastFilter.collectAsState()
  val gamma by decoderPreferences.gammaFilter.collectAsState()
  val hue by decoderPreferences.hueFilter.collectAsState()
  val sharpness by decoderPreferences.sharpnessFilter.collectAsState()
  val customPresets by decoderPreferences.customFilterPresets.collectAsState()

  // Find matching preset based on current filter values
  val currentPreset =
    FilterPreset.entries.find { preset ->
      preset.brightness == brightness &&
        preset.saturation == saturation &&
        preset.contrast == contrast &&
        preset.gamma == gamma &&
        preset.hue == hue &&
        preset.sharpness == sharpness
    } ?: FilterPreset.NONE.takeIf {
      brightness == 0 && saturation == 0 && contrast == 0 && gamma == 0 && hue == 0 && sharpness == 0
    }
  val activeCustomPreset =
    customPresets.firstOrNull {
      it.brightness == brightness &&
        it.saturation == saturation &&
        it.contrast == contrast &&
        it.gamma == gamma &&
        it.hue == hue &&
        it.sharpness == sharpness
    }
  val atPresetLimit = customPresets.size >= CustomFilterPreset.MAX_PRESETS

  // isNamingPreset with presetBeingRenamed == null means a new preset is being saved.
  var isNamingPreset by remember { mutableStateOf(false) }
  var presetBeingRenamed by remember { mutableStateOf<CustomFilterPreset?>(null) }
  var presetPendingDeletion by remember { mutableStateOf<CustomFilterPreset?>(null) }
  var presetMenuOwner by remember { mutableStateOf<String?>(null) }

  /** Returns an error string resource, or null once the preset list has been updated. */
  fun commitName(rawName: String): Int? {
    val cleanName = CustomFilterPreset.normalizeName(rawName)
    if (cleanName.isEmpty()) return R.string.filter_preset_name_empty
    val renamed = presetBeingRenamed
    // A rename may change only the case of its own name; anything else must not overwrite another preset.
    if (customPresets.any { it.hasName(cleanName) && it.name != renamed?.name }) {
      return R.string.filter_preset_name_taken
    }
    val updated =
      if (renamed != null) {
        customPresets.map { if (it.name == renamed.name) it.copy(name = cleanName) else it }
      } else {
        if (atPresetLimit) return R.string.filter_preset_limit_reached
        customPresets +
          CustomFilterPreset(cleanName, brightness, saturation, contrast, gamma, hue, sharpness)
      }
    decoderPreferences.customFilterPresets.set(updated)
    isNamingPreset = false
    presetBeingRenamed = null
    return null
  }

  ExpandableCard(
    isExpanded = isExpanded,
    onExpand = { isExpanded = !isExpanded },
    title = {
      Row(
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
      ) {
        Icon(Icons.RoundedFilled.AutoAwesome, null)
        Text(
          androidx.compose.ui.res
            .stringResource(com.quantummpv.app.R.string.ui_filter_presets),
        )
      }
    },
    colors = panelCardsColors(),
    modifier = modifier.widthIn(max = CARDS_MAX_WIDTH),
  ) {
    Column(
      modifier = Modifier.padding(vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterPreset.entries.forEach { preset ->
          FilterChip(
            selected = currentPreset == preset,
            enabled = presetsEnabled,
            onClick = {
              applyFilterValues(
                decoderPreferences,
                preset.brightness,
                preset.saturation,
                preset.contrast,
                preset.gamma,
                preset.hue,
                preset.sharpness,
              )
            },
            label = { Text(stringResource(preset.displayNameRes)) },
            leadingIcon = null,
          )
        }
      }

      // Show description for selected preset
      currentPreset?.let { preset ->
        if (preset.descriptionRes != 0) {
          Text(
            text = stringResource(preset.descriptionRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.filter_preset_custom_section),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
          enabled = !atPresetLimit,
          onClick = {
            presetBeingRenamed = null
            isNamingPreset = true
          },
        ) {
          Icon(Icons.RoundedFilled.Add, null, Modifier.size(18.dp))
          Text(
            text = stringResource(R.string.filter_preset_save_current),
            modifier = Modifier.padding(start = 8.dp),
          )
        }
      }

      if (atPresetLimit) {
        Text(
          text = stringResource(R.string.filter_preset_limit_reached, CustomFilterPreset.MAX_PRESETS),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (customPresets.isEmpty()) {
        Text(
          text = stringResource(R.string.filter_preset_custom_empty),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          customPresets.forEach { preset ->
            val menuExpanded = presetMenuOwner == preset.name
            InputChip(
              selected = activeCustomPreset?.name == preset.name,
              enabled = presetsEnabled,
              onClick = {
                applyFilterValues(
                  decoderPreferences,
                  preset.brightness,
                  preset.saturation,
                  preset.contrast,
                  preset.gamma,
                  preset.hue,
                  preset.sharpness,
                )
              },
              label = { Text(preset.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
              trailingIcon = {
                Box {
                  IconButton(
                    onClick = { presetMenuOwner = if (menuExpanded) null else preset.name },
                    modifier = Modifier.size(24.dp),
                  ) {
                    Icon(
                      Icons.RoundedFilled.MoreVert,
                      stringResource(R.string.filter_preset_menu_description, preset.name),
                      Modifier.size(16.dp),
                    )
                  }
                  DropdownMenu(expanded = menuExpanded, onDismissRequest = { presetMenuOwner = null }) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.rename)) },
                      index = 0,
                      itemCount = 2,
                      leadingIcon = { Icon(Icons.RoundedFilled.Edit, null) },
                      onClick = {
                        presetMenuOwner = null
                        presetBeingRenamed = preset
                        isNamingPreset = true
                      },
                    )
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                      index = 1,
                      itemCount = 2,
                      leadingIcon = { Icon(Icons.RoundedFilled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                      onClick = {
                        presetMenuOwner = null
                        presetPendingDeletion = preset
                      },
                    )
                  }
                }
              },
            )
          }
        }
      }
    }
  }

  if (isNamingPreset) {
    FilterPresetNameDialog(
      title =
        stringResource(
          if (presetBeingRenamed == null) R.string.filter_preset_save_title else R.string.filter_preset_rename_title,
        ),
      initialName = presetBeingRenamed?.name.orEmpty(),
      onConfirm = ::commitName,
      onDismiss = {
        isNamingPreset = false
        presetBeingRenamed = null
      },
    )
  }

  presetPendingDeletion?.let { preset ->
    ConfirmDialog(
      title = stringResource(R.string.filter_preset_delete_title),
      subtitle = stringResource(R.string.filter_preset_delete_message, preset.name),
      onConfirm = {
        decoderPreferences.customFilterPresets.set(customPresets.filterNot { it.name == preset.name })
        presetPendingDeletion = null
      },
      onCancel = { presetPendingDeletion = null },
    )
  }
}

/** [onConfirm] returns an error string resource to show, or null when the name was accepted. */
@Composable
private fun FilterPresetNameDialog(
  title: String,
  initialName: String,
  onConfirm: (String) -> Int?,
  onDismiss: () -> Unit,
) {
  var name by remember { mutableStateOf(initialName) }
  var errorRes by remember { mutableStateOf<Int?>(null) }
  val submit = { errorRes = onConfirm(name) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      OutlinedTextField(
        value = name,
        onValueChange = {
          name = it.take(CustomFilterPreset.MAX_NAME_LENGTH)
          errorRes = null
        },
        singleLine = true,
        isError = errorRes != null,
        supportingText = {
          // The extra argument fills the limit message and is ignored by the others.
          errorRes?.let { res -> Text(stringResource(res, CustomFilterPreset.MAX_PRESETS)) }
        },
        label = { Text(stringResource(R.string.filter_preset_name_label)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      TextButton(onClick = submit, shape = MaterialTheme.shapes.extraLarge) {
        Text(stringResource(R.string.ui_save))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, shape = MaterialTheme.shapes.extraLarge) {
        Text(stringResource(R.string.generic_cancel))
      }
    },
    shape = MaterialTheme.shapes.extraLarge,
  )
}
