/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.quantummpv.app.MainActivity
import com.quantummpv.app.R
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.player.MediaPlaybackService

/** What the home-screen widget shows; null when nothing plays in the background. */
internal data class MediaWidgetState(
  val title: String,
  val subtitle: String,
  val paused: Boolean,
)

/**
 * A small playback widget: title, artist and previous / play-pause / next (mpvRx MediaPlayerWidget, reduced). The
 * playback service pushes its state; the widget never polls, so it costs nothing while idle. Buttons reuse the
 * notification's own service actions. With nothing playing a tap opens the app. No artwork, to keep the
 * RemoteViews small. shortcut: no artwork or seek bar; add them if users ask.
 */
class MediaWidgetProvider : AppWidgetProvider() {
  override fun onUpdate(
    context: Context,
    manager: AppWidgetManager,
    ids: IntArray,
  ) {
    MediaWidget.render(context, manager, ids, MediaWidget.last)
  }
}

internal object MediaWidget {
  private const val WHITE = 0xFFFFFFFF.toInt()

  @Volatile var last: MediaWidgetState? = null
    private set

  /** Called by the playback service on every state change; does nothing when the state is unchanged or no widget exists. */
  fun publish(
    context: Context,
    state: MediaWidgetState?,
  ) {
    if (state == last) return
    last = state
    val manager = AppWidgetManager.getInstance(context) ?: return
    val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, MediaWidgetProvider::class.java)) }.getOrNull()
    if (ids == null || ids.isEmpty()) return
    render(context, manager, ids, state)
  }

  fun render(
    context: Context,
    manager: AppWidgetManager,
    ids: IntArray,
    state: MediaWidgetState?,
  ) {
    val views = RemoteViews(context.packageName, R.layout.widget_media)
    val openApp =
      PendingIntent.getActivity(
        context,
        2001,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    views.setOnClickPendingIntent(R.id.widget_root, openApp)
    // RemoteViews have no AppCompat tint; ImageView's color filter is remotable.
    listOf(R.id.widget_previous, R.id.widget_play_pause, R.id.widget_next).forEach { views.setInt(it, "setColorFilter", WHITE) }
    views.setTextViewText(R.id.widget_title, state?.title?.ifBlank { null } ?: context.getString(R.string.widget_nothing_playing))
    views.setTextViewText(R.id.widget_subtitle, state?.subtitle.orEmpty())
    views.setImageViewResource(R.id.widget_play_pause, if (state?.paused != false) Icons.Platform.Play else Icons.Platform.Pause)
    views.setContentDescription(
      R.id.widget_play_pause,
      context.getString(if (state?.paused != false) R.string.widget_play else R.string.widget_pause),
    )
    if (state == null) {
      listOf(R.id.widget_previous, R.id.widget_play_pause, R.id.widget_next).forEach { views.setOnClickPendingIntent(it, openApp) }
    } else {
      views.setOnClickPendingIntent(R.id.widget_previous, transport(context, MediaPlaybackService.ACTION_NOTIFICATION_PREVIOUS, 2002))
      views.setOnClickPendingIntent(R.id.widget_play_pause, transport(context, MediaPlaybackService.ACTION_NOTIFICATION_PLAY_PAUSE, 2003))
      views.setOnClickPendingIntent(R.id.widget_next, transport(context, MediaPlaybackService.ACTION_NOTIFICATION_NEXT, 2004))
    }
    runCatching { manager.updateAppWidget(ids, views) }
  }

  // The service only acts on these while a playback session is live; a widget tap is a user action that may start it.
  private fun transport(
    context: Context,
    action: String,
    requestCode: Int,
  ): PendingIntent =
    PendingIntent.getForegroundService(
      context,
      requestCode,
      Intent(context, MediaPlaybackService::class.java).setAction(action),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
