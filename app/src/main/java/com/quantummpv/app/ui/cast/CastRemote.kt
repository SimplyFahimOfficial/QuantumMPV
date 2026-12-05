/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.cast

import android.content.Context
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.CastState
import com.google.android.gms.cast.framework.CastStateListener
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The running Cast session, for the whole process. The remote controller and the player's Cast button read and
 * control the receiver through this, so neither depends on the player screen that started the cast: that screen can
 * be closed, or Android can recreate QuantumMPV, while the TV keeps playing. All Cast SDK calls happen on the main
 * thread, as the SDK requires.
 */
object CastRemote {
  private const val TAG = "CastRemote"
  private const val POSITION_POLL_MS = 1_000L
  private const val VOLUME_DEBOUNCE_MS = 300L

  private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
  private val _state = MutableStateFlow(CastSessionState())
  val state: StateFlow<CastSessionState> = _state.asStateFlow()

  // Kept apart from [_state], whose subscriber count says whether anyone needs the moving position.
  private val connected = MutableStateFlow(false)

  /** Connection only; observing this does not keep the receiver position polling. */
  val isConnected: StateFlow<Boolean> = connected.asStateFlow()

  private val connecting = MutableStateFlow(false)

  /** Like [isConnected], for a session that is still starting or resuming. */
  val isConnecting: StateFlow<Boolean> = connecting.asStateFlow()

  private fun setConnecting(value: Boolean) {
    connecting.value = value
    _state.update { it.copy(isConnecting = value) }
  }

  private var attached = false
  private var castContext: CastContext? = null
  private var castSession: CastSession? = null
  private var remoteMediaClient: RemoteMediaClient? = null
  private var volumeJob: Job? = null

  private val statusCallback =
    object : RemoteMediaClient.Callback() {
      override fun onStatusUpdated() = refresh()

      override fun onMetadataUpdated() = refresh()
    }

  private val castStateListener =
    CastStateListener { castState ->
      if (castSession == null) setConnecting(castState == CastState.CONNECTING)
    }

  private val sessionListener =
    object : SessionManagerListener<CastSession> {
      override fun onSessionStarting(session: CastSession) = markConnecting()

      override fun onSessionStarted(
        session: CastSession,
        sessionId: String,
      ) = adopt(session)

      override fun onSessionStartFailed(
        session: CastSession,
        error: Int,
      ) = end(session)

      override fun onSessionResuming(
        session: CastSession,
        sessionId: String,
      ) = markConnecting()

      override fun onSessionResumed(
        session: CastSession,
        wasSuspended: Boolean,
      ) = adopt(session)

      override fun onSessionResumeFailed(
        session: CastSession,
        error: Int,
      ) = end(session)

      override fun onSessionSuspended(
        session: CastSession,
        reason: Int,
      ) = Unit

      override fun onSessionEnding(session: CastSession) = Unit

      override fun onSessionEnded(
        session: CastSession,
        error: Int,
      ) = end(session)
    }

  init {
    scope.launch {
      combine(connected, _state.subscriptionCount) { isConnected, subscribers -> isConnected && subscribers > 0 }
        .distinctUntilChanged()
        .collectLatest { polling ->
          if (!polling) return@collectLatest
          while (true) {
            refresh()
            delay(POSITION_POLL_MS)
          }
        }
    }
  }

  /** Connects to the Cast framework once per process. The framework resumes a session that is still running. */
  @MainThread
  fun attach(context: Context) {
    if (attached) return
    attached = true
    setConnecting(true)
    val appContext = context.applicationContext
    try {
      CastContext
        .getSharedInstance(appContext, ContextCompat.getMainExecutor(appContext))
        .addOnSuccessListener { cast ->
          castContext = cast
          cast.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
          cast.addCastStateListener(castStateListener)
          val session = cast.sessionManager.currentCastSession
          if (session?.isConnected == true) {
            adopt(session)
          } else {
            setConnecting(cast.castState == CastState.CONNECTING)
          }
        }.addOnFailureListener { error ->
          Log.w(TAG, "Google Cast is unavailable", error)
          detach()
        }
    } catch (error: RuntimeException) {
      Log.w(TAG, "Google Cast initialization failed", error)
      detach()
    }
  }

  fun play() {
    remoteMediaClient?.play()?.setResultCallback { result ->
      if (!result.status.isSuccess) Log.w(TAG, "Cast play failed: ${result.status.statusCode}")
    }
  }

  fun pause() {
    remoteMediaClient?.pause()?.setResultCallback { result ->
      if (!result.status.isSuccess) Log.w(TAG, "Cast pause failed: ${result.status.statusCode}")
    }
  }

  fun seekTo(positionMs: Long) {
    val target = positionMs.coerceAtLeast(0L)
    remoteMediaClient?.seek(MediaSeekOptions.Builder().setPosition(target).build()) ?: return
    // Keeps the seek bar at the target instead of the old position until the receiver reports back.
    _state.update { it.copy(currentPosition = target) }
  }

  fun setVolume(volume: Double) {
    val target = volume.coerceIn(0.0, 1.0)
    volumeJob?.cancel()
    volumeJob =
      scope.launch {
        delay(VOLUME_DEBOUNCE_MS)
        try {
          castSession?.volume = target
          _state.update { it.copy(volume = target) }
        } catch (error: Exception) {
          Log.w(TAG, "Failed to set the Cast volume", error)
        }
      }
  }

  fun setPlaybackSpeed(speed: Float) {
    remoteMediaClient?.setPlaybackRate(speed.toDouble()) ?: return
    _state.update { it.copy(playbackSpeed = speed) }
  }

  fun disconnect() {
    try {
      castContext?.sessionManager?.endCurrentSession(true)
    } catch (error: RuntimeException) {
      Log.w(TAG, "Error disconnecting Cast", error)
    }
  }

  private fun detach() {
    attached = false
    setConnecting(false)
  }

  private fun markConnecting() {
    if (castSession == null) setConnecting(true)
  }

  private fun adopt(session: CastSession) {
    castSession = session
    val client = session.remoteMediaClient
    // A resume hands back the same client; registering it again would double every status callback.
    if (client !== remoteMediaClient) {
      remoteMediaClient?.unregisterCallback(statusCallback)
      remoteMediaClient = client?.also { it.registerCallback(statusCallback) }
    }
    connected.value = true
    connecting.value = false
    _state.update {
      it.copy(isConnected = true, isConnecting = false, deviceName = session.castDevice?.friendlyName ?: it.deviceName)
    }
    refresh()
  }

  private fun end(session: CastSession) {
    if (isStaleSession(castSession, session)) return
    // The local file server only feeds the receiver; stop it even when no player is open any more.
    CastMediaServer.stop()
    remoteMediaClient?.unregisterCallback(statusCallback)
    remoteMediaClient = null
    castSession = null
    volumeJob?.cancel()
    connected.value = false
    connecting.value = false
    _state.value = CastSessionState()
  }

  private fun refresh() {
    val session = castSession ?: return
    val client = remoteMediaClient
    try {
      val status = client?.mediaStatus
      val media = status?.mediaInfo ?: client?.mediaInfo
      val reading =
        _state.value.withReceiverStatus(
          deviceName = session.castDevice?.friendlyName,
          playerState = status?.playerState ?: MediaStatus.PLAYER_STATE_UNKNOWN,
          positionMs = client?.approximateStreamPosition ?: -1L,
          durationMs = media?.streamDuration,
          hasMedia = media != null,
          mediaTitle = media?.metadata?.getString(MediaMetadata.KEY_TITLE),
          playbackRate = status?.playbackRate,
          volume = session.volume,
          isMuted = session.isMute,
        )
      _state.value = reading
    } catch (error: RuntimeException) {
      // The session can drop between its callback and this read.
      Log.w(TAG, "Could not read the Cast receiver status", error)
    }
  }
}
