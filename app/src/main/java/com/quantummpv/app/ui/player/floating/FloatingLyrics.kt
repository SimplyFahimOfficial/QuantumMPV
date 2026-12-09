/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.floating

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.quantummpv.app.domain.lyrics.Lyrics
import com.quantummpv.app.repository.lyrics.LyricsRepository
import com.quantummpv.app.ui.player.PlaybackPhase
import com.quantummpv.app.ui.player.PlaybackSession
import com.quantummpv.app.utils.media.LyricsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The line to show at [positionMs], or null in an instrumental gap, before the first line or without timed lyrics. */
internal fun floatingLine(
  lyrics: Lyrics?,
  positionMs: Long,
  offsetMs: Int = 0,
): String? {
  val synced = lyrics?.synced?.takeIf { it.isNotEmpty() } ?: return null
  val index = LyricsUtils.getActiveLineIndex(synced, positionMs, offsetMs)
  return synced.getOrNull(index)?.line?.trim()?.takeIf { it.isNotEmpty() }
}

/** The window opacity Android 12+ still lets touches through: the system's limit, 0.8 when it is unknown. */
internal fun overlayAlpha(maximumObscuringOpacity: Float?): Float =
  (maximumObscuringOpacity ?: DEFAULT_MAX_OBSCURING_OPACITY).coerceIn(0f, DEFAULT_MAX_OBSCURING_OPACITY)

private const val DEFAULT_MAX_OBSCURING_OPACITY = 0.8f

/**
 * The lyrics sync correction the user set in the player, for the playback generation (one load of one file) it was
 * set in. Process-wide, so the overlay in the playback service follows it after the player screen is gone. A new
 * load, even of the same file, starts at zero, as the player's own lyrics do.
 */
internal object LyricsSyncOffset {
  private data class Entry(
    val generation: Long,
    val offsetMs: Int,
  )

  @Volatile private var current: Entry? = null

  fun set(
    generation: Long,
    offsetMs: Int,
  ) {
    current = Entry(generation, offsetMs)
  }

  fun forGeneration(generation: Long): Int = current?.takeIf { it.generation == generation }?.offsetMs ?: 0
}

internal fun withinPlaybackGap(
  gapStartMs: Long,
  nowMs: Long,
): Boolean = nowMs - gapStartMs < PLAYBACK_GAP_MS

private const val PLAYBACK_GAP_MS = 2_000L

/**
 * Any of the app's screens is visible (the library and settings too, not only the player), including the unfocused
 * side of split screen, a freeform window and PiP: those count as started activities. The importance check also covers
 * the instant between a rotating activity's stop and its new start.
 */
internal fun appIsVisible(): Boolean =
  anyActivityVisible(
    com.quantummpv.app.App.startedActivityCount,
    android.app.ActivityManager.RunningAppProcessInfo().also(android.app.ActivityManager::getMyMemoryState).importance,
  )

internal fun anyActivityVisible(
  startedActivities: Int,
  importance: Int,
): Boolean = startedActivities > 0 || isForegroundImportance(importance)

// A foreground service alone is IMPORTANCE_FOREGROUND_SERVICE (125); a resumed activity is IMPORTANCE_FOREGROUND (100).
internal fun isForegroundImportance(importance: Int): Boolean = importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

/** Hot enough that a lyrics overlay is not worth a wakeup: the device is already throttling. */
internal fun isThermallyConstrained(status: Int): Boolean = status >= PowerManager.THERMAL_STATUS_MODERATE

/**
 * One line of the current lyrics over other apps while music plays in the background (mpvRx 888486a3, reduced to
 * the essentials). Opt-in, and it needs Android's "Display over other apps" grant, which the user gives in system
 * settings. The window cannot be touched or focused, so it can never intercept a tap or read input. It is shown only
 * while the screen is on, music is playing, the app is not in the foreground and the device is not heating up; the
 * loop below sleeps otherwise. shortcut: not draggable and no controls, add them if users ask to move or tap it.
 */
internal class FloatingLyrics(
  private val context: Context,
  private val lyricsRepository: LyricsRepository,
  private val appInForeground: () -> Boolean,
  private val isAudio: () -> Boolean,
) {
  private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
  private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
  private var view: TextView? = null

  suspend fun run() {
    try {
      coroutineScope {
        var key: String? = null
        var lyrics: Lyrics? = null
        var lyricsFor: String? = null
        var load: Job? = null
        var gapStartMs: Long? = null
        while (true) {
          val item = PlaybackSession.state.value.currentItem
          val phase = PlaybackSession.state.value.phase
          val shown =
            item != null && item.audiobook == null && isAudio() && !appInForeground() && power.isInteractive &&
              Settings.canDrawOverlays(context) &&
              !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isThermallyConstrained(power.currentThermalStatus))
          val active = shown && phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) && PlaybackSession.getPropertyBoolean("pause") == false
          // A finished song passes through IDLE and LOADING before the next; keep the pill meanwhile (mpvRx 5aec120d).
          val now = SystemClock.elapsedRealtime()
          gapStartMs = if (shown && view != null && phase in setOf(PlaybackPhase.IDLE, PlaybackPhase.LOADING)) gapStartMs ?: now else null
          if (!active && gapStartMs != null && withinPlaybackGap(gapStartMs, now)) {
            delay(TICK_MS)
            continue
          }
          if (!active || item == null) {
            // Lyrics are edited in the app, while this is inactive; reloading on return (a repository cache hit
            // unless edited) brings saved edits to the overlay.
            key = null
            hide()
            delay(IDLE_MS)
            continue
          }
          if (key != item.stableId) {
            // The same song keeps its lines until the reload answers; another song starts blank.
            if (lyricsFor != item.stableId) lyrics = null
            key = item.stableId
            load?.cancel()
            val path = PlaybackSession.getPropertyString("path") ?: item.originalUri
            val title = PlaybackSession.getPropertyString("metadata/by-key/Title") ?: PlaybackSession.getPropertyString("media-title")
            val artist = PlaybackSession.getPropertyString("metadata/by-key/Artist")
            val seconds = PlaybackSession.getPropertyDouble("duration")?.toInt() ?: 0
            val editKey = path?.takeUnless { it.startsWith("fd://") || it.startsWith("memory://") } ?: item.originalUri?.takeIf { it.isNotBlank() } ?: path.orEmpty()
            val loadingFor = key
            load =
              launch {
                val result = lyricsRepository.loadLyricsForTrack(path.orEmpty(), title, artist, seconds, editKey = editKey)
                if (key == loadingFor) {
                  lyrics = result.activeLyrics
                  lyricsFor = loadingFor
                }
              }
          }
          val position = ((PlaybackSession.getPropertyDouble("time-pos") ?: 0.0) * 1000).toLong()
          floatingLine(lyrics, position, LyricsSyncOffset.forGeneration(PlaybackSession.state.value.generation))?.let(::show) ?: hide()
          delay(TICK_MS)
        }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } finally {
      hide()
    }
  }

  private fun show(text: String) {
    val existing = view
    if (existing != null) {
      if (existing.text.toString() != text) existing.text = text
      return
    }
    val density = context.resources.displayMetrics.density
    val pill =
      TextView(context).apply {
        this.text = text
        setTextColor(0xFFFFFFFF.toInt())
        textSize = 16f
        maxLines = 2
        gravity = Gravity.CENTER
        setPadding((16 * density).toInt(), (8 * density).toInt(), (16 * density).toInt(), (8 * density).toInt())
        background = GradientDrawable().apply { setColor(0xF0202020.toInt()); cornerRadius = 20 * density }
        // Decoration for sighted users; the lyrics are in the app for screen readers.
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
      }
    val params =
      WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = (96 * density).toInt()
        // Android 12+ blocks touches under another app's overlay unless the window is at most this opaque, even with
        // FLAG_NOT_TOUCHABLE; staying within the system's limit keeps every tap reaching the app below.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          alpha = overlayAlpha(context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch)
        }
        // Keep clear of the screen edges so a long line wraps instead of running off.
        width = (context.resources.displayMetrics.widthPixels * 0.9f).toInt()
      }
    runCatching { windowManager.addView(pill, params) }.onSuccess { view = pill }
  }

  private fun hide() {
    view?.let { runCatching { windowManager.removeView(it) } }
    view = null
  }

  private companion object {
    const val TICK_MS = 300L
    const val IDLE_MS = 1_500L
  }
}
