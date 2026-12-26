/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.update

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.domain.update.AppUpdateChannel
import com.quantummpv.app.domain.update.DownloadStatus
import com.quantummpv.app.domain.update.InstallHandoff
import com.quantummpv.app.domain.update.Release
import com.quantummpv.app.domain.update.UpdateDownloadStore
import com.quantummpv.app.domain.update.UpdateInstallPolicy
import com.quantummpv.app.domain.update.UpdateManager
import com.quantummpv.app.domain.update.UpdatePreflightResult
import com.quantummpv.app.domain.update.UpdateScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class UpdateViewModel(
  application: Application,
) : AndroidViewModel(application) {
  private val app: Application = application
  private val updateManager = UpdateManager(app)

  private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
  val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

  private val _downloadProgress = MutableStateFlow<Float>(0f)
  val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()

  private val _isDownloading = MutableStateFlow(false)
  val isDownloading: StateFlow<Boolean> = _isDownloading.asStateFlow()
  private var updateCheckJob: Job? = null

  private val prefs = application.getSharedPreferences("mpvrx_prefs", Context.MODE_PRIVATE)
  private val downloadStore = UpdateDownloadStore.get(app)
  private val _downloadError = MutableStateFlow<String?>(null)
  val downloadError: StateFlow<String?> = _downloadError.asStateFlow()
  private var handledReadyTag: String? = null

  private val _isAutoUpdateEnabled =
    MutableStateFlow(
      if (BuildConfig.ENABLE_UPDATE_FEATURE) prefs.getBoolean("auto_update", false) else false,
    )
  val isAutoUpdateEnabled: StateFlow<Boolean> = _isAutoUpdateEnabled.asStateFlow()

  private val _isAutoInstallEnabled =
    MutableStateFlow(
      if (BuildConfig.ENABLE_UPDATE_FEATURE) UpdateInstallPolicy.isAutoInstallEnabled(app) else false,
    )
  val isAutoInstallEnabled: StateFlow<Boolean> = _isAutoInstallEnabled.asStateFlow()

  private val _updateChannel =
    MutableStateFlow(
      prefs.getString(UPDATE_CHANNEL_KEY, null)?.let(AppUpdateChannel::fromStoredValue)
        ?: if (BuildConfig.IS_PREVIEW_BUILD) AppUpdateChannel.PREVIEW else AppUpdateChannel.STABLE,
    )
  val updateChannel: StateFlow<AppUpdateChannel> = _updateChannel.asStateFlow()

  /** Wall-clock millis of the last finished check (auto or manual, success or failure); 0 = never. */
  private val _lastCheckedAt = MutableStateFlow(prefs.getLong(LAST_CHECKED_AT_KEY, 0L))
  val lastCheckedAt: StateFlow<Long> = _lastCheckedAt.asStateFlow()

  private fun markChecked() {
    val now = System.currentTimeMillis()
    prefs.edit { putLong(LAST_CHECKED_AT_KEY, now) }
    _lastCheckedAt.value = now
  }

  fun setUpdateChannel(channel: AppUpdateChannel) {
    if (!BuildConfig.ENABLE_UPDATE_FEATURE || channel == _updateChannel.value) return

    prefs.edit().putString(UPDATE_CHANNEL_KEY, channel.name).apply()
    _updateChannel.value = channel
    UpdateScheduler.cancelDownload(app)
    updateManager.clearCache()
    _updateState.value = UpdateState.Idle
    UpdateScheduler.syncScheduledChecks(app, _isAutoUpdateEnabled.value, channel)
    checkForUpdate(manual = true)
  }

  fun toggleAutoUpdate(enabled: Boolean) {
    // No-op if update feature is disabled
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return
    }

    prefs.edit().putBoolean("auto_update", enabled).apply()
    _isAutoUpdateEnabled.value = enabled
    UpdateScheduler.syncScheduledChecks(app, enabled, _updateChannel.value)
    if (!enabled && !_isDownloading.value) UpdateScheduler.cancelDownload(app)
    if (enabled) {
      checkForUpdate(manual = false)
    }
  }

  fun toggleAutoInstall(enabled: Boolean) {
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) return
    UpdateInstallPolicy.setAutoInstallEnabled(app, enabled)
    _isAutoInstallEnabled.value = enabled
    if (enabled) {
      (_updateState.value as? UpdateState.ReadyToInstall)?.let { installUpdate(it.release) }
    }
  }

  init {
    viewModelScope.launch {
      downloadStore.state.collect { snapshot ->
        _downloadProgress.value = snapshot.progressPercent / 100f
        _isDownloading.value = snapshot.status == DownloadStatus.DOWNLOADING
        _downloadError.value = if (snapshot.status == DownloadStatus.FAILED) snapshot.error else null
        when (snapshot.status) {
          DownloadStatus.READY -> {
            val pending = downloadStore.pendingRelease()
            if (pending != null && pending.tagName == snapshot.tagName && handledReadyTag != pending.tagName) {
              val current = _updateState.value
              if (current is UpdateState.Loading || current is UpdateState.Available || _isDownloading.value) {
                handledReadyTag = pending.tagName
                _updateState.value = UpdateState.ReadyToInstall(pending)
                // Android blocks installer launches from the background; the ready notification covers that case.
                if (_isAutoInstallEnabled.value && com.quantummpv.app.App.startedActivityCount > 0) installUpdate(pending)
              }
            }
          }
          DownloadStatus.FAILED -> {
            val current = _updateState.value
            if (current is UpdateState.Loading || _isDownloading.value) {
              val pending = downloadStore.pendingRelease()
              _updateState.value = if (pending != null) UpdateState.Available(pending) else UpdateState.Idle
            }
          }
          else -> Unit
        }
      }
    }
    if (BuildConfig.ENABLE_UPDATE_FEATURE) {
      UpdateScheduler.syncScheduledChecks(app, _isAutoUpdateEnabled.value, _updateChannel.value)
    }
    // Only initialize auto-update if feature is enabled.
    // The network check is deferred by a short delay so that it does not
    // race with first-frame composition of the main UI. Previously the
    // check fired synchronously inside the init block of the ViewModel,
    // which is itself constructed during the very first Compose
    // composition in MainActivity.Navigator() -- meaning the OkHttp
    // client + GitHub API call competed with cold-start rendering.
    // See issue 1.5 in the startup audit.
    if (BuildConfig.ENABLE_UPDATE_FEATURE && isAutoUpdateEnabled.value) {
      viewModelScope.launch {
        delay(UPDATE_CHECK_STARTUP_DELAY_MS)
        checkForUpdate(manual = false)
      }
    }
  }

  private companion object {
    private const val TAG = "UpdateViewModel"

    /**
     * Delay before the auto-update network check fires after the
     * UpdateViewModel is constructed. Long enough to let the first frame
     * draw and the main navigation settle, short enough that the update
     * dialog (if any) still appears within a few seconds of cold start.
     */
    private const val UPDATE_CHECK_STARTUP_DELAY_MS = 1500L
    private const val UPDATE_CHANNEL_KEY = "app_update_channel"
    private const val LAST_CHECKED_AT_KEY = "app_update_last_checked_at"
  }

  sealed class UpdateState {
    object Idle : UpdateState()

    object Loading : UpdateState()

    data class Available(
      val release: Release,
    ) : UpdateState()

    object NoUpdate : UpdateState()

    object Error : UpdateState()

    data class ReadyToInstall(
      val release: Release,
    ) : UpdateState()
  }

  fun dismissNoUpdate() {
    _updateState.value = UpdateState.Idle
  }

  fun checkForUpdate(manual: Boolean = false) {
    // No-op if update feature is disabled
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return
    }

    updateCheckJob?.cancel()
    updateCheckJob = viewModelScope.launch {
      _updateState.value = UpdateState.Loading
      try {
        val release = updateManager.checkForUpdate(channel = _updateChannel.value, forceShow = manual)
        markChecked()
        if (release != null) {
          // A failure recorded for another build is not this one's.
          if (release.tagName != downloadStore.snapshot().tagName) _downloadError.value = null
          val existingFile = updateManager.getApkFile(release)
          if (existingFile != null &&
            updateManager.validateApkForInstall(release, existingFile) is UpdatePreflightResult.Allowed
          ) {
            _updateState.value = UpdateState.ReadyToInstall(release)
          } else {
            if (existingFile != null) updateManager.clearCache()
            _updateState.value = UpdateState.Available(release)
          }
        } else {
          if (manual) {
            _updateState.value = UpdateState.NoUpdate
          } else {
            _updateState.value = UpdateState.Idle
          }
        }
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (e: Exception) {
        Log.e(TAG, "Failed to check for updates", e)
        markChecked()
        if (manual) {
          _updateState.value = UpdateState.Error
        } else {
          _updateState.value = UpdateState.Idle
        }
      }
    }
  }

  fun downloadUpdate(release: Release) {
    // No-op if update feature is disabled
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return
    }
    handledReadyTag = null
    _isDownloading.value = true
    _downloadError.value = null
    UpdateScheduler.enqueueDownload(app, release)
  }

  fun cancelDownload() {
    UpdateScheduler.cancelDownload(app)
  }

  fun installUpdate(release: Release) {
    // No-op if update feature is disabled
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return
    }

    installCheckJob?.cancel()
    installCheckJob = viewModelScope.launch {
      val file = updateManager.getApkFile(release)
      // Dismissed while the hash was being checked: cancellation throws on resume, but stay explicit.
      if (!isActive) return@launch
      if (file == null) {
        // The cached APK is gone or no longer matches its checksum; offer a fresh download.
        _updateState.value = UpdateState.Available(release)
        return@launch
      }
      val preflight = updateManager.validateApkForInstall(release, file)
      if (preflight is UpdatePreflightResult.Rejected) {
        Log.w(TAG, "Refusing installer handoff: ${preflight.reason}")
        updateManager.clearCache()
        _downloadError.value = preflight.reason
        _updateState.value = UpdateState.Available(release)
        return@launch
      }
      when (val handoff = UpdateInstallPolicy.planInstall(app, file)) {
        is InstallHandoff.LaunchInstaller -> launchSafely(handoff.intent)
        is InstallHandoff.RequestInstallPermission -> launchSafely(handoff.intent)
        is InstallHandoff.Refused -> {
          _downloadError.value = handoff.reason
          _updateState.value = UpdateState.Available(release)
        }
      }
    }
  }

  private fun launchSafely(intent: Intent) {
    try {
      app.startActivity(intent)
    } catch (e: Exception) {
      Log.e(TAG, "Could not launch installer", e)
    }
  }

  private var installCheckJob: Job? = null

  fun dismiss() {
    // A pending install check must not reopen the sheet or launch the installer after Cancel.
    installCheckJob?.cancel()
    installCheckJob = null
    // A running transfer keeps its partial file so a later retry resumes.
    if (!_isDownloading.value) updateManager.clearCache()
    // Also removes a download still waiting for Wi-Fi, and the ready notification.
    UpdateScheduler.cancelDownload(app)
    _updateState.value = UpdateState.Idle
  }

  fun ignoreVersion(version: String) {
    updateManager.ignoreVersion(version, _updateChannel.value)
    UpdateScheduler.cancelDownload(app)
    _updateState.value = UpdateState.Idle
  }
}
