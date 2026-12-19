/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.controls.components.sheets

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.quantummpv.app.R
import com.quantummpv.app.presentation.components.PlayerSheet
import com.quantummpv.app.ui.icons.AppIcon
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.player.controls.components.tvFocusHighlight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val musicAttributes =
  AudioAttributes
    .Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
    .build()

/**
 * Where the sound goes and how loud (mpvRx c58c6dfa): the current media route, Android's own output
 * picker (Android 14+) or its Bluetooth/sound settings, and the media volume. The app never routes audio
 * itself, so no permission is needed; Android picks the device.
 */
@Composable
internal fun AudioOutputSheet(onDismissRequest: () -> Unit) {
  val context = LocalContext.current
  val activityContext = LocalActivity.current ?: context
  val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  var routes by remember { mutableStateOf(emptyList<OutputDevice>()) }
  var volume by remember { mutableStateOf<MediaVolume?>(null) }
  var volumeWriteVersion by remember { mutableIntStateOf(0) }
  var pickerFailed by remember { mutableStateOf(false) }
  var volumeFailed by remember { mutableStateOf(false) }

  // Routes and volume change outside the app (a headset, the volume keys), so they are re-read while shown.
  LaunchedEffect(audioManager, lifecycle) {
    if (audioManager == null) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      while (true) {
        val version = volumeWriteVersion
        val (currentRoutes, currentVolume) = withContext(Dispatchers.IO) { audioManager.currentRoutes() to audioManager.mediaVolume() }
        routes = currentRoutes
        // A read that started before the last slider move must not pull the thumb back.
        if (version == volumeWriteVersion) volume = currentVolume
        delay(500L)
      }
    }
  }

  PlayerSheet(onDismissRequest = onDismissRequest, title = stringResource(R.string.pref_audio_output_title)) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val shape = MaterialTheme.shapes.large
      val rowColor = MaterialTheme.colorScheme.surfaceContainerHigh
      if (routes.isEmpty()) {
        Surface(shape = shape, color = rowColor) {
          OutputRow(stringResource(R.string.audio_output_system_managed), Icons.RoundedFilled.MediaOutput)
        }
      }
      routes.forEach { device ->
        Surface(shape = shape, color = MaterialTheme.colorScheme.secondaryContainer) {
          OutputRow(
            title =
              if (device.isSpeaker) {
                stringResource(R.string.audio_output_device_speakers)
              } else {
                device.name.ifBlank { stringResource(R.string.audio_output_system_managed) }
              },
            icon = device.icon,
            subtitle = stringResource(R.string.audio_output_current_device),
            selected = true,
          )
        }
      }
      Surface(
        onClick = { pickerFailed = !openAndroidOutputPicker(activityContext) },
        shape = shape,
        color = rowColor,
        modifier = Modifier.tvFocusHighlight(shape),
      ) {
        OutputRow(
          title = stringResource(R.string.audio_output_change_device),
          icon = Icons.RoundedFilled.MediaOutput,
          subtitle =
            stringResource(
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                R.string.audio_output_android_picker
              } else {
                R.string.audio_output_android_settings
              },
            ),
        )
      }
      if (pickerFailed) Text(stringResource(R.string.audio_output_picker_unavailable), color = MaterialTheme.colorScheme.error)

      val current = volume
      Surface(shape = shape, color = rowColor) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val label = stringResource(R.string.compressor_volume)
          Icon(
            if (current?.fraction == 0f) Icons.RoundedFilled.VolumeOff else Icons.RoundedFilled.VolumeUp,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Slider(
            value = current?.fraction ?: 0f,
            enabled = current?.adjustable == true && !volumeFailed && audioManager != null,
            onValueChange = { fraction ->
              if (current != null && audioManager != null) {
                val target = current.levelAt(fraction)
                if (target != current.level) {
                  try {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                    volumeWriteVersion++
                    volume = current.copy(level = target)
                  } catch (_: SecurityException) {
                    volumeFailed = true
                  }
                }
              }
            },
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
          )
        }
      }
      when {
        volumeFailed -> Text(stringResource(R.string.audio_output_volume_unavailable), color = MaterialTheme.colorScheme.error)
        current?.adjustable == false ->
          Text(stringResource(R.string.audio_output_volume_fixed), style = MaterialTheme.typography.bodySmall)
      }
    }
  }
}

@Composable
private fun OutputRow(
  title: String,
  icon: AppIcon,
  subtitle: String? = null,
  selected: Boolean = false,
) {
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
      Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
      }
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
      subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (selected) Icon(Icons.RoundedFilled.Check, contentDescription = null, modifier = Modifier.size(20.dp))
  }
}

internal data class OutputDevice(
  val type: Int,
  val name: String,
) {
  val isSpeaker: Boolean
    get() = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE

  val icon: AppIcon
    get() =
      when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        -> Icons.RoundedFilled.Headset
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_USB_HEADSET,
        -> Icons.RoundedFilled.Usb
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC,
        -> Icons.RoundedFilled.Tv
        else -> Icons.RoundedFilled.VolumeUp
      }
}

internal data class MediaVolume(
  val level: Int,
  val min: Int,
  val max: Int,
  val fixed: Boolean,
) {
  private val range: Int get() = max - min
  val adjustable: Boolean get() = !fixed && range > 0
  val fraction: Float get() = if (range > 0) ((level - min).toFloat() / range).coerceIn(0f, 1f) else 0f

  fun levelAt(fraction: Float): Int = min + (fraction.coerceIn(0f, 1f) * range).roundToInt()
}

/** The media route Android reports (API 33+); empty when it does not say, which the sheet shows as "Managed by Android". */
private fun AudioManager.currentRoutes(): List<OutputDevice> =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    runCatching {
      getAudioDevicesForAttributes(musicAttributes).distinctBy { it.id }.map { OutputDevice(it.type, it.productName.toString().trim()) }
    }.getOrDefault(emptyList())
  } else {
    emptyList()
  }

private fun AudioManager.mediaVolume(): MediaVolume =
  MediaVolume(
    level = getStreamVolume(AudioManager.STREAM_MUSIC),
    min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0,
    max = getStreamMaxVolume(AudioManager.STREAM_MUSIC),
    fixed = isVolumeFixed,
  )

private fun openAndroidOutputPicker(context: Context): Boolean {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
    val shown = runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }.getOrDefault(false)
    if (shown) return true
  }
  return listOf(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SOUND_SETTINGS).any { action ->
    try {
      context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      true
    } catch (_: ActivityNotFoundException) {
      false
    } catch (_: SecurityException) {
      false
    }
  }
}
