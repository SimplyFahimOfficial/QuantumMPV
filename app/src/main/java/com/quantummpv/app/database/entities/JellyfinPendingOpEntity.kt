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
)
