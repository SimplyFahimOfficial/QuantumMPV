/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.network.proxy

import android.util.Log
import com.quantummpv.app.data.network.client.NetworkClient
import com.quantummpv.app.data.network.client.NetworkMimeTypes
import com.quantummpv.app.domain.network.NetworkConnection
import com.quantummpv.app.domain.network.NetworkPath
import com.quantummpv.app.domain.network.encodeNetworkPathForUrl
import com.quantummpv.app.repository.NetworkRepository
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * A loopback-only authenticated-capability gateway for SMB, FTP, and WebDAV media.
 *
 * Callers keep using their logical [streamId] for unregistering, but it is never exposed on the
 * HTTP endpoint. Every registration gets a cryptographically random capability token. A token can
 * resolve sibling paths below the configured connection root so relative HLS manifests, segments,
 * keys, and maps keep working without embedding remote credentials in a URL.
 */
class NetworkStreamingProxy private constructor() :
  NanoHTTPD("127.0.0.1", 0),
  KoinComponent {
  companion object {
    private const val TAG = "NetworkStreamingProxy"
    private const val TOKEN_BYTES = 24
    private const val PROXY_OPERATION_TIMEOUT_SECONDS = 75L

    @Volatile
    private var instance: NetworkStreamingProxy? = null

    fun getInstance(): NetworkStreamingProxy =
      instance ?: synchronized(this) {
        instance ?: NetworkStreamingProxy().also {
          it.start()
          instance = it
        }
      }

    fun stopInstance() {
      synchronized(this) {
        instance?.let { proxy ->
          proxy.stop()
          proxy.cleanup()
          instance = null
        }
      }
    }
  }

  private class StreamInfo(
    val connectionId: Long,
    val primaryPath: NetworkPath,
    fileSize: Long,
    val primaryMimeType: String,
  ) {
    // Cache sizes for the primary media and sibling resources (HLS segments, keys, maps, etc.).
    // A seek can otherwise issue repeated serialized size probes before every range request.
    val failedSizeProbes: MutableSet<NetworkPath> = ConcurrentHashMap.newKeySet()
    val knownSizes = ConcurrentHashMap<NetworkPath, Long>().apply {
      if (fileSize >= 0L) put(primaryPath, fileSize)
    }
    val clientMutex = Mutex()

    /** Set on unregistration: a request still in flight must not reconnect an orphan session (mpvRx f42c35cb). */
    @Volatile
    var closed = false

    @Volatile
    var client: NetworkClient? = null
  }

  private class HeadResponse(
    status: Response.IStatus,
    mimeType: String,
    contentLength: Long,
  ) : Response(status, mimeType, ByteArrayInputStream(ByteArray(0)), contentLength)

  /** HEAD for a stream of unknown length: NanoHTTPD would otherwise send "Content-Length: -1". */
  private class UnknownLengthHeadResponse(
    mimeType: String,
  ) : Response(Response.Status.OK, mimeType, ByteArrayInputStream(ByteArray(0)), 0L) {
    override fun sendContentLengthHeaderIfNotAlreadyPresent(
      pw: java.io.PrintWriter,
      defaultSize: Long,
    ): Long = 0L
  }

  private val repository by inject<NetworkRepository>()
  private val random = SecureRandom()
  private val proxyJob = SupervisorJob()
  private val proxyScope = CoroutineScope(Dispatchers.IO + proxyJob)
  private val tokenByRegistration = ConcurrentHashMap<String, String>()
  private val streamsByToken = ConcurrentHashMap<String, StreamInfo>()
  private val closingStreams = ConcurrentHashMap.newKeySet<StreamInfo>()

  /** Registers a caller-owned logical stream and returns a credential-free loopback URL. */
  @Synchronized
  fun registerStream(
    streamId: String,
    connection: NetworkConnection,
    filePath: String,
    fileSize: Long = -1L,
    mimeType: String = "video/mp4",
  ): String =
    registerStream(
      streamId = streamId,
      connectionId = connection.id,
      filePath = filePath,
      fileSize = fileSize,
      mimeType = mimeType,
    )

  /** Registers a stream by saved connection id without exposing or loading its credentials. */
  @Synchronized
  fun registerStream(
    streamId: String,
    connectionId: Long,
    filePath: String,
    fileSize: Long = -1L,
    mimeType: String = "video/mp4",
  ): String {
    require(connectionId > 0L) { "A saved network connection is required for proxy streaming" }
    require(fileSize >= -1L) { "File size must be -1 (unknown) or non-negative" }

    val path = NetworkPath.from(filePath)
    val token = generateToken()
    val streamInfo =
      StreamInfo(
        connectionId = connectionId,
        primaryPath = path,
        fileSize = fileSize,
        primaryMimeType = sanitizeMimeType(mimeType),
      )

    streamsByToken[token] = streamInfo
    tokenByRegistration.put(streamId, token)?.let { previousToken ->
      // Like unregisterStream: a range request still in flight on the replaced stream must not reconnect it.
      streamsByToken.remove(previousToken)?.let { replaced ->
        replaced.closed = true
        closeAsync(replaced)
      }
    }

    val route = "/$token${path.value}"
    return "http://127.0.0.1:$listeningPort${encodeNetworkPathForUrl(route)}"
  }

  /** Unregisters the logical ID supplied to [registerStream]. */
  @Synchronized
  fun unregisterStream(streamId: String) {
    val token = tokenByRegistration.remove(streamId) ?: return
    streamsByToken.remove(token)?.let { streamInfo ->
      streamInfo.closed = true
      closeAsync(streamInfo)
    }
  }

  override fun serve(session: IHTTPSession): Response {
    val headOnly = session.method == Method.HEAD
    val route = parseRoute(session.uri) ?: return notFound(headOnly)
    val streamInfo = streamsByToken[route.token] ?: return notFound(headOnly)
    val requestedPath = route.path ?: streamInfo.primaryPath

    if (session.method != Method.GET && session.method != Method.HEAD) {
      return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "Method not allowed")
        .apply { addHeader("Allow", "GET, HEAD") }
    }

    return try {
      val rangeHeader = session.headers["range"]
      val response =
        if (rangeHeader == null) {
          handleFullRequest(headOnly, streamInfo, requestedPath)
        } else {
          handleRangeRequest(headOnly, streamInfo, requestedPath, rangeHeader)
        }
      // NanoHTTPD keeps a fixed-length socket alive even when the upstream body ends short,
      // leaving the player waiting forever for the missing bytes. Closing per response turns
      // that into a visible disconnect that mpv's reconnect logic recovers from.
      response.addHeader("Connection", "close")
      response
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (error: Exception) {
      // Do not include remote URLs, paths, credentials, or exception messages in logs/responses.
      Log.e(TAG, "Proxy request failed (${error::class.java.simpleName})")
      textResponse(Response.Status.INTERNAL_ERROR, "Upstream stream failed", headOnly)
    }
  }

  private fun handleRangeRequest(
    headOnly: Boolean,
    streamInfo: StreamInfo,
    path: NetworkPath,
    rangeHeader: String,
  ): Response {
    // A failed size probe still serves a GET from the start unseekable, as a plain GET does; the stream open
    // itself fails if the resource is really gone. HEAD and other offsets need a known answer.
    val fileSize =
      getFileSize(streamInfo, path)
        ?: if (!headOnly && HttpByteRange.startsAtZero(rangeHeader)) -1L else return upstreamFailure(headOnly)
    // Unknown length (a DLNA live channel): no seeking, so only "bytes=0-" is served, as the whole stream.
    if (fileSize < 0L) {
      return if (HttpByteRange.startsAtZero(rangeHeader)) unknownLengthResponse(headOnly, streamInfo, path) else rangeNotSatisfiable(-1L)
    }
    val range = HttpByteRange.parse(rangeHeader, fileSize) ?: return rangeNotSatisfiable(fileSize)
    val mimeType = mimeTypeFor(streamInfo, path)

    val response =
      if (headOnly) {
        HeadResponse(Response.Status.PARTIAL_CONTENT, mimeType, range.length)
      } else {
        val inputStream = getStream(streamInfo, path, range.start)
          ?: return upstreamFailure(headOnly)
        newFixedLengthResponse(
          Response.Status.PARTIAL_CONTENT,
          mimeType,
          inputStream,
          range.length,
        )
      }

    response.addHeader("Accept-Ranges", "bytes")
    response.addHeader("Content-Range", "bytes ${range.start}-${range.endInclusive}/$fileSize")
    return response
  }

  private fun handleFullRequest(
    headOnly: Boolean,
    streamInfo: StreamInfo,
    path: NetworkPath,
  ): Response {
    // A failed size probe still streams a plain GET, as before; only HEAD needs a known answer.
    val fileSize = getFileSize(streamInfo, path) ?: if (headOnly) return upstreamFailure(headOnly) else -1L
    val mimeType = mimeTypeFor(streamInfo, path)

    if (fileSize < 0L) return unknownLengthResponse(headOnly, streamInfo, path)
    if (headOnly) {
      return HeadResponse(Response.Status.OK, mimeType, fileSize).apply {
        addHeader("Accept-Ranges", "bytes")
      }
    }
    if (fileSize == 0L) {
      return emptyResponse(Response.Status.OK, mimeType).apply { addHeader("Accept-Ranges", "bytes") }
    }

    val inputStream = getStream(streamInfo, path, 0L) ?: return upstreamFailure(headOnly)
    return newFixedLengthResponse(Response.Status.OK, mimeType, inputStream, fileSize).apply {
      addHeader("Accept-Ranges", "bytes")
    }
  }

  /** A chunked 200 with no Accept-Ranges, so the player treats the stream as unseekable. */
  private fun unknownLengthResponse(
    headOnly: Boolean,
    streamInfo: StreamInfo,
    path: NetworkPath,
  ): Response {
    val mimeType = mimeTypeFor(streamInfo, path)
    if (headOnly) return UnknownLengthHeadResponse(mimeType)
    val inputStream = getStream(streamInfo, path, 0L) ?: return upstreamFailure(headOnly)
    return newChunkedResponse(Response.Status.OK, mimeType, inputStream)
  }

  /** The size, -1 when the server reports none (a live stream), or null when the probe failed. */
  private fun getFileSize(
    streamInfo: StreamInfo,
    path: NetworkPath,
  ): Long? {
    streamInfo.knownSizes[path]?.let { return it }
    // A server that rejected the probe once is not asked again for every range of the same stream.
    if (path in streamInfo.failedSizeProbes) return null

    val probe = awaitProxyIo { withConnectedClient(streamInfo) { client -> client.getFileSize(path.value) } }
    val discovered =
      probe.getOrNull() ?: run {
        // Only a definite answer is remembered; a stalled or cancelled probe may succeed on the next range.
        if (!isTransientProbeFailure(probe.exceptionOrNull())) streamInfo.failedSizeProbes += path
        return null
      }

    if (discovered >= 0L) {
      streamInfo.knownSizes.putIfAbsent(path, discovered)
    }
    return discovered
  }

  private fun getStream(
    streamInfo: StreamInfo,
    path: NetworkPath,
    offset: Long,
  ): InputStream? =
    awaitProxyIo {
      withConnectedClient(streamInfo) { client -> client.getFileStream(path.value, offset) }
    }.getOrNull()

  /**
   * NanoHTTPD's serve API is synchronous, but upstream clients are suspend-based. Do not use
   * runBlocking here: it installs a nested coroutine event loop on every range request and can
   * amplify thread contention under rapid seeks. Dispatch the suspend work onto the proxy's bounded
   * IO scope and wait only for the result, with a hard timeout and cancellation.
   */
  private fun <T> awaitProxyIo(operation: suspend () -> Result<T>): Result<T> {
    val result = AtomicReference<Result<T>?>(null)
    val latch = CountDownLatch(1)
    val job =
      proxyScope.launch {
        try {
          result.set(operation())
        } catch (cancellation: CancellationException) {
          result.set(Result.failure(cancellation))
        } catch (error: Exception) {
          result.set(Result.failure(error))
        } finally {
          latch.countDown()
        }
      }

    // An abandoned operation can still complete and hand back an open stream; close it so a
    // slow server can't permanently eat one of its own connection slots per timed-out request.
    fun discardLateResult() {
      job.invokeOnCompletion {
        (result.get()?.getOrNull() as? InputStream)?.let { stream -> runCatching(stream::close) }
      }
      job.cancel()
    }

    return try {
      if (!latch.await(PROXY_OPERATION_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        discardLateResult()
        Result.failure(java.io.InterruptedIOException("Upstream proxy operation timed out"))
      } else {
        result.get() ?: Result.failure(IOException("Upstream proxy operation produced no result"))
      }
    } catch (interrupted: InterruptedException) {
      discardLateResult()
      Thread.currentThread().interrupt()
      Result.failure(interrupted)
    }
  }

  private suspend fun <T> withConnectedClient(
    streamInfo: StreamInfo,
    operation: suspend (NetworkClient) -> Result<T>,
  ): Result<T> =
    streamInfo.clientMutex.withLock {
      // close() takes this lock too, so once it has run nothing can open a new session here.
      if (streamInfo.closed) return@withLock Result.failure(IOException("Network stream is no longer registered"))
      var client = streamInfo.client
      if (client == null) {
        val candidate =
          repository.createClient(streamInfo.connectionId).getOrElse { error ->
            Log.w(TAG, "Upstream client creation failed (${error::class.java.simpleName})")
            return@withLock Result.failure(error)
          }
        try {
          candidate.pinFileVersions()
          candidate.connect().getOrThrow()
          streamInfo.client = candidate
          client = candidate
        } catch (cancellation: CancellationException) {
          runCatching { candidate.disconnect() }
          throw cancellation
        } catch (error: Exception) {
          Log.w(TAG, "Upstream connect failed (${error::class.java.simpleName})")
          runCatching { candidate.disconnect() }
          return@withLock Result.failure(error)
        }
      } else {
        val existingClient = client
        if (!existingClient.isConnected()) {
          try {
            existingClient.connect().getOrThrow()
          } catch (cancellation: CancellationException) {
            throw cancellation
          } catch (error: Exception) {
            Log.w(TAG, "Upstream reconnect failed (${error::class.java.simpleName})")
            streamInfo.client = null
            runCatching { existingClient.disconnect() }
            return@withLock Result.failure(error)
          }
        }
      }

      val result = operation(client)
      result.exceptionOrNull()?.let { error ->
        if (error is CancellationException) throw error
        // Client error messages are app-constructed (HTTP status etc.) and carry no URLs/credentials.
        Log.w(TAG, "Upstream operation failed (${error::class.java.simpleName}: ${error.message})")
        // A dead session would otherwise be reused forever; evict it so the next request
        // reconnects instead of failing every range request until the stream is re-registered.
        val activeClient = streamInfo.client
        if (activeClient != null && !activeClient.isConnected()) {
          streamInfo.client = null
          runCatching { activeClient.disconnect() }
        }
      }
      result
    }

  private data class Route(
    val token: String,
    val path: NetworkPath?,
  )

  private fun parseRoute(uri: String): Route? {
    val withoutLeadingSlash = uri.removePrefix("/")
    val token = withoutLeadingSlash.substringBefore('/').takeIf(String::isNotBlank) ?: return null
    val pathText = withoutLeadingSlash.substringAfter('/', missingDelimiterValue = "")
    val path =
      if (pathText.isBlank()) {
        null
      } else {
        runCatching { NetworkPath.from(pathText) }.getOrNull() ?: return null
      }
    return Route(token, path)
  }

  private fun getKnownRegistrationMime(
    streamInfo: StreamInfo,
    path: NetworkPath,
  ): String? = streamInfo.primaryMimeType.takeIf { path == streamInfo.primaryPath }

  private fun mimeTypeFor(
    streamInfo: StreamInfo,
    path: NetworkPath,
  ): String =
    getKnownRegistrationMime(streamInfo, path)
      ?: NetworkMimeTypes.forFileName(path.relative)
      ?: "application/octet-stream"

  private fun sanitizeMimeType(value: String): String =
    value.takeIf { it.matches(Regex("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+*-]+")) }
      ?: "application/octet-stream"

  private fun generateToken(): String {
    var token: String
    do {
      val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
      token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    } while (streamsByToken.containsKey(token))
    return token
  }

  private fun emptyResponse(
    status: Response.IStatus,
    mimeType: String,
  ): Response = newFixedLengthResponse(status, mimeType, ByteArrayInputStream(ByteArray(0)), 0L)

  private fun rangeNotSatisfiable(fileSize: Long): Response =
    emptyResponse(Response.Status.RANGE_NOT_SATISFIABLE, "application/octet-stream").apply {
      // An unknown length has no valid "bytes */length" form, so the header is left out.
      if (fileSize >= 0L) {
        addHeader("Content-Range", "bytes */$fileSize")
        addHeader("Accept-Ranges", "bytes")
      }
    }

  private fun notFound(headOnly: Boolean): Response =
    textResponse(Response.Status.NOT_FOUND, "Stream not found", headOnly)

  private fun upstreamFailure(headOnly: Boolean): Response =
    textResponse(Response.Status.SERVICE_UNAVAILABLE, "Upstream stream failed", headOnly)

  private fun textResponse(
    status: Response.IStatus,
    message: String,
    headOnly: Boolean,
  ): Response =
    if (headOnly) {
      HeadResponse(status, MIME_PLAINTEXT, message.toByteArray(Charsets.UTF_8).size.toLong())
    } else {
      newFixedLengthResponse(status, MIME_PLAINTEXT, message)
    }

  private fun closeAsync(streamInfo: StreamInfo) {
    if (!closingStreams.add(streamInfo)) return
    proxyScope.launch {
      try {
        close(streamInfo)
      } finally {
        closingStreams.remove(streamInfo)
      }
    }
  }

  private suspend fun close(streamInfo: StreamInfo) =
    withContext(NonCancellable) {
      streamInfo.clientMutex.withLock {
        val client = streamInfo.client
        streamInfo.client = null
        runCatching { client?.disconnect() }
      }
    }

  private fun cleanup() {
    val streams =
      synchronized(this) {
        tokenByRegistration.clear()
        (streamsByToken.values + closingStreams).distinct().also {
          it.forEach { stream -> stream.closed = true }
          streamsByToken.clear()
          closingStreams.clear()
        }
      }

    proxyScope.launch {
      streams.forEach { close(it) }
      proxyScope.cancel()
    }
  }
}

/**
 * Timeouts (the proxy's own and socket ones), a dropping network (socket errors, failed lookups), interruption and
 * cancellation say nothing about the server's answer.
 */
internal fun isTransientProbeFailure(error: Throwable?): Boolean =
  // Clients wrap the cause (SmbClient: "Failed to get SMB file size"), so the whole chain is examined.
  generateSequence(error) { it.cause }.take(8).any(::isTransientCause)

private fun isTransientCause(error: Throwable?): Boolean =
  error is java.io.InterruptedIOException ||
    error is java.net.SocketException ||
    error is java.net.UnknownHostException ||
    error is InterruptedException ||
    error is kotlinx.coroutines.CancellationException ||
    (error is com.quantummpv.app.data.network.client.DlnaProbeHttpException && isBusyHttpStatus(error.code))

/** 408, 425, 429 and server errors other than 501/505 are a busy or restarting server, not a refusal to answer. */
private fun isBusyHttpStatus(code: Int): Boolean = code == 408 || code == 425 || code == 429 || (code in 500..599 && code != 501 && code != 505)
