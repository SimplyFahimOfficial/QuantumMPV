/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.R
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

object UpdateNotifications {
  const val CHANNEL_ID = "update_downloads"
  const val NOTIFICATION_ID = 7201
  const val ACTION_CANCEL = "com.quantummpv.app.action.UPDATE_CANCEL"
  const val ACTION_RETRY = "com.quantummpv.app.action.UPDATE_RETRY"
  const val ACTION_INSTALL = "com.quantummpv.app.action.UPDATE_INSTALL"

  private fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      if (manager.getNotificationChannel(CHANNEL_ID) == null) {
        manager.createNotificationChannel(
          NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.update_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
          ),
        )
      }
    }
  }

  private fun action(context: Context, action: String): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      0,
      Intent(context, UpdateActionReceiver::class.java).setAction(action),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

  private fun progressNotification(context: Context, percent: Int) =
    NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.stat_sys_download)
      .setContentTitle(context.getString(R.string.update_downloading))
      .setContentText(context.getString(R.string.update_progress_percent, percent))
      .setProgress(100, percent, false)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .addAction(0, context.getString(R.string.update_cancel), action(context, ACTION_CANCEL))
      .build()

  fun foregroundInfo(context: Context, percent: Int): ForegroundInfo {
    ensureChannel(context)
    val notification = progressNotification(context, percent)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      ForegroundInfo(NOTIFICATION_ID, notification)
    }
  }

  fun updateProgress(context: Context, percent: Int) {
    ensureChannel(context)
    notifySafely(context, progressNotification(context, percent))
  }

  fun notifyReady(context: Context, release: Release) {
    ensureChannel(context)
    val install = action(context, ACTION_INSTALL)
    val notification =
      NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle(context.getString(R.string.update_ready_to_install))
        .setContentText(context.getString(R.string.update_notification_ready, release.tagName))
        .setAutoCancel(true)
        .setContentIntent(install)
        .addAction(0, context.getString(R.string.update_install), install)
        .addAction(0, context.getString(R.string.update_cancel), action(context, ACTION_CANCEL))
        .build()
    notifySafely(context, notification)
  }

  fun notifyFailure(context: Context, message: String) {
    ensureChannel(context)
    val notification =
      NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_notify_error)
        .setContentTitle(context.getString(R.string.update_download_failed_title))
        .setContentText(message)
        .setAutoCancel(true)
        .addAction(0, context.getString(R.string.update_retry), action(context, ACTION_RETRY))
        .build()
    notifySafely(context, notification)
  }

  fun notifyInstallBlocked(context: Context, reason: String) {
    ensureChannel(context)
    val notification =
      NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_notify_error)
        .setContentTitle(context.getString(R.string.update_install_blocked_title))
        .setContentText(context.getString(R.string.update_install_blocked_message, reason))
        .setAutoCancel(true)
        .build()
    notifySafely(context, notification)
  }

  fun cancel(context: Context) {
    NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
  }

  /** Missing notification permission is a normal user choice; the transfer still runs. */
  private fun notifySafely(context: Context, notification: android.app.Notification) {
    val manager = NotificationManagerCompat.from(context)
    if (!manager.areNotificationsEnabled()) return
    try {
      manager.notify(NOTIFICATION_ID, notification)
    } catch (_: SecurityException) {
    }
  }
}

object UpdateScheduler {
  private const val WORK_DOWNLOAD = "update-download"
  private const val WORK_CHECK = "update-check"

  fun enqueueDownload(context: Context, release: Release) {
    UpdateDownloadStore.get(context).setPendingRelease(release)
    UpdateDownloadStore.get(context).update {
      it.copy(
        tagName = release.tagName,
        status = DownloadStatus.DOWNLOADING,
        totalBytes = selectAssetSize(release),
        error = null,
      )
    }
    val request =
      OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .addTag(WORK_DOWNLOAD)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(WORK_DOWNLOAD, ExistingWorkPolicy.REPLACE, request)
  }

  fun cancelDownload(context: Context) {
    WorkManager.getInstance(context).cancelUniqueWork(WORK_DOWNLOAD)
    UpdateDownloadStore.get(context).update {
      if (it.status == DownloadStatus.DOWNLOADING) it.copy(status = DownloadStatus.PAUSED) else it
    }
    UpdateNotifications.cancel(context)
  }

  fun syncScheduledChecks(context: Context, autoUpdate: Boolean, channel: AppUpdateChannel) {
    val workManager = WorkManager.getInstance(context)
    if (!BuildConfig.ENABLE_UPDATE_FEATURE || !autoUpdate || channel != AppUpdateChannel.PREVIEW) {
      workManager.cancelUniqueWork(WORK_CHECK)
      return
    }
    val request =
      PeriodicWorkRequestBuilder<UpdateCheckWorker>(6, TimeUnit.HOURS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    workManager.enqueueUniquePeriodicWork(WORK_CHECK, ExistingPeriodicWorkPolicy.UPDATE, request)
  }

  private fun selectAssetSize(release: Release): Long =
    release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }?.size ?: 0L
}

class UpdateDownloadWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
  override suspend fun getForegroundInfo(): ForegroundInfo =
    UpdateNotifications.foregroundInfo(applicationContext, UpdateDownloadStore.get(applicationContext).snapshot().progressPercent)

  override suspend fun doWork(): Result {
    val context = applicationContext
    val store = UpdateDownloadStore.get(context)
    val release = store.pendingRelease() ?: return Result.failure()
    val manager = UpdateManager(context)
    val existing = manager.getApkFile(release)
    if (existing != null) {
      val preflight = manager.validateApkForInstall(release, existing)
      if (preflight is UpdatePreflightResult.Allowed) {
        store.update { it.copy(tagName = release.tagName, status = DownloadStatus.READY, bytesDownloaded = it.totalBytes, error = null) }
        UpdateNotifications.notifyReady(context, release)
        if (UpdateInstallPolicy.isAutoInstallEnabled(context)) {
          UpdateActionReceiver.launchInstall(context)
        }
        return Result.success()
      }
      manager.clearCache()
      val reason = (preflight as UpdatePreflightResult.Rejected).reason
      store.update { it.copy(status = DownloadStatus.FAILED, error = reason) }
      UpdateNotifications.notifyInstallBlocked(context, reason)
      return Result.failure()
    }
    setForeground(UpdateNotifications.foregroundInfo(context, store.snapshot().progressPercent))
    try {
      manager.downloadUpdate(release).collect { progress ->
        val total = selectTotal(release)
        val bytes = (total * progress / 100f).toLong()
        store.update {
          it.copy(
            tagName = release.tagName,
            status = DownloadStatus.DOWNLOADING,
            bytesDownloaded = bytes,
            totalBytes = total,
            error = null,
          )
        }
        UpdateNotifications.updateProgress(context, progress.toInt().coerceIn(0, 100))
      }
    } catch (cancel: CancellationException) {
      store.update { it.copy(status = DownloadStatus.PAUSED) }
      throw cancel
    } catch (error: Exception) {
      store.update { it.copy(status = DownloadStatus.FAILED, error = error.message ?: "download_failed") }
      UpdateNotifications.notifyFailure(context, error.message ?: context.getString(R.string.update_download_failed_title))
      return Result.failure()
    }
    val apk = manager.getApkFile(release)
    if (apk == null) {
      store.update { it.copy(status = DownloadStatus.FAILED, error = "checksum_mismatch") }
      UpdateNotifications.notifyFailure(context, context.getString(R.string.update_download_failed_title))
      return Result.failure()
    }
    val preflight = manager.validateApkForInstall(release, apk)
    if (preflight is UpdatePreflightResult.Rejected) {
      manager.clearCache()
      store.update { it.copy(status = DownloadStatus.FAILED, error = preflight.reason) }
      UpdateNotifications.notifyInstallBlocked(context, preflight.reason)
      return Result.failure()
    }
    store.update { it.copy(tagName = release.tagName, status = DownloadStatus.READY, bytesDownloaded = it.totalBytes, error = null) }
    UpdateNotifications.notifyReady(context, release)
    if (UpdateInstallPolicy.isAutoInstallEnabled(context)) {
      UpdateActionReceiver.launchInstall(context)
    }
    return Result.success()
  }

  private fun selectTotal(release: Release): Long =
    release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }?.size ?: 0L
}

class UpdateCheckWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
  override suspend fun doWork(): Result {
    val context = applicationContext
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) return Result.success()
    val prefs = context.getSharedPreferences("mpvrx_prefs", Context.MODE_PRIVATE)
    if (!prefs.getBoolean("auto_update", false)) return Result.success()
    val channel =
      prefs.getString("app_update_channel", null)?.let(AppUpdateChannel::fromStoredValue)
        ?: if (BuildConfig.IS_PREVIEW_BUILD) AppUpdateChannel.PREVIEW else AppUpdateChannel.STABLE
    if (channel != AppUpdateChannel.PREVIEW) return Result.success()
    val store = UpdateDownloadStore.get(context)
    if (store.snapshot().status == DownloadStatus.DOWNLOADING) return Result.success()
    return try {
      val release = UpdateManager(context).checkForUpdate(channel = AppUpdateChannel.PREVIEW, forceShow = false)
      if (release != null) {
        prefs.edit().putLong("app_update_last_checked_at", System.currentTimeMillis()).apply()
        UpdateScheduler.enqueueDownload(context, release)
      }
      Result.success()
    } catch (_: Exception) {
      Result.success()
    }
  }
}

class UpdateActionReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    when (intent.action) {
      UpdateNotifications.ACTION_CANCEL -> UpdateScheduler.cancelDownload(context)
      UpdateNotifications.ACTION_RETRY -> {
        val release = UpdateDownloadStore.get(context).pendingRelease() ?: return
        UpdateScheduler.enqueueDownload(context, release)
      }
      UpdateNotifications.ACTION_INSTALL -> launchInstall(context)
    }
  }

  companion object {
    fun launchInstall(context: Context) {
      val store = UpdateDownloadStore.get(context)
      val release = store.pendingRelease() ?: return
      val manager = UpdateManager(context)
      val apk = runCatching { kotlinx.coroutines.runBlocking { manager.getApkFile(release) } }.getOrNull()
      if (apk == null) {
        store.update { it.copy(status = DownloadStatus.FAILED, error = "missing_apk") }
        UpdateNotifications.notifyFailure(context, context.getString(R.string.update_download_failed_title))
        return
      }
      val preflight = runCatching { kotlinx.coroutines.runBlocking { manager.validateApkForInstall(release, apk) } }
        .getOrDefault(UpdatePreflightResult.Rejected("preflight_failed"))
      if (preflight is UpdatePreflightResult.Rejected) {
        manager.clearCache()
        store.update { it.copy(status = DownloadStatus.FAILED, error = preflight.reason) }
        UpdateNotifications.notifyInstallBlocked(context, preflight.reason)
        return
      }
      when (val handoff = UpdateInstallPolicy.planInstall(context, apk)) {
        is InstallHandoff.LaunchInstaller -> startSafely(context, handoff.intent)
        is InstallHandoff.RequestInstallPermission -> startSafely(context, handoff.intent)
        is InstallHandoff.Refused -> UpdateNotifications.notifyInstallBlocked(context, handoff.reason)
      }
    }

    private fun startSafely(context: Context, intent: Intent) {
      try {
        context.startActivity(intent)
        UpdateNotifications.cancel(context)
      } catch (error: Exception) {
        UpdateNotifications.notifyInstallBlocked(context, error.message ?: "installer_unavailable")
      }
    }
  }
}
