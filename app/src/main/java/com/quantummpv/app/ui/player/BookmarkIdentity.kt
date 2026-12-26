/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import java.net.URI
import java.util.Locale

/**
 * Stable bookmark owner identity for local, remote and audiobook media, stored in the existing
 * `playback_bookmarks.mediaId` column without a second table.
 */
internal object BookmarkIdentity {
  private val REMOTE_SCHEMES = setOf("http", "https", "smb", "ftp", "ftps", "sftp", "webdav", "dav", "davs", "rtsp", "rtmp", "mms")
  private val DEFAULT_PORTS = mapOf("http" to 80, "https" to 443, "ftp" to 21, "ftps" to 990, "sftp" to 22, "smb" to 445, "rtsp" to 554, "rtmp" to 1935)

  fun localMediaId(uri: String): String = "local:${uri.trim()}"

  fun audiobookMediaId(bookId: Long): String = "audiobook:$bookId"

  /** Remote identity: no credentials, no fragment, normalized scheme/host and default port. */
  fun remoteMediaId(uri: String): String {
    val trimmed = uri.trim()
    val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return "remote:$trimmed"
    val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return "remote:$trimmed"
    val host = parsed.host?.lowercase(Locale.ROOT) ?: ""
    val port = parsed.port.takeIf { it > 0 && it != DEFAULT_PORTS[scheme] }
    val path = parsed.rawPath ?: ""
    val query = parsed.rawQuery?.let { "?$it" } ?: ""
    val portPart = port?.let { ":$it" } ?: ""
    return "remote:$scheme://$host$portPart$path$query"
  }

  fun forMedia(stableId: String, originalUri: String, isAudiobook: Boolean = false, audiobookId: Long? = null): String {
    if (isAudiobook && audiobookId != null) return audiobookMediaId(audiobookId)
    val uri = originalUri.trim()
    val scheme = uri.substringBefore(':', "").lowercase(Locale.ROOT)
    return when {
      scheme == "content" || scheme == "file" || uri.startsWith("/") -> localMediaId(uri)
      scheme in REMOTE_SCHEMES -> remoteMediaId(uri)
      else -> "item:${stableId.trim()}"
    }
  }
}
