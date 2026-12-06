/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.network.client

import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import java.io.IOException

/**
 * Directory listing that never puts a folder name into a `LIST` argument. Servers treat `[`, `]`,
 * `*` and `?` there as a pattern, so a folder such as `[Group] Show` lists nothing (mpvRx
 * 2722632b, 6b4a01f4). MLSD takes a plain path; without it the directory is entered and listed bare.
 */
internal object FtpListing {
  fun list(
    client: FTPClient,
    directory: String,
    home: String,
  ): Array<FTPFile> {
    val entries = runCatching { client.mlistDir(directory) }.getOrNull()
    if (entries != null && FTPReply.isPositiveCompletion(client.replyCode)) return entries
    if (!client.changeWorkingDirectory(directory)) {
      throw IOException("FTP directory is unavailable (reply ${client.replyCode})")
    }
    try {
      val bare = client.listFiles()
      // Commons Net returns an empty array for a rejected LIST; that is a failure, not an empty folder.
      if (!FTPReply.isPositiveCompletion(client.replyCode)) {
        throw IOException("FTP directory listing failed (reply ${client.replyCode})")
      }
      return bare
    } finally {
      // A failed restore leaves the shared control channel in the wrong folder; drop it so the next call reconnects.
      if (!client.changeWorkingDirectory(home)) runCatching { client.disconnect() }
    }
  }

  /** The entry for [path], found by listing its parent so the name is never a pattern. */
  fun find(
    client: FTPClient,
    path: String,
    home: String,
  ): FTPFile? {
    client.mlistFile(path)?.let { return it }
    val parent = path.substringBeforeLast('/', "").ifEmpty { "/" }
    val name = path.substringAfterLast('/')
    return list(client, parent, home).firstOrNull { it.name == name }
  }
}
