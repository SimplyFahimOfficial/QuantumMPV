/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.network.client

import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import java.io.IOException

/** The small FTP control-channel surface [FtpListing] needs, so fallback order is testable. */
internal interface FtpListingSession {
  val replyCode: Int

  fun mlistDir(directory: String): Array<FTPFile>?

  fun mlistFile(path: String): FTPFile?

  fun changeWorkingDirectory(path: String): Boolean

  fun listFiles(): Array<FTPFile>

  fun disconnect()
}

internal class CommonsFtpListingSession(private val client: FTPClient) : FtpListingSession {
  override val replyCode: Int
    get() = client.replyCode

  override fun mlistDir(directory: String): Array<FTPFile>? = client.mlistDir(directory)

  override fun mlistFile(path: String): FTPFile? = client.mlistFile(path)

  override fun changeWorkingDirectory(path: String): Boolean = client.changeWorkingDirectory(path)

  override fun listFiles(): Array<FTPFile> = client.listFiles()

  override fun disconnect() = client.disconnect()
}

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
  ): Array<FTPFile> = list(CommonsFtpListingSession(client), directory, home)

  internal fun list(
    session: FtpListingSession,
    directory: String,
    home: String,
  ): Array<FTPFile> {
    val entries = runCatching { session.mlistDir(directory) }.getOrNull()
    if (entries != null) {
      if (FTPReply.isPositiveCompletion(session.replyCode)) return entries
      throw IOException("FTP directory is unavailable (reply ${session.replyCode})")
    }
    if (!session.changeWorkingDirectory(directory)) {
      throw IOException("FTP directory is unavailable (reply ${session.replyCode})")
    }
    try {
      val bare =
        try {
          session.listFiles()
        } catch (error: IOException) {
          throw IOException("FTP directory listing failed (reply ${session.replyCode})", error)
        }
      // Commons Net returns an empty array for a rejected LIST; that is a failure, not an empty folder.
      if (!FTPReply.isPositiveCompletion(session.replyCode)) {
        throw IOException("FTP directory listing failed (reply ${session.replyCode})")
      }
      return bare
    } finally {
      // A failed restore leaves the shared control channel in the wrong folder; drop it so the next call reconnects.
      if (!session.changeWorkingDirectory(home)) runCatching { session.disconnect() }
    }
  }

  /** The entry for [path], found by listing its parent so the name is never a pattern. */
  fun find(
    client: FTPClient,
    path: String,
    home: String,
  ): FTPFile? = find(CommonsFtpListingSession(client), path, home)

  internal fun find(
    session: FtpListingSession,
    path: String,
    home: String,
  ): FTPFile? {
    val direct =
      runCatching { session.mlistFile(path) }.getOrNull()?.takeIf { FTPReply.isPositiveCompletion(session.replyCode) }
    if (direct != null) return direct
    val parent = path.substringBeforeLast('/', "").ifEmpty { "/" }
    val name = path.substringAfterLast('/')
    return list(session, parent, home).firstOrNull { it.name == name }
  }
}
