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
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.quantummpv.app.domain.network.NetworkConnection
import com.quantummpv.app.domain.network.NetworkFile
import com.quantummpv.app.domain.network.NetworkPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class SftpClient(
  private val connection: NetworkConnection,
  private val knownHosts: SftpKnownHosts,
) : NetworkClient {
  companion object {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val SERVER_ALIVE_INTERVAL_MS = 15_000

    // Every SFTP channel is one SSH session on the connection, and OpenSSH refuses more than
    // MaxSessions (10 by default). Rapid seeking opened a channel per range request until the
    // server refused new ones; past this many, a request waits for a channel to be released.
    private const val MAX_OPEN_CHANNELS = 8
  }

  // One pool per session: streams left open by a failed session must not starve its replacement.
  @Volatile
  private var channelSlots = Semaphore(MAX_OPEN_CHANNELS, true)

  private fun acquireChannelSlot(slots: Semaphore) {
    if (!slots.tryAcquire(CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)) {
      throw IOException("No SFTP channel became available")
    }
  }

  @Volatile
  private var session: Session? = null

  override suspend fun connect(): Result<Unit> =
    withContext(Dispatchers.IO) {
      try {
        val host = connection.host.trim().removePrefix("[").removeSuffix("]")
        val username = if (connection.isAnonymous) "anonymous" else connection.username
        val candidateSlots = Semaphore(MAX_OPEN_CHANNELS, true)
        val candidate = JSch().getSession(username, host, connection.port)
        // Only a host key the user has confirmed is accepted. JSch checks it during key exchange,
        // before any authentication, so a spoofed server never receives the password.
        val hostKeys = StrictSftpHostKeyRepository(SftpHostKeyFormat.hostPort(host, connection.port), knownHosts)
        candidate.hostKeyRepository = hostKeys
        candidate.setConfig("StrictHostKeyChecking", "yes")
        // Skipping GSSAPI avoids a long Kerberos negotiation stall against plain SSH servers.
        candidate.setConfig("PreferredAuthentications", "publickey,keyboard-interactive,password")
        val password = if (connection.isAnonymous) "" else connection.password
        candidate.setPassword(password.toByteArray(Charsets.UTF_8))
        candidate.serverAliveInterval = SERVER_ALIVE_INTERVAL_MS
        try {
          candidate.connect(CONNECT_TIMEOUT_MS)
        } catch (error: JSchException) {
          hostKeys.rejection?.let { throw SftpHostKeyException(it) }
          throw error
        }

        try {
          withChannel(candidate, candidateSlots) { channel ->
            val attrs = channel.stat(remotePath(NetworkPath.from("")))
            if (!attrs.isDir) throw IOException("SFTP base path is not a directory")
          }
        } catch (error: Exception) {
          runCatching { candidate.disconnect() }
          throw error
        }

        session?.let { previous -> runCatching { previous.disconnect() } }
        channelSlots = candidateSlots
        session = candidate
        Result.success(Unit)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  override suspend fun disconnect() {
    withContext(Dispatchers.IO) {
      val active = session
      session = null
      runCatching { active?.disconnect() }
    }
  }

  override fun isConnected(): Boolean = session?.isConnected == true

  override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
    withContext(Dispatchers.IO) {
      try {
        val activeSession = requireSession()
        val slots = channelSlots
        val directory = NetworkPath.from(path)
        val files =
          runInterruptible {
            withChannel(activeSession, slots) { channel ->
              channel
                .ls(remotePath(directory))
                .filterIsInstance<ChannelSftp.LsEntry>()
                .filter { it.filename != "." && it.filename != ".." }
                .mapNotNull { entry -> toNetworkFile(channel, directory, entry) }
            }
          }
        Result.success(files)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  override suspend fun getFileSize(path: String): Result<Long> =
    withContext(Dispatchers.IO) {
      try {
        val activeSession = requireSession()
        val slots = channelSlots
        val size =
          runInterruptible {
            withChannel(activeSession, slots) { channel ->
              val attrs = channel.stat(remotePath(NetworkPath.from(path)))
              if (attrs.isDir) throw IOException("File not found or is a directory")
              attrs.size
            }
          }
        Result.success(size)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  override suspend fun getFileStream(
    path: String,
    offset: Long,
  ): Result<InputStream> =
    withContext(Dispatchers.IO) {
      require(offset >= 0L) { "Stream offset must not be negative" }
      val slots = channelSlots
      var channelToClose: ChannelSftp? = null
      var slotHeld = false
      // Only the semaphore wait is interruptible: channel.connect and get block on a plain socket.
      // So a cancelled open can still finish and build the stream, which must then be closed here.
      var openedStream: SftpChannelStream? = null
      try {
        val activeSession = requireSession()
        val stream =
          runInterruptible {
            acquireChannelSlot(slots)
            slotHeld = true
            // Concurrent range streams must not share one channel: ChannelSftp serializes its
            // request pipeline, so each stream owns a channel that lives until the stream closes.
            val channel = activeSession.openChannel("sftp") as ChannelSftp
            channelToClose = channel
            channel.connect(CONNECT_TIMEOUT_MS)
            val rawStream = channel.get(remotePath(NetworkPath.from(path)), null, offset)
            SftpChannelStream(rawStream, disconnect = { channel.disconnect() }, release = { slots.release() })
              .also {
                openedStream = it
                channelToClose = null
                slotHeld = false
              }
          }
        Result.success(stream)
      } catch (cancellation: CancellationException) {
        releaseFailedOpen(slots, channelToClose, slotHeld, openedStream)
        throw cancellation
      } catch (error: Exception) {
        releaseFailedOpen(slots, channelToClose, slotHeld, openedStream)
        Result.failure(error)
      }
    }

  private fun releaseFailedOpen(
    slots: Semaphore,
    channel: ChannelSftp?,
    slotHeld: Boolean,
    opened: SftpChannelStream?,
  ) {
    // close() is idempotent and releases the slot itself, so the slot is released once either way.
    if (opened != null) {
      opened.close()
      return
    }
    runCatching { channel?.disconnect() }
    if (slotHeld) slots.release()
  }

  /** Credential-free origin URI. Authenticated playback must use the loopback proxy. */
  override suspend fun getFileUri(path: String): Result<Uri> =
    withContext(Dispatchers.IO) {
      try {
        val host = connection.host.trim().removePrefix("[").removeSuffix("]")
        val uri = URI("sftp", null, host, connection.port, remotePath(NetworkPath.from(path)), null, null)
        Result.success(Uri.parse(uri.toASCIIString()))
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  private fun requireSession(): Session =
    session?.takeIf { it.isConnected } ?: throw IOException("Not connected")

  private inline fun <T> withChannel(
    session: Session,
    slots: Semaphore,
    block: (ChannelSftp) -> T,
  ): T {
    acquireChannelSlot(slots)
    try {
      val channel = session.openChannel("sftp") as ChannelSftp
      try {
        channel.connect(CONNECT_TIMEOUT_MS)
        return block(channel)
      } finally {
        runCatching { channel.disconnect() }
      }
    } finally {
      slots.release()
    }
  }

  private fun toNetworkFile(
    channel: ChannelSftp,
    directory: NetworkPath,
    entry: ChannelSftp.LsEntry,
  ): NetworkFile? =
    runCatching {
      val childPath = directory.child(entry.filename)
      // Resolve symlinks so linked directories browse as directories.
      val attrs =
        if (entry.attrs.isLink) {
          runCatching { channel.stat(remotePath(childPath)) }.getOrNull() ?: entry.attrs
        } else {
          entry.attrs
        }
      NetworkFile(
        name = entry.filename,
        path = childPath.value,
        isDirectory = attrs.isDir,
        size = attrs.size,
        lastModified = attrs.mTime * 1000L,
        mimeType = if (!attrs.isDir) NetworkMimeTypes.forFileName(entry.filename) else null,
        isLink = entry.attrs.isLink,
      )
    }.getOrNull()

  private fun remotePath(path: NetworkPath): String {
    val segments = NetworkPath.from(connection.path).segments + path.segments
    return if (segments.isEmpty()) "/" else "/${segments.joinToString("/")}"
  }
}

/**
 * A range stream that owns its SFTP channel and channel slot until it is closed. Closing ends the
 * channel without closing JSch's stream first: that close reads every reply still in flight and then
 * waits for the server to confirm the file close, with no timeout, so an abandoned seek stream could
 * block the next seek for good (mpvRx c3708c23). Ending the channel frees the server's file handle
 * and fails a read blocked on it.
 */
internal class SftpChannelStream(
  private val rawStream: InputStream,
  private val disconnect: () -> Unit,
  private val release: () -> Unit,
) : InputStream() {
  private val closed = AtomicBoolean(false)

  override fun read(): Int = if (closed.get()) -1 else rawStream.read()

  override fun read(b: ByteArray): Int = read(b, 0, b.size)

  override fun read(
    b: ByteArray,
    off: Int,
    len: Int,
  ): Int =
    when {
      len == 0 -> 0
      closed.get() -> -1
      else -> rawStream.read(b, off, len)
    }

  override fun available(): Int = if (closed.get()) 0 else rawStream.available()

  override fun close() {
    if (!closed.compareAndSet(false, true)) return
    runCatching { disconnect() }
    release()
  }
}
