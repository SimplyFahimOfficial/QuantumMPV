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
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/**
 * Loopback relay that lets libmpv play SHOUTcast v1 radio.
 *
 * SHOUTcast v1 answers with the status line `ICY 200 OK` instead of `HTTP/1.x 200 OK`. FFmpeg 9's
 * HTTP client rejects that as a malformed status line, so mpv cannot open these mounts at all. mpv
 * requests the stream from this relay instead. The relay forwards mpv's request to the registered
 * origin (only Host and Connection are replaced), rewrites the `ICY` status line to `HTTP/1.0`, and
 * passes every other byte through untouched, so icy-metaint titles and audio reach FFmpeg as sent.
 *
 * Security model, matching [NetworkStreamingProxy]: the socket is bound to 127.0.0.1 only, every
 * registration gets an unguessable SecureRandom capability token, and a token only ever relays the
 * origin fixed at registration time; the request path after the token is ignored. Redirects are not
 * followed by the relay, and a redirect to anything but an absolute http(s) URL is refused.
 */
object IcyCompatibilityProxy {
  private const val TAG = "IcyCompatibilityProxy"
  private const val CONNECT_TIMEOUT_MS = 15_000
  private const val REQUEST_TIMEOUT_MS = 15_000

  // A live mount never pauses for this long; a silent origin is dropped so mpv's reconnect logic
  // can open a fresh connection through the relay.
  private const val ORIGIN_READ_TIMEOUT_MS = 30_000
  private const val MAX_HEAD_BYTES = 16 * 1024
  private const val MAX_LINE_BYTES = 8 * 1024
  private const val MAX_CONNECTIONS = 16
  private const val RELAY_BUFFER_BYTES = 16 * 1024
  private const val TOKEN_BYTES = 24
  private const val HEX_DIGITS = "0123456789ABCDEF"
  private val loopbackAddress: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
  private val hostNamePattern = Regex("[A-Za-z0-9._-]+")
  private val ipv6Pattern = Regex("[0-9A-Fa-f:.]+")
  private val strippedRequestHeaders = setOf("host", "connection", "proxy-connection", "keep-alive")

  internal data class Origin(
    val host: String,
    val port: Int,
    /** Escaped origin-form request target: the path plus an optional query. */
    val requestTarget: String,
    val hostHeader: String,
  )

  private class Route(
    val origin: Origin,
  ) {
    val connections: MutableSet<Socket> = ConcurrentHashMap.newKeySet()

    @Volatile
    var closed = false

    /** Tracks [socket] for unregister; false when the route was already unregistered. */
    fun track(socket: Socket): Boolean {
      connections += socket
      return !closed
    }

    fun close() {
      closed = true
      connections.forEach { socket -> runCatching { socket.close() } }
    }
  }

  private val routes = ConcurrentHashMap<String, Route>()
  private val streamTokens = ConcurrentHashMap<String, String>()
  private val random = SecureRandom()
  private val connectionSlots = Semaphore(MAX_CONNECTIONS)
  private var serverSocket: ServerSocket? = null

  /**
   * Returns a loopback URL that relays [sourceUrl], or null when [sourceUrl] is not a plain
   * credential-free `http://` URL the relay can serve, in which case mpv should open it directly.
   */
  @Synchronized
  fun register(
    streamId: String,
    sourceUrl: String,
  ): String? {
    val origin = parseOrigin(sourceUrl) ?: return null
    dropRoute(streamId)
    val port = ensureStarted() ?: return null
    val token = newToken()
    routes[token] = Route(origin)
    streamTokens[streamId] = token
    // Keep the original path after the token so mpv derives the same file name as before.
    return "http://127.0.0.1:$port/$token${origin.requestTarget}"
  }

  /** Forgets [streamId] and drops its live connections, so an old mount stops downloading at once. */
  @Synchronized
  fun unregister(streamId: String) {
    dropRoute(streamId)
    if (routes.isEmpty()) stopServer()
  }

  private fun dropRoute(streamId: String) {
    val token = streamTokens.remove(streamId) ?: return
    routes.remove(token)?.close()
  }

  private fun ensureStarted(): Int? {
    serverSocket?.takeIf { !it.isClosed }?.let { return it.localPort }
    return try {
      val server = ServerSocket(0, MAX_CONNECTIONS, loopbackAddress)
      serverSocket = server
      thread(name = "IcyRelayAccept", isDaemon = true) { acceptLoop(server) }
      server.localPort
    } catch (error: IOException) {
      Log.e(TAG, "Could not start the ICY relay (${error::class.java.simpleName})")
      null
    }
  }

  private fun stopServer() {
    serverSocket?.let { server -> runCatching { server.close() } }
    serverSocket = null
  }

  private fun acceptLoop(server: ServerSocket) {
    while (!server.isClosed) {
      val client =
        try {
          server.accept()
        } catch (error: IOException) {
          if (!server.isClosed) Log.w(TAG, "ICY relay stopped accepting (${error::class.java.simpleName})")
          break
        }
      if (!connectionSlots.tryAcquire()) {
        runCatching { client.close() }
        continue
      }
      thread(name = "IcyRelay", isDaemon = true) {
        try {
          serve(client)
        } finally {
          connectionSlots.release()
        }
      }
    }
    runCatching { server.close() }
  }

  private fun serve(client: Socket) {
    var route: Route? = null
    try {
      client.soTimeout = REQUEST_TIMEOUT_MS
      client.tcpNoDelay = true
      val clientOutput = client.getOutputStream()
      val head =
        readHead(BufferedInputStream(client.getInputStream()), REQUEST_TIMEOUT_MS)
          ?: return respond(clientOutput, "400 Bad Request")
      val lines = String(head, Charsets.ISO_8859_1).split("\r\n", "\n")
      val requestLine = lines.first().split(' ')
      if (requestLine.size != 3 || !requestLine[2].startsWith("HTTP/1.")) {
        return respond(clientOutput, "400 Bad Request")
      }
      if (requestLine[0] != "GET" && requestLine[0] != "HEAD") return respond(clientOutput, "405 Method Not Allowed")
      val token =
        requestLine[1]
          .removePrefix("/")
          .substringBefore('/')
          .substringBefore('?')
      val activeRoute = routes[token] ?: return respond(clientOutput, "404 Not Found")
      route = activeRoute
      if (!activeRoute.track(client)) return
      val origin = activeRoute.origin

      Socket().use { upstream ->
        if (!activeRoute.track(upstream)) return
        try {
          try {
            upstream.connect(InetSocketAddress(origin.host, origin.port), CONNECT_TIMEOUT_MS)
          } catch (error: IOException) {
            // Never log the origin URL: its query can carry listener tokens.
            Log.w(TAG, "Radio origin unreachable (${error::class.java.simpleName})")
            return respond(clientOutput, "502 Bad Gateway")
          }
          upstream.soTimeout = ORIGIN_READ_TIMEOUT_MS
          upstream.tcpNoDelay = true
          val request = buildOriginRequest(requestLine[0], requestLine[2], lines.drop(1), origin)
          upstream.getOutputStream().apply {
            write(request.toByteArray(Charsets.ISO_8859_1))
            flush()
          }
          relayResponse(BufferedInputStream(upstream.getInputStream(), RELAY_BUFFER_BYTES), clientOutput)
        } finally {
          activeRoute.connections -= upstream
        }
      }
    } catch (_: IOException) {
      // mpv closed the connection (stop, track change or reconnect), the origin dropped it, or a
      // socket timed out.
    } finally {
      route?.connections?.remove(client)
      runCatching { client.close() }
    }
  }

  /**
   * Reads a message head up to and including its blank line. Returns null on EOF, when [timeoutMs]
   * elapses, or when the head or one of its lines exceeds the size caps.
   */
  internal fun readHead(
    input: InputStream,
    timeoutMs: Int,
  ): ByteArray? {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000L
    val head = ByteArrayOutputStream()
    var lineBytes = 0
    var lastBytes = 0
    while (head.size() < MAX_HEAD_BYTES && System.nanoTime() < deadline) {
      val byte = input.read()
      if (byte < 0) return null
      head.write(byte)
      lastBytes = (lastBytes shl 8) or byte
      if (lastBytes == 0x0D0A0D0A || (lastBytes and 0xFFFF) == 0x0A0A) return head.toByteArray()
      lineBytes = if (byte == '\n'.code) 0 else lineBytes + 1
      if (lineBytes > MAX_LINE_BYTES) return null
    }
    return null
  }

  /** mpv's request for the origin: its own headers, with Host and Connection pointing at the origin. */
  internal fun buildOriginRequest(
    method: String,
    version: String,
    headerLines: List<String>,
    origin: Origin,
  ): String =
    buildString {
      append(method).append(' ').append(origin.requestTarget).append(' ').append(version).append("\r\n")
      for (line in headerLines) {
        if (line.isBlank() || ':' !in line || '\r' in line) continue
        if (line.substringBefore(':').trim().lowercase() in strippedRequestHeaders) continue
        append(line).append("\r\n")
      }
      append("Host: ").append(origin.hostHeader).append("\r\n")
      // One request per connection: the relay never parses a second request on the same socket.
      append("Connection: close\r\n")
      append("\r\n")
    }

  private fun relayResponse(
    origin: InputStream,
    client: OutputStream,
  ) {
    val head = readHead(origin, ORIGIN_READ_TIMEOUT_MS) ?: return respond(client, "502 Bad Gateway")
    val rewritten = rewriteResponseHead(head) ?: return respond(client, "502 Bad Gateway")
    client.write(rewritten)
    client.flush()

    val buffer = ByteArray(RELAY_BUFFER_BYTES)
    while (true) {
      val count = origin.read(buffer)
      if (count < 0) break
      client.write(buffer, 0, count)
    }
    client.flush()
  }

  /**
   * `ICY 200 OK` becomes `HTTP/1.0 200 OK`; every other byte of the head is kept. Returns null for a
   * head that is not an ICY/HTTP/1.x response, or a redirect whose Location is not an absolute
   * http(s) URL. Relative redirects are refused too: FFmpeg would resolve them against the relay.
   */
  internal fun rewriteResponseHead(head: ByteArray): ByteArray? {
    val text = String(head, Charsets.ISO_8859_1)
    val statusEnd = text.indexOf('\n').takeIf { it >= 0 } ?: return null
    val status = text.substring(0, statusEnd).trimEnd('\r').split(' ', limit = 3)
    val isIcy = status[0].equals("ICY", ignoreCase = true)
    if (!isIcy && !status[0].startsWith("HTTP/1.")) return null
    val code = status.getOrNull(1)?.toIntOrNull()?.takeIf { it in 100..599 } ?: return null
    if (code in 300..399) {
      val location =
        text
          .substring(statusEnd + 1)
          .split("\r\n", "\n")
          .firstOrNull { it.substringBefore(':').trim().equals("Location", ignoreCase = true) }
          ?.substringAfter(':')
          ?.trim()
      if (location != null &&
        !location.startsWith("http://", ignoreCase = true) &&
        !location.startsWith("https://", ignoreCase = true)
      ) {
        return null
      }
    }
    if (!isIcy) return head
    return ("HTTP/1.0" + text.substring("ICY".length)).toByteArray(Charsets.ISO_8859_1)
  }

  private fun respond(
    output: OutputStream,
    status: String,
  ) {
    runCatching {
      val response = "HTTP/1.0 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
      output.write(response.toByteArray(Charsets.ISO_8859_1))
      output.flush()
    }
  }

  /** Splits a plain `http://` URL into the origin address and its escaped request target. */
  internal fun parseOrigin(sourceUrl: String): Origin? {
    val url = sourceUrl.trim()
    if (!url.startsWith("http://", ignoreCase = true)) return null
    val remainder = url.substring("http://".length)
    val authorityEnd =
      remainder
        .indexOfFirst { it == '/' || it == '?' || it == '#' }
        .let { index -> if (index < 0) remainder.length else index }
    val authority = remainder.substring(0, authorityEnd)
    // URL credentials would be lost on the loopback hop; mpv keeps opening such URLs itself.
    if (authority.isEmpty() || '@' in authority) return null

    val host: String
    val portText: String
    if (authority.startsWith('[')) {
      val close = authority.indexOf(']')
      if (close < 0) return null
      host = authority.substring(1, close)
      if (!ipv6Pattern.matches(host)) return null
      val afterHost = authority.substring(close + 1)
      if (afterHost.isNotEmpty() && !afterHost.startsWith(':')) return null
      portText = afterHost.removePrefix(":")
    } else {
      host = authority.substringBefore(':')
      if (!hostNamePattern.matches(host)) return null
      portText = authority.substringAfter(':', "")
    }
    val port = if (portText.isEmpty()) 80 else portText.toIntOrNull() ?: return null
    if (port !in 1..65535) return null

    val target = remainder.substring(authorityEnd).substringBefore('#')
    val requestTarget = escapeRequestTarget(if (target.isEmpty() || target.startsWith('?')) "/$target" else target)
    val hostHeader = (if (':' in host) "[$host]" else host) + (if (port == 80) "" else ":$port")
    return Origin(host = host, port = port, requestTarget = requestTarget, hostHeader = hostHeader)
  }

  /** Percent-encodes bytes that cannot appear in a request line, like FFmpeg's own HTTP client. */
  private fun escapeRequestTarget(target: String): String {
    val bytes = target.toByteArray(Charsets.UTF_8)
    val escaped = StringBuilder(bytes.size)
    var index = 0
    while (index < bytes.size) {
      val value = bytes[index].toInt() and 0xFF
      val isPercentEscape =
        value == '%'.code &&
          index + 2 < bytes.size &&
          isHexDigit(bytes[index + 1]) &&
          isHexDigit(bytes[index + 2])
      if (isPercentEscape) {
        escaped.append(String(bytes, index, 3, Charsets.ISO_8859_1))
        index += 3
        continue
      }
      if (value <= 0x20 || value >= 0x7F || value.toChar() in "\"%<>\\^`{}|") {
        escaped.append('%').append(HEX_DIGITS[value shr 4]).append(HEX_DIGITS[value and 0x0F])
      } else {
        escaped.append(value.toChar())
      }
      index++
    }
    return escaped.toString()
  }

  private fun isHexDigit(byte: Byte): Boolean =
    byte.toInt().toChar().let { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

  private fun newToken(): String {
    val bytes = ByteArray(TOKEN_BYTES)
    random.nextBytes(bytes)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
  }
}
