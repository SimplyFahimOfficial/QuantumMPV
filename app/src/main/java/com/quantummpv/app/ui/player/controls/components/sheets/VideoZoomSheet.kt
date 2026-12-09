/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.controls.components.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.preferences.PlayerPreferences
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.presentation.components.PlayerSheet
import com.quantummpv.app.presentation.components.SliderItem
import com.quantummpv.app.ui.components.IconSwitch
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.player.PlaybackSession
import com.quantummpv.app.ui.player.controls.components.tvFocusHighlight
import com.quantummpv.app.ui.theme.spacing
import org.koin.compose.koinInject

@Composable
fun VideoZoomSheet(
  videoZoom: Float,
  onSetVideoZoom: (Float) -> Unit,
  onResetVideoPan: () -> Unit,
  onDismissRequest: () -> Unit,
  zoomControlEnabled: Boolean = true,
  panControlEnabled: Boolean = true,
  modifier: Modifier = Modifier,
) {
  val playerPreferences = koinInject<PlayerPreferences>()
  val defaultZoom by playerPreferences.defaultVideoZoom.collectAsState()
  val panAndZoomEnabled by playerPreferences.panAndZoomEnabled.collectAsState()
  var zoom by remember { mutableFloatStateOf(videoZoom) }

  val currentOnSetVideoZoom by rememberUpdatedState(onSetVideoZoom)

  LaunchedEffect(Unit) {
    val mpvZoom = PlaybackSession.getPropertyDouble("video-zoom")?.toFloat() ?: videoZoom
    zoom = mpvZoom
  }

  LaunchedEffect(zoom) {
    if (zoomControlEnabled) currentOnSetVideoZoom(zoom)
  }

  PlayerSheet(onDismissRequest = onDismissRequest, title = stringResource(R.string.btn_label_zoom)) {
    ZoomVideoSheet(
      zoom = zoom,
      defaultZoom = defaultZoom,
      panAndZoomEnabled = panAndZoomEnabled,
      onZoomChange = { newZoom -> zoom = newZoom },
      onSetAsDefault = {
        if (zoomControlEnabled) playerPreferences.defaultVideoZoom.set(zoom)
      },
      onReset = {
        if (zoomControlEnabled) {
          zoom = 0f
          playerPreferences.defaultVideoZoom.set(0f)
        }
        if (panControlEnabled) onResetVideoPan()
      },
      onPanAndZoomToggle = { enabled ->
        playerPreferences.panAndZoomEnabled.set(enabled)
        if (!enabled) {
          onResetVideoPan()
        }
      },
      zoomControlEnabled = zoomControlEnabled,
      panControlEnabled = panControlEnabled,
      modifier = modifier,
    )
  }
}

@Composable
private fun ZoomVideoSheet(
  zoom: Float,
  defaultZoom: Float,
  panAndZoomEnabled: Boolean,
  onZoomChange: (Float) -> Unit,
  onSetAsDefault: () -> Unit,
  onReset: () -> Unit,
  onPanAndZoomToggle: (Boolean) -> Unit,
  zoomControlEnabled: Boolean,
  panControlEnabled: Boolean,
  modifier: Modifier = Modifier,
) {
  val isDefault = zoom == defaultZoom
  val isZero = zoom == 0f

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Large readout, as in the speed sheet (mpvRx 979187fb).
    Text(
      text = "%.2fx".format(zoom),
      modifier = Modifier.fillMaxWidth(),
      style = MaterialTheme.typography.headlineMedium,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
    )

    // Zoom slider with +/- buttons
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = MaterialTheme.spacing.medium),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
    ) {
      FilledTonalIconButton(
        onClick = {
          val newZoom = (zoom - 0.01f).coerceAtLeast(-1f)
          onZoomChange(newZoom)
        },
        enabled = zoomControlEnabled,
        modifier = Modifier.size(36.dp),
      ) {
        Icon(
          Icons.RoundedFilled.Remove,
          contentDescription =
            androidx.compose.ui.res
              .stringResource(com.quantummpv.app.R.string.ui_decrease_zoom),
          modifier = Modifier.size(18.dp),
        )
      }

      SliderItem(
        label = stringResource(id = R.string.player_sheets_zoom_slider_label),
        value = zoom,
        valueText = "",
        onChange = onZoomChange,
        max = 3f,
        min = -1f,
        enabled = zoomControlEnabled,
        modifier = Modifier.weight(1f),
      )

      FilledTonalIconButton(
        onClick = {
          val newZoom = (zoom + 0.01f).coerceAtMost(3f)
          onZoomChange(newZoom)
        },
        enabled = zoomControlEnabled,
        modifier = Modifier.size(36.dp),
      ) {
        Icon(
          Icons.RoundedFilled.Add,
          contentDescription =
            androidx.compose.ui.res
              .stringResource(com.quantummpv.app.R.string.ui_increase_zoom),
          modifier = Modifier.size(18.dp),
        )
      }
    }

    HorizontalDivider(
      modifier = Modifier.padding(horizontal = MaterialTheme.spacing.medium),
      color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
    )

    // Pan & Zoom toggle + action buttons
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = MaterialTheme.spacing.medium),
      verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
    ) {
      // Pan & Zoom: the whole row is one switch target with the switch trailing (mpvRx 979187fb).
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .toggleable(
              value = panAndZoomEnabled,
              enabled = panControlEnabled,
              role = Role.Switch,
              onValueChange = onPanAndZoomToggle,
            ).tvFocusHighlight(MaterialTheme.shapes.medium, enabled = panControlEnabled)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          modifier = Modifier.weight(1f),
          text =
            androidx.compose.ui.res
              .stringResource(com.quantummpv.app.R.string.ui_pan_zoom),
          style = MaterialTheme.typography.bodyMedium,
          color =
            if (!panControlEnabled) {
              MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            } else if (panAndZoomEnabled) {
              MaterialTheme.colorScheme.primary
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        IconSwitch(
          checked = panAndZoomEnabled,
          onCheckedChange = null,
          modifier = Modifier.scale(0.8f),
          enabled = panControlEnabled,
        )
      }

      // Action buttons
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = onSetAsDefault,
          enabled = zoomControlEnabled && !isDefault,
          modifier = Modifier.weight(1f),
        ) {
          Text(stringResource(R.string.set_as_default), style = MaterialTheme.typography.labelMedium)
        }

        Button(
          onClick = onReset,
          enabled = (zoomControlEnabled && !isZero) || panControlEnabled,
          modifier = Modifier.weight(1f),
        ) {
          Text(stringResource(R.string.generic_reset), style = MaterialTheme.typography.labelMedium)
        }
      }
    }
  }
}
