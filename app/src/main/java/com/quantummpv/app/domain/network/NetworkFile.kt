/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.network

import androidx.compose.runtime.Immutable

/**
 * Represents a file or directory on a network share
 */
@Immutable
data class NetworkFile(
  val name: String,
  val path: String,
  val size: Long,
  val isDirectory: Boolean,
  val lastModified: Long = 0,
  val mimeType: String? = null,
  /** A link (SFTP symlink, SMB reparse point); [isDirectory] then describes its target. */
  val isLink: Boolean = false,
  val durationMs: Long = 0L,
  val artist: String? = null,
  val album: String? = null,
  val artworkUrl: String? = null,
  val trackNumber: Int = 0,
  val year: Int = 0,
)
