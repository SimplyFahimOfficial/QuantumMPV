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
import android.graphics.Bitmap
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
  /** The service's own artwork; [MediaWidget.publish] keeps a small copy, so the service may recycle this one. */
  val artwork: Bitmap? = null,
  /** Opens the player on the current item; the app is opened instead when null. */
  val open: PendingIntent? = null,
  /** Previous and next exist in the queue (Repeat All wraps), as in the music player (mpvRx 92d004d9). */
  val hasPrevious: Boolean = true,
  val hasNext: Boolean = true,
  val favorite: Boolean = false,
  /** Whether shuffle is on, or null where it does not apply (an audiobook). */
  val shuffle: Boolean? = null,
)

/** At most [ARTWORK_PX] on its longer side and never the caller's bitmap; RemoteViews parcel the whole bitmap. */
internal fun widgetArtwork(source: Bitmap): Bitmap? =
  runCatching {
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
    val scale = minOf(1f, ARTWORK_PX.toFloat() / maxOf(source.width, source.height))
    if (scale == 1f) {
      source.copy(Bitmap.Config.ARGB_8888, false)
    } else {
      Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true)
    }
  }.getOrNull()

private const val ARTWORK_PX = 192

/**
 * A small playback widget: artwork, title, artist, previous / play-pause / next and a favourite heart
 * (mpvRx MediaPlayerWidget, reduced). Previous and next dim at the queue ends.
 * The playback service pushes its state; the widget never polls, so it costs nothing while idle. Buttons reuse the
 * notification's own service actions, and a tap opens the player. With nothing playing a tap opens the app. The
 * artwork is a 192 px copy made once per new cover. From Android 12, a widget resized to 360 dp or wider also shows
 * shuffle (mpvRx pill widget); the 4x1 default has no room for it. shortcut: no seek bar; add one if users ask.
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

  // The service bitmap [last]'s artwork was made from, so an unchanged cover is not copied again.
  private var lastSource: Bitmap? = null

  /** Called by the playback service on every state change; does nothing when the state is unchanged or no widget exists. */
  fun publish(
    context: Context,
    state: MediaWidgetState?,
  ) {
    val source = state?.artwork
    val artwork = if (source != null && source === lastSource) last?.artwork else source?.let(::widgetArtwork)
    lastSource = source
    val stored = state?.copy(artwork = artwork)
    if (stored == last) return
    last = stored
    val manager = AppWidgetManager.getInstance(context) ?: return
    val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, MediaWidgetProvider::class.java)) }.getOrNull()
    if (ids == null || ids.isEmpty()) return
    render(context, manager, ids, stored)
  }

  fun render(
    context: Context,
    manager: AppWidgetManager,
    ids: IntArray,
    state: MediaWidgetState?,
  ) {
    val views =
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        // The launcher picks the layout for the widget's current size; no resize callback is needed.
        RemoteViews(mapOf(android.util.SizeF(0f, 0f) to views(context, state, wide = false), android.util.SizeF(WIDE_DP, 0f) to views(context, state, wide = true)))
      } else {
        views(context, state, wide = false)
      }
    runCatching { manager.updateAppWidget(ids, views) }
  }

  private const val WIDE_DP = 360f

  private fun views(
    context: Context,
    state: MediaWidgetState?,
    wide: Boolean,
  ): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_media)
    val openApp =
      PendingIntent.getActivity(
        context,
        2001,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    views.setOnClickPendingIntent(R.id.widget_root, state?.open ?: openApp)
    val artwork = state?.artwork?.takeUnless { it.isRecycled }
    if (artwork != null) views.setImageViewBitmap(R.id.widget_artwork, artwork)
    views.setViewVisibility(R.id.widget_artwork, if (artwork != null) android.view.View.VISIBLE else android.view.View.GONE)
    // RemoteViews have no AppCompat tint; ImageView's color filter is remotable.
    listOf(R.id.widget_previous, R.id.widget_play_pause, R.id.widget_next, R.id.widget_favorite, R.id.widget_shuffle).forEach {
      views.setInt(it, "setColorFilter", WHITE)
    }
    val shuffle = state?.shuffle?.takeIf { wide }
    views.setViewVisibility(R.id.widget_shuffle, if (shuffle != null) android.view.View.VISIBLE else android.view.View.GONE)
    if (shuffle != null) {
      views.setImageViewResource(R.id.widget_shuffle, if (shuffle) Icons.Platform.ShuffleOn else Icons.Platform.Shuffle)
      // Off reads as a dimmer icon, the way the music player tints it.
      views.setInt(R.id.widget_shuffle, "setImageAlpha", if (shuffle) 255 else 179)
      views.setContentDescription(R.id.widget_shuffle, context.getString(if (shuffle) R.string.widget_shuffle_on else R.string.widget_shuffle_off))
      views.setOnClickPendingIntent(R.id.widget_shuffle, transport(context, MediaPlaybackService.ACTION_WIDGET_SHUFFLE, 2006))
    }
    views.setTextViewText(R.id.widget_title, state?.title?.ifBlank { null } ?: context.getString(R.string.widget_nothing_playing))
    views.setTextViewText(R.id.widget_subtitle, state?.subtitle.orEmpty())
    views.setImageViewResource(R.id.widget_play_pause, if (state?.paused != false) Icons.Platform.Play else Icons.Platform.Pause)
    views.setContentDescription(
      R.id.widget_play_pause,
      context.getString(if (state?.paused != false) R.string.widget_play else R.string.widget_pause),
    )
    views.setImageViewResource(R.id.widget_favorite, if (state?.favorite == true) Icons.Platform.Favorite else Icons.Platform.FavoriteBorder)
    views.setContentDescription(
      R.id.widget_favorite,
      context.getString(if (state?.favorite == true) R.string.notification_saved_to_favorites else R.string.notification_add_to_favorites),
    )
    if (state == null) {
      listOf(R.id.widget_previous, R.id.widget_play_pause, R.id.widget_next).forEach { views.setOnClickPendingIntent(it, openApp) }
      // Launchers reapply an update onto the existing views, so the last queue end's dimming must be undone.
      listOf(R.id.widget_previous, R.id.widget_next).forEach {
        views.setInt(it, "setImageAlpha", 255)
        views.setBoolean(it, "setEnabled", true)
      }
      views.setViewVisibility(R.id.widget_favorite, android.view.View.GONE)
    } else {
      views.setViewVisibility(R.id.widget_favorite, android.view.View.VISIBLE)
      views.setOnClickPendingIntent(R.id.widget_play_pause, transport(context, MediaPlaybackService.ACTION_NOTIFICATION_PLAY_PAUSE, 2003))
      views.setOnClickPendingIntent(R.id.widget_favorite, transport(context, MediaPlaybackService.ACTION_NOTIFICATION_FAVORITE, 2005))
      listOf(
        Triple(R.id.widget_previous, state.hasPrevious, transport(context, MediaPlaybackService.ACTION_NOTIFICATION_PREVIOUS, 2002)),
        Triple(R.id.widget_next, state.hasNext, transport(context, MediaPlaybackService.ACTION_NOTIFICATION_NEXT, 2004)),
      ).forEach { (id, available, action) ->
        // An unavailable control is dimmed (38%, Material's disabled level) and does nothing.
        views.setInt(id, "setImageAlpha", if (available) 255 else 97)
        views.setBoolean(id, "setEnabled", available)
        views.setOnClickPendingIntent(id, action.takeIf { available })
      }
    }
    return views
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
