/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.utils

/** Removes tokens and credentials from strings that may be logged or persisted. */
object CredentialRedaction {
  private val sensitiveQueryKeys =
    setOf("api_key", "apikey", "token", "access_token", "accesstoken", "x-emby-token", "authorization")

  fun redactUrl(url: String): String {
    val withoutFragment = url.substringBefore('#')
    val base = withoutFragment.substringBefore('?')
    if (!withoutFragment.contains('?')) return base
    val query = withoutFragment.substringAfter('?')
    val redactedQuery =
      query
        .split('&')
        .joinToString("&") { part ->
          val rawName = part.substringBefore('=')
          val decodedName = decode(rawName).lowercase()
          if (decodedName in sensitiveQueryKeys) "$rawName=[redacted]" else part
        }
    return "$base?$redactedQuery"
  }

  fun redactMessage(message: String?): String? {
    if (message.isNullOrEmpty()) return message
    var result = message.replace(Regex("""(?i)(api[_-]?key|access[_-]?token|token|x-emby-token|authorization)\s*[=:]\s*[^&\s"']+"""), "$1=[redacted]")
    result = result.replace(Regex("""(?i)Token\s*=\s*"[^"]*""""), "Token=\"[redacted]\"")
    result = result.replace(Regex("""(?i)https?://[^\s"']+""")) { match -> redactUrl(match.value) }
    return result
  }

  private fun decode(value: String): String =
    runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
