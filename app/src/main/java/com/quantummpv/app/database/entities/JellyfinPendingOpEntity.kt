/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.database.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Locally queued Jellyfin change that has not yet been acknowledged by the server. */
@Entity(
  tableName = "jellyfin_pending_ops",
  indices = [Index("serverId", "accountId")],
)
data class JellyfinPendingOpEntity(
  @PrimaryKey val opKey: String,
  val serverId: Long,
  val accountId: String,
  val itemId: String,
  val editionId: String? = null,
  val operation: String,
  val positionTicks: Long = 0,
  val isPaused: Boolean = false,
  val updatedAt: Long,
  val attempts: Int = 0,
  val lastError: String? = null,
  /** Earliest time the next replay may run; keeps the op durable while backing off after outages. */
  val nextAttemptAt: Long = 0,
  /** Server permanently refused the op; kept, not replayed, until the user retries or discards it. */
  val rejected: Boolean = false,
  /** Server lastPlayedDate right after one of our own replays touched this item; only a later one is foreign. */
  val serverBaseline: Long? = null,
  /** Our replay landed but the follow-up read failed, so [serverBaseline] is not known yet; the next successful read sets it. */
  val baselineUnknown: Boolean = false,
)
