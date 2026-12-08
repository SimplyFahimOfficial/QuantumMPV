/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.cast

import com.google.android.gms.cast.MediaStatus

data class CastSessionState(
  val isConnected: Boolean = false,
  /** Cast is starting a session, or resuming one after Android recreated the app. */
  val isConnecting: Boolean = false,
  val deviceName: String? = null,
  val isPlaying: Boolean = false,
  val isPaused: Boolean = false,
  val isBuffering: Boolean = false,
  val currentPosition: Long = 0L,
  val duration: Long = 0L,
  val volume: Double = 1.0,
  val isMuted: Boolean = false,
  val playbackSpeed: Float = 1.0f,
  val title: String = "",
)

/**
 * Applies one reading of the receiver. Unknown values (negative position, zero duration or rate, no media) keep
 * the previous ones, so the remote does not flicker to 0 between status updates.
 */
internal fun CastSessionState.withReceiverStatus(
  deviceName: String?,
  playerState: Int,
  positionMs: Long,
  durationMs: Long?,
  hasMedia: Boolean,
  mediaTitle: String?,
  playbackRate: Double?,
  volume: Double,
  isMuted: Boolean,
): CastSessionState =
  copy(
    isConnected = true,
    isConnecting = false,
    deviceName = deviceName ?: this.deviceName,
    isPlaying = playerState == MediaStatus.PLAYER_STATE_PLAYING,
    isPaused = playerState == MediaStatus.PLAYER_STATE_PAUSED,
    isBuffering = playerState == MediaStatus.PLAYER_STATE_BUFFERING || playerState == MediaStatus.PLAYER_STATE_LOADING,
    currentPosition = if (positionMs >= 0L) positionMs else currentPosition,
    duration = durationMs?.takeIf { it > 0L } ?: duration,
    title = if (hasMedia) mediaTitle.orEmpty() else title,
    playbackSpeed = playbackRate?.takeIf { it > 0.0 }?.toFloat() ?: playbackSpeed,
    volume = volume,
    isMuted = isMuted,
  )

/** A callback for a session other than the one being tracked comes from an older session and must be ignored. */
internal fun <T : Any> isStaleSession(
  tracked: T?,
  incoming: T,
): Boolean = tracked != null && tracked !== incoming
