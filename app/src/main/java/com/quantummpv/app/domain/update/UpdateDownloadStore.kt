/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.update

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class DownloadStatus {
  IDLE,
  DOWNLOADING,
  PAUSED,
  FAILED,
  READY,
}

data class UpdateDownloadSnapshot(
  val tagName: String? = null,
  val status: DownloadStatus = DownloadStatus.IDLE,
  val bytesDownloaded: Long = 0L,
  val totalBytes: Long = 0L,
  val error: String? = null,
) {
  val progressPercent: Int
    get() = if (totalBytes > 0) ((bytesDownloaded * 100) / totalBytes).coerceIn(0, 100).toInt() else 0
}

/**
 * Persists the in-flight update transfer so a cancelled, retried or process-death-interrupted
 * download resumes from its `.part` file and its notification/action state survives restarts.
 */
class UpdateDownloadStore(context: Context) {
  private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  private val json = Json { ignoreUnknownKeys = true }

  private val _state = MutableStateFlow(load())
  val state: StateFlow<UpdateDownloadSnapshot> = _state.asStateFlow()

  fun snapshot(): UpdateDownloadSnapshot = _state.value

  fun pendingRelease(): Release? =
    prefs.getString(KEY_RELEASE, null)?.let { runCatching { json.decodeFromString<Release>(it) }.getOrNull() }

  fun setPendingRelease(release: Release) {
    prefs.edit().putString(KEY_RELEASE, json.encodeToString(release)).apply()
  }

  fun update(transform: (UpdateDownloadSnapshot) -> UpdateDownloadSnapshot) {
    val next = transform(_state.value)
    _state.value = next
    prefs
      .edit()
      .putString(KEY_TAG, next.tagName)
      .putString(KEY_STATUS, next.status.name)
      .putLong(KEY_BYTES, next.bytesDownloaded)
      .putLong(KEY_TOTAL, next.totalBytes)
      .putString(KEY_ERROR, next.error)
      .apply()
  }

  fun clear() {
    prefs.edit().clear().apply()
    _state.value = UpdateDownloadSnapshot()
  }

  private fun load(): UpdateDownloadSnapshot {
    val status = runCatching { DownloadStatus.valueOf(prefs.getString(KEY_STATUS, null) ?: "IDLE") }.getOrDefault(DownloadStatus.IDLE)
    return UpdateDownloadSnapshot(
      tagName = prefs.getString(KEY_TAG, null),
      status = if (status == DownloadStatus.DOWNLOADING) DownloadStatus.PAUSED else status,
      bytesDownloaded = prefs.getLong(KEY_BYTES, 0L),
      totalBytes = prefs.getLong(KEY_TOTAL, 0L),
      error = prefs.getString(KEY_ERROR, null),
    )
  }

  companion object {
    private const val PREFS_NAME = "update_download_state"
    private const val KEY_RELEASE = "pending_release"
    private const val KEY_TAG = "tag"
    private const val KEY_STATUS = "status"
    private const val KEY_BYTES = "bytes"
    private const val KEY_TOTAL = "total"
    private const val KEY_ERROR = "error"

    @Volatile private var instance: UpdateDownloadStore? = null

    fun get(context: Context): UpdateDownloadStore =
      instance ?: synchronized(this) {
        instance ?: UpdateDownloadStore(context.applicationContext).also { instance = it }
      }
  }
}
