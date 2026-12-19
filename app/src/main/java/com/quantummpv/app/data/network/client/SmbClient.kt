/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.network.client

import android.net.Uri
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.transport.tcp.async.AsyncDirectTcpTransportFactory
import com.quantummpv.app.domain.network.NetworkConnection
import com.quantummpv.app.domain.network.NetworkFile
import com.quantummpv.app.domain.network.NetworkPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.EnumSet
import java.util.concurrent.TimeUnit

class SmbClient(
  private val connection: NetworkConnection,
) : NetworkClient {
  companion object {
    // 1 MiB for every transport buffer plus another 1 MiB stream buffer was excessive on phones,
    // especially when mpv opens multiple range requests while seeking. 512 KiB keeps SMBJ reads
    // comfortably large without reserving several megabytes per active connection.
    private const val SMB_TRANSPORT_BUFFER_SIZE = 512 * 1024
    private const val SMB_STREAM_BUFFER_SIZE = 256 * 1024

    private fun newClient(): SMBClient =
      SMBClient(
        SmbConfig
          .builder()
          .withTransportLayerFactory(AsyncDirectTcpTransportFactory())
          .withTimeout(60000, TimeUnit.MILLISECONDS)
          .withSoTimeout(60000, TimeUnit.MILLISECONDS)
          .withReadBufferSize(SMB_TRANSPORT_BUFFER_SIZE)
          .withWriteBufferSize(SMB_TRANSPORT_BUFFER_SIZE)
          .withTransactBufferSize(SMB_TRANSPORT_BUFFER_SIZE)
          .withDialects(
            com.hierynomus.mssmb2.SMB2Dialect.SMB_3_1_1,
            com.hierynomus.mssmb2.SMB2Dialect.SMB_3_0_2,
            com.hierynomus.mssmb2.SMB2Dialect.SMB_3_0,
            com.hierynomus.mssmb2.SMB2Dialect.SMB_2_1,
            com.hierynomus.mssmb2.SMB2Dialect.SMB_2_0_2,
          ).withDfsEnabled(false)
          .withMultiProtocolNegotiate(true)
          .withSigningRequired(false)
          .withEncryptData(false)
          .build(),
      )
  }

  private var smbClient: SMBClient? = null
  private var smbConnection: Connection? = null
  private var session: Session? = null
  private var shareName: String = ""
  private val connectionMutex = Mutex()

  /**
   * Recursively traverses the exception chain to detect underlying network transport or timeout failures.
   */
  private fun isNetworkError(e: Throwable?): Boolean {
    var current = e
    while (current != null) {
      if (current is java.util.concurrent.TimeoutException ||
        current is com.hierynomus.protocol.transport.TransportException ||
        current is com.hierynomus.smbj.common.SMBRuntimeException ||
        current is java.net.SocketException ||
        current is java.net.SocketTimeoutException ||
        current is java.io.EOFException
      ) {
        return true
      }
      current = current.cause
    }
    return false
  }

  /**
   * Executes a network operation with a single-retry mechanism.
   * Prevents race conditions during concurrent reconnects via strict session reference tracking.
   */
  private suspend fun <T> executeWithRetry(block: suspend () -> T): T {
    val sessionAtStart = session

    return try {
      if (session == null) {
        throw java.net.SocketException("Session is null on execute")
      }
      block()
    } catch (e: Exception) {
      if (isNetworkError(e)) {
        android.util.Log.w("SmbClient", "SMB transport failed; reconnecting")

        connectionMutex.withLock {
          if (session === sessionAtStart) {
            // The same playback continues on the new session, so its file versions are kept across the reconnect.
            val kept = seenVersions.toMap()
            try {
              disconnect()
              connect().getOrThrow()
            } finally {
              seenVersions.putAll(kept)
            }
          }
        }

        block()
      } else {
        throw e
      }
    }
  }

  override suspend fun connect(): Result<Unit> =
    withContext(Dispatchers.IO) {
      var candidateClient: SMBClient? = null
      var candidateConnection: Connection? = null
      var candidateSession: Session? = null
      try {
        val configuredShare = configuredShareName()

        if (configuredShare.isEmpty()) {
          return@withContext Result.failure(
            Exception(
              "SMB share name is required (for example, /Media).",
            ),
          )
        }

        // Reject paths with subfolders
        if (configuredShare.contains('/') || configuredShare.contains('\\')) {
          return@withContext Result.failure(
            Exception(
              "SMB path must contain only the share name, not a subfolder.",
            ),
          )
        }

        val newClient = newClient()
        candidateClient = newClient
        withTimeout(15_000) {
          val newConnection = newClient.connect(connection.host, connection.port)
          candidateConnection = newConnection
          val authContext =
            if (connection.isAnonymous) {
              AuthenticationContext.anonymous()
            } else {
              AuthenticationContext(connection.username, connection.password.toCharArray(), null)
            }
          val newSession = newConnection.authenticate(authContext)
          candidateSession = newSession
          val diskShare =
            newSession.connectShare(configuredShare) as? DiskShare
              ?: throw IOException("Configured SMB share is not a disk share")
          diskShare.use { it.list("") }
        }

        shareName = configuredShare
        smbClient = candidateClient
        smbConnection = candidateConnection
        session = candidateSession
        candidateClient = null
        candidateConnection = null
        candidateSession = null
        Result.success(Unit)
      } catch (timeout: TimeoutCancellationException) {
        closeResources(candidateSession, candidateConnection, candidateClient)
        Result.failure(IOException("SMB connection timed out"))
      } catch (cancellation: CancellationException) {
        closeResources(candidateSession, candidateConnection, candidateClient)
        throw cancellation
      } catch (error: Exception) {
        closeResources(candidateSession, candidateConnection, candidateClient)
        Result.failure(error)
      }
    }

  override suspend fun disconnect() {
    withContext(Dispatchers.IO) {
      seenVersions.clear()
      val oldSession = session
      val oldConnection = smbConnection
      val oldClient = smbClient
      session = null
      smbConnection = null
      smbClient = null
      shareName = ""
      closeResources(oldSession, oldConnection, oldClient)
    }
  }

  override fun isConnected(): Boolean = session != null && smbConnection != null

  override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
    withContext(Dispatchers.IO) {
      try {
        val result =
          executeWithRetry {
            val sess = session ?: throw java.net.SocketException("Not connected")
            val directory = parseNetworkPath(path)

            val diskShare =
              sess.connectShare(shareName) as? DiskShare
                ?: throw IOException("Configured SMB share is not a disk share")

            // The DiskShare returned by Session.connectShare() is cached and shared by
            // all requests on this session. Never close it from a per-request operation:
            // closing it here would disconnect the tree out from under active streams.
            val rawFiles: List<FileIdBothDirectoryInformation> =
              try {
                withTimeout(15_000) { diskShare.list(directory.relative) }
              } catch (_: TimeoutCancellationException) {
                throw IOException("SMB directory listing timed out")
              }

            rawFiles.mapNotNull { fileInfo ->
              val fileName = fileInfo.fileName
              if (fileName == "." || fileName == "..") return@mapNotNull null
              runCatching {
                val isDirectory = fileInfo.fileAttributes and 0x10 != 0L
                NetworkFile(
                  name = fileName,
                  path = directory.child(fileName).value,
                  isDirectory = isDirectory,
                  size = if (isDirectory) 0L else fileInfo.endOfFile,
                  lastModified = fileInfo.lastWriteTime.toEpochMillis(),
                  mimeType = if (!isDirectory) NetworkMimeTypes.forFileName(fileName) else null,
                  // A reparse point (0x400) whose tag, which EaSize carries for it (MS-FSCC 2.4.17), has the
                  // name-surrogate bit: a symbolic link or junction. Cloud-filter folders are not links.
                  isLink = fileInfo.fileAttributes and 0x400 != 0L && fileInfo.eaSize and 0x20000000L != 0L,
                )
              }.getOrNull()
            }
          }
        Result.success(result)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  // First (file ID, size) seen per path by this client. The playback proxy opens a handle per range request, so without
  // this a file replaced on the server mid-playback would be served under the first size (see SmbFileVersion).
  private val seenVersions = java.util.concurrent.ConcurrentHashMap<String, SmbFileVersion>()

  // Off for browsing clients, which live for the whole connection and open the same small file (a playlist, a
  // subtitle) again after editing it; only a playback proxy's own client has one playback to keep consistent.
  @Volatile private var pinVersions = false

  override fun pinFileVersions() {
    pinVersions = true
  }

  /** Records the file's identity on first sight and returns its size; throws when a later open finds another file. */
  private fun checkVersion(
    path: String,
    file: com.hierynomus.smbj.share.File,
  ): Long {
    val info = file.fileInformation
    if (!pinVersions) return info.standardInformation.endOfFile
    val now =
      SmbFileVersion(
        info.internalInformation.indexNumber,
        info.standardInformation.endOfFile,
        info.basicInformation.lastWriteTime.toEpochMillis(),
      )
    // Keyed on the share-relative path, so an smb:// URL and the proxy's plain path name one file.
    val first = seenVersions.putIfAbsent(parseNetworkPath(path).relative, now)
    if (first != null && !first.stillSameFile(now)) throw IOException("The SMB file changed while it was playing")
    return now.size
  }

  override suspend fun getFileStream(
    path: String,
    offset: Long,
  ): Result<InputStream> =
    withContext(Dispatchers.IO) {
      require(offset >= 0L) { "Stream offset must not be negative" }
      try {
        val result =
          executeWithRetry {
            val sess = session ?: throw java.net.SocketException("Not connected")
            val relativePath = parseNetworkPath(path).relative

            val diskShare =
              sess.connectShare(shareName) as? DiskShare
                ?: throw IOException("Configured SMB share is not a disk share")

            try {
              val file =
                diskShare.openFile(
                  relativePath,
                  EnumSet.of(AccessMask.GENERIC_READ),
                  null,
                  // Read-only opens must not deny other writers: a file still being written on the server failed with a sharing violation (mpvRx c3708c23).
                  SMB2ShareAccess.ALL,
                  SMB2CreateDisposition.FILE_OPEN,
                  null,
                )
              try {
                checkVersion(path, file)
              } catch (e: Exception) {
                runCatching { file.closeNoWait() }
                throw e
              }

              val inputStream =
                object : InputStream() {
                  private var currentPosition = offset
                  private var closed = false
                  private var scratch = ByteArray(0)
                  private val singleByte = ByteArray(1)

                  override fun read(): Int {
                    val read = read(singleByte, 0, 1)
                    return if (read == 1) singleByte[0].toInt() and 0xFF else -1
                  }

                  override fun read(b: ByteArray): Int = read(b, 0, b.size)

                  override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                  ): Int {
                    if (off < 0 || len < 0 || off > b.size || len > b.size - off) {
                      throw IndexOutOfBoundsException("offset=$off, length=$len, bufferSize=${b.size}")
                    }
                    if (closed) return -1
                    if (len == 0) return 0

                    try {
                      val readBuffer =
                        if (off == 0 && len == b.size) {
                          b
                        } else {
                          // SMBJ reads up to the supplied array size, so the scratch array must
                          // exactly match the caller's requested length.
                          if (scratch.size != len) scratch = ByteArray(len)
                          scratch
                        }
                      val bytesRead = file.read(readBuffer, currentPosition)
                      if (bytesRead <= 0) {
                        return -1
                      } else {
                        if (readBuffer !== b) {
                          System.arraycopy(readBuffer, 0, b, off, bytesRead)
                        }
                        currentPosition += bytesRead
                        return bytesRead
                      }
                    } catch (error: Exception) {
                      throw IOException("SMB stream read failed", error)
                    }
                  }

                  // No available(): the default 0 plus BufferedInputStream's own count is right, and asking SMB for
                  // the file's length here cost a server round trip on every call (mpvRx f42c35cb).

                  override fun close() {
                    if (closed) return
                    closed = true
                    // Close only the per-request file handle. The DiskShare is the
                    // session-cached tree connect and is shared with concurrent range
                    // streams; closing it here triggers TREE_DISCONNECT and breaks any
                    // sibling stream that is still reading.
                    // Does not wait for the server's CLOSE reply, so tearing down a stream never blocks on a slow share.
                    runCatching { file.closeNoWait() }
                  }
                }

              BufferedInputStream(inputStream, SMB_STREAM_BUFFER_SIZE)
            } catch (e: Exception) {
              // See above: the cached DiskShare must not be closed here either.
              throw IOException("Failed to open SMB file", e)
            }
          }
        Result.success(result)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  override suspend fun getFileSize(path: String): Result<Long> =
    withContext(Dispatchers.IO) {
      try {
        val result =
          executeWithRetry {
            val sess = session ?: throw java.net.SocketException("Not connected")
            val diskShare =
              sess.connectShare(shareName) as? DiskShare
                ?: throw IOException("Configured SMB share is not a disk share")

            try {
              val file =
                diskShare.openFile(
                  parseNetworkPath(path).relative,
                  EnumSet.of(AccessMask.GENERIC_READ),
                  null,
                  // Read-only opens must not deny other writers: a file still being written on the server failed with a sharing violation (mpvRx c3708c23).
                  SMB2ShareAccess.ALL,
                  SMB2CreateDisposition.FILE_OPEN,
                  null,
                )
              file.use { checkVersion(path, it) }
            } catch (e: Exception) {
              throw IOException("Failed to get SMB file size", e)
            }
            // Do not close the session-cached DiskShare here: this size probe can run
            // while another range stream is still using the same tree connect.
          }
        Result.success(result)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  /** Credential-free origin URI. Authenticated playback must use the loopback proxy. */
  override suspend fun getFileUri(path: String): Result<Uri> =
    withContext(Dispatchers.IO) {
      try {
        val host = connection.host.trim().removePrefix("[").removeSuffix("]")
        val networkPath = parseNetworkPath(path)
        val uriPath = "/${configuredShareName()}${if (networkPath.isRoot) "" else networkPath.value}"
        val uri = URI("smb", null, host, connection.port, uriPath, null, null)
        Result.success(Uri.parse(uri.toASCIIString()))
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  private fun parseNetworkPath(path: String): NetworkPath {
    if (!path.startsWith("smb://", ignoreCase = true)) return NetworkPath.from(path)

    val afterAuthority = path.substring(6).substringAfter('/', missingDelimiterValue = "")
    val legacyShare = afterAuthority.substringBefore('/')
    val expectedShare = shareName.takeIf(String::isNotEmpty) ?: configuredShareName()
    require(legacyShare.equals(expectedShare, ignoreCase = true)) {
      "SMB path is outside the configured share"
    }
    return NetworkPath.from(afterAuthority.substringAfter('/', missingDelimiterValue = ""))
  }

  private fun configuredShareName(): String = connection.path.trim('/', '\\')

  private fun closeResources(
    smbSession: Session?,
    networkConnection: Connection?,
    client: SMBClient?,
  ) {
    runCatching { smbSession?.close() }
    runCatching { networkConnection?.close() }
    runCatching { client?.close() }
  }
}

/**
 * What identifies one version of an SMB file for the length of a playback: its file ID (a replaced file gets a new
 * one), its size and its write time. A file still being written only grows, which keeps every earlier range valid;
 * shrinking, a new ID or a rewrite that keeps the size means different bytes behind the same path.
 */
internal data class SmbFileVersion(
  val fileId: Long,
  val size: Long,
  val lastWriteMs: Long,
) {
  /** Same ID, and either it grew (a file still being written) or it is untouched: a same-size rewrite is a change. */
  fun stillSameFile(later: SmbFileVersion): Boolean =
    later.fileId == fileId && (later.size > size || (later.size == size && later.lastWriteMs == lastWriteMs))
}
