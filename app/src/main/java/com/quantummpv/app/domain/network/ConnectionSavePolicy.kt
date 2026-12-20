/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.network

import com.quantummpv.app.data.network.client.SftpHostKeyException
import kotlinx.coroutines.CancellationException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

class DuplicateNetworkConnectionException(val existingId: Long) :
  Exception("A connection with the same target already exists")

enum class ConnectionFailureKind {
  AUTHENTICATION,
  HOST_KEY,
  UNREACHABLE,
  TIMEOUT,
  CANCELLED,
  DUPLICATE,
  OTHER,
}

object ConnectionSavePolicy {
  fun normalizePath(rawPath: String): String {
    val trimmed = rawPath.trim()
    if (trimmed.isEmpty()) return "/"
    val collapsed = trimmed.replace(Regex("/+"), "/")
    return if (collapsed.length > 1) collapsed.trimEnd('/').ifEmpty { "/" } else collapsed
  }

  fun targetKey(connection: NetworkConnection): String {
    val host = connection.host.trim().lowercase().trimEnd('/')
    val user = if (connection.isAnonymous) "" else connection.username.trim()
    return listOf(
      connection.protocol.name,
      host,
      connection.port.toString(),
      user,
      normalizePath(connection.path),
      if (connection.useHttps) "https" else "http",
    ).joinToString("|")
  }

  fun findDuplicate(
    existing: List<NetworkConnection>,
    candidate: NetworkConnection,
  ): NetworkConnection? {
    val key = targetKey(candidate)
    return existing.firstOrNull { it.id != candidate.id && targetKey(it) == key }
  }

  fun classify(error: Throwable): ConnectionFailureKind =
    when {
      error is CancellationException -> ConnectionFailureKind.CANCELLED
      error is DuplicateNetworkConnectionException -> ConnectionFailureKind.DUPLICATE
      error is SftpHostKeyException -> ConnectionFailureKind.HOST_KEY
      error is SocketTimeoutException || error is TimeoutException -> ConnectionFailureKind.TIMEOUT
      error is UnknownHostException || error is ConnectException || error is NoRouteToHostException ->
        ConnectionFailureKind.UNREACHABLE
      isAuthMessage(error.message) -> ConnectionFailureKind.AUTHENTICATION
      else -> ConnectionFailureKind.OTHER
    }

  private fun isAuthMessage(message: String?): Boolean {
    val text = message?.lowercase() ?: return false
    if (text.contains("host key")) return false
    return listOf("auth", "login", "password", "credential", "401", "403", "access denied").any { text.contains(it) }
  }

  fun redact(
    message: String,
    connection: NetworkConnection,
  ): String {
    var sanitized = message
    if (connection.password.isNotBlank()) {
      sanitized = sanitized.replace(connection.password, "***")
    }
    sanitized = sanitized.replace(Regex("([a-zA-Z][a-zA-Z0-9+.-]*://)[^/@\\s]+@"), "$1***@")
    return sanitized.take(240)
  }

  fun failureMessage(
    error: Throwable,
    connection: NetworkConnection,
  ): String {
    val kind = classify(error)
    val prefix =
      when (kind) {
        ConnectionFailureKind.AUTHENTICATION -> "Authentication failed"
        ConnectionFailureKind.HOST_KEY -> "Host key not trusted"
        ConnectionFailureKind.UNREACHABLE -> "Server unreachable"
        ConnectionFailureKind.TIMEOUT -> "Connection timed out"
        ConnectionFailureKind.CANCELLED -> "Connection probe cancelled"
        ConnectionFailureKind.DUPLICATE -> "A connection with the same target already exists"
        ConnectionFailureKind.OTHER -> "Connection failed"
      }
    if (kind == ConnectionFailureKind.DUPLICATE || kind == ConnectionFailureKind.CANCELLED) return prefix
    val detail = redact(error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName.orEmpty(), connection).trim()
    return if (detail.isBlank() || detail.equals(prefix, ignoreCase = true)) prefix else "$prefix: $detail"
  }
}
