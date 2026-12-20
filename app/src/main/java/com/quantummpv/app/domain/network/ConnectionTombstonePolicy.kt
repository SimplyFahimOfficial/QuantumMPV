/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.network

/**
 * Removed network connections keep their row id as a credential-free tombstone so saved media
 * references stay valid, and can be relinked when the user adds the same target again.
 */
object ConnectionTombstonePolicy {
  private const val TOMBSTONE_MARKER = -1L

  fun tombstone(connection: NetworkConnection): NetworkConnection =
    connection.copy(
      username = "",
      password = "",
      autoConnect = false,
      lastConnected = TOMBSTONE_MARKER,
    )

  fun isTombstone(connection: NetworkConnection): Boolean = connection.lastConnected == TOMBSTONE_MARKER

  /** Returns `fresh` reusing the tombstone's id when it targets the same server and path. */
  fun relink(
    existing: NetworkConnection?,
    fresh: NetworkConnection,
  ): NetworkConnection? {
    if (existing == null || !isTombstone(existing)) return null
    if (fresh.host.isBlank()) return null
    if (locationKey(existing) != locationKey(fresh)) return null
    return fresh.copy(id = existing.id, lastConnected = 0)
  }

  /** Target identity without credentials: a relinked connection may use a new user or password. */
  private fun locationKey(connection: NetworkConnection): String =
    listOf(
      connection.protocol.name,
      connection.host.trim().lowercase().trimEnd('/'),
      connection.port.toString(),
      connection.path.trim().trim('/'),
      if (connection.useHttps) "https" else "http",
    ).joinToString("|")
}
