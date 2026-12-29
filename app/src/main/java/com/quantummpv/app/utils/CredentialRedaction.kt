/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.utils

/** Removes tokens and credentials from strings that may be logged or persisted. */
object CredentialRedaction {
  private val sensitiveQueryKeys =
    setOf("api_key", "apikey", "token", "access_token", "accesstoken", "x-emby-token", "authorization", "password", "t", "s", "key")

  private val userInfoPattern = Regex("""(?i)\b([a-z][a-z0-9+.-]*://)[^/\s"'?#]*@""")
  private val cookiePattern = Regex("""(?i)\b(cookie|set-cookie)\s*:\s*[^\r\n"']+""")

  // The optional scheme word keeps "Authorization: Basic abc" from leaving the value behind.
  private val secretPattern =
    Regex("""(?i)(api[_-]?key|access[_-]?token|token|x-emby-token|authorization)\s*[=:]\s*(?:(?:basic|bearer)\s+)?[^&\s"']+""")
  private val quotedTokenPattern = Regex("""(?i)Token\s*=\s*"[^"]*"""")
  private val httpUrlPattern = Regex("""(?i)https?://[^\s"']+""")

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
    // user:password@ in any URL scheme (smb, ftp, rtsp, http...).
    var result = message.replace(userInfoPattern, "$1")
    result = result.replace(cookiePattern, "$1: [redacted]")
    result = result.replace(secretPattern, "$1=[redacted]")
    result = result.replace(quotedTokenPattern, "Token=\"[redacted]\"")
    result = result.replace(httpUrlPattern) { match -> redactUrl(match.value) }
    return result
  }

  private fun decode(value: String): String =
    runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
