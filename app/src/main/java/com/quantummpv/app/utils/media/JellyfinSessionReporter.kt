/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.utils.media

import com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity
import com.quantummpv.app.repository.JellyfinRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Reports Jellyfin playback state using the composite server/account/item/edition identity.
 * Credentials are resolved from the secure store for each report instead of being embedded in the
 * stream URL. Offline failures are queued by [JellyfinRepository] for later replay.
 */
class JellyfinSessionReporter(
  private val identity: JellyfinResourceIdentity,
  private val repository: JellyfinRepository,
  private val coroutineScope: CoroutineScope,
) {
  companion object {
    // Ticks per millisecond in Jellyfin (1 tick = 100 nanoseconds = 10,000 ticks per millisecond)
    private const val TICKS_PER_MILLISECOND = 10000L

    fun create(
      identity: JellyfinResourceIdentity?,
      repository: JellyfinRepository,
      coroutineScope: CoroutineScope,
    ): JellyfinSessionReporter? {
      if (identity == null || identity.accountId.isBlank() || identity.itemId.isBlank()) return null
      return JellyfinSessionReporter(identity, repository, coroutineScope)
    }
  }

  fun reportPlaybackStart(positionMs: Long) {
    coroutineScope.launch(Dispatchers.IO) {
      repository.reportPlaybackStart(identity, positionMs.toTicks())
    }
  }

  fun reportPlaybackProgress(
    positionMs: Long,
    isPaused: Boolean,
  ) {
    coroutineScope.launch(Dispatchers.IO) {
      repository.reportPlaybackProgress(identity, positionMs.toTicks(), isPaused)
    }
  }

  fun reportPlaybackStop(positionMs: Long) {
    coroutineScope.launch(Dispatchers.IO) {
      repository.reportPlaybackStopped(identity, positionMs.toTicks())
    }
  }

  private fun Long.toTicks(): Long = (this.coerceAtLeast(0L) * TICKS_PER_MILLISECOND)
}
