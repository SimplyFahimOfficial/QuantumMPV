/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.jellyfin

import java.io.IOException
import java.net.URI
import java.net.URLDecoder

/** Identifies one Jellyfin resource for one server, account, item and edition. */
data class JellyfinResourceIdentity(
  val serverId: Long,
  val accountId: String,
  val itemId: String,
  val editionId: String? = null,
) {
  val key: String
    get() = "$serverId\u0000${accountId.trim()}\u0000${itemId.trim()}\u0000${editionId?.trim().orEmpty()}"
}

/** Credentials returned by the secure store at request time; never persisted. */
data class JellyfinCredential(
  val serverUrl: String,
  val token: String,
)

/** Resolves the current access token for a server from the encrypted credential store. */
fun interface JellyfinCredentialResolver {
  suspend fun resolve(serverId: Long): JellyfinCredential?
}

/**
 * Tokens of the signed-in servers, so a player request can be authenticated when it is made instead
 * of carrying the token in its URL (and from there into mpv history and the database).
 */
object JellyfinSessions {
  private val sessions = java.util.concurrent.ConcurrentHashMap<Long, JellyfinCredential>()

  @Volatile
  var allowCleartext: () -> Boolean = { false }

  fun put(
    serverId: Long,
    serverUrl: String,
    token: String,
  ) {
    if (token.isBlank()) remove(serverId) else sessions[serverId] = JellyfinCredential(serverUrl, token)
  }

  fun remove(serverId: Long) {
    sessions.remove(serverId)
  }

  fun retain(serverIds: Set<Long>) {
    sessions.keys.retainAll(serverIds)
  }

  /** The token header for [requestUrl], or nothing unless it belongs to a signed-in server. */
  fun headersFor(requestUrl: String): Map<String, String> {
    val session =
      sessions.values.firstOrNull {
        JellyfinRequestPolicy.isUnderServer(it.serverUrl, requestUrl)
      } ?: return emptyMap()
    if (!JellyfinRequestPolicy.isCleartextAllowed(requestUrl, allowCleartext())) return emptyMap()
    return mapOf("X-Emby-Token" to session.token)
  }
}

object JellyfinRequestPolicy {
  private val CREDENTIAL_QUERY_KEYS = setOf("api_key", "apikey", "token", "access_token", "accesstoken", "x-emby-token")

  private data class Origin(
    val scheme: String,
    val host: String,
    val port: Int,
  ) {
    val key: String get() = "$scheme://$host:$port"
  }

  private fun originOf(url: String): Origin? =
    runCatching {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val port =
          when {
            uri.port > 0 -> uri.port
            scheme == "https" -> 443
            scheme == "http" -> 80
            else -> -1
          }
        Origin(scheme, host, port)
      }
      .getOrNull()

  fun sameOrigin(a: String, b: String): Boolean {
    val left = originOf(a) ?: return false
    val right = originOf(b) ?: return false
    return left == right
  }

  /** Same origin and inside the server's base path, so a neighbouring service never gets the token. */
  fun isUnderServer(
    serverUrl: String,
    requestUrl: String,
  ): Boolean {
    if (!sameOrigin(serverUrl, requestUrl)) return false
    val base = runCatching { URI(serverUrl.trim()).path.orEmpty().trimEnd('/') }.getOrNull() ?: return false
    val path = requestUrl.substringAfter("://").substringAfter('/', "").substringBefore('?')
    return base.isEmpty() || "/$path".startsWith("$base/")
  }

  fun isCleartextAllowed(url: String, allowCleartext: Boolean): Boolean {
    val scheme = runCatching { URI(url.trim()).scheme?.lowercase() }.getOrNull()
    return scheme == "https" || (scheme == "http" && allowCleartext)
  }

  /** Builds authentication headers at request time and refuses unsafe targets. */
  fun headersFor(
    serverUrl: String,
    requestUrl: String,
    token: String?,
    allowCleartext: Boolean,
  ): Map<String, String> {
    if (token.isNullOrBlank()) return emptyMap()
    if (!sameOrigin(serverUrl, requestUrl)) {
      throw IOException("Refusing to forward Jellyfin credentials cross-origin")
    }
    if (!isCleartextAllowed(requestUrl, allowCleartext)) {
      throw IOException("Plaintext Jellyfin connections are disabled in Jellyfin settings")
    }
    return mapOf("X-Emby-Token" to token)
  }

  /** Only same-origin redirects may carry Jellyfin credentials forward. */
  fun canFollowRedirect(
    serverUrl: String,
    fromUrl: String,
    location: String,
    allowCleartext: Boolean,
  ): Boolean {
    if (!sameOrigin(serverUrl, fromUrl)) return false
    val target = runCatching { URI(fromUrl).resolve(location.trim()).toString() }.getOrNull() ?: return false
    return sameOrigin(serverUrl, target) && isCleartextAllowed(target, allowCleartext)
  }

  /** Removes legacy credential query parameters so URLs can be stored safely. */
  fun stripCredentialQuery(url: String): String {
    val hashIndex = url.indexOf('#')
    val fragment = if (hashIndex >= 0) url.substring(hashIndex) else ""
    val clean = if (hashIndex >= 0) url.substring(0, hashIndex) else url
    val index = clean.indexOf('?')
    if (index < 0) return clean + fragment
    val base = clean.substring(0, index)
    val kept =
      clean
        .substring(index + 1)
        .split('&')
        .filter { part ->
          val rawKey = part.substringBefore('=')
          val key =
            runCatching { URLDecoder.decode(rawKey, Charsets.UTF_8.name()) }
              .getOrDefault(rawKey)
              .lowercase()
          part.isNotEmpty() && key !in CREDENTIAL_QUERY_KEYS
        }
    val query = if (kept.isEmpty()) base else base + "?" + kept.joinToString("&")
    return query + fragment
  }
}
