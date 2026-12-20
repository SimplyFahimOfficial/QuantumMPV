/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.player

/** Features that differ between the full build and the restricted distribution profile. */
enum class AppFeature { SIDELOAD_PAYLOADS, UPDATER, YTDLP, LIBTORRENT, LYRICS_NETWORK, PLUGINS }

enum class DistributionProfile { FULL, RESTRICTED }

data class DistributionCapabilities(
  val enabled: Set<AppFeature>,
  val lyricsSources: Set<String>,
) {
  fun supports(feature: AppFeature): Boolean = feature in enabled

  /** Actions that must disappear from menus and screens for this build. */
  fun hiddenFeatures(requested: Set<AppFeature>): Set<AppFeature> = requested - enabled
}

object DistributionPolicy {
  const val LRCLIB = "lrclib"

  fun capabilitiesFor(profile: DistributionProfile): DistributionCapabilities =
    when (profile) {
      DistributionProfile.FULL -> DistributionCapabilities(
        enabled = AppFeature.entries.toSet(),
        lyricsSources = setOf(LRCLIB, "wyzie", "extra", "russian"),
      )
      DistributionProfile.RESTRICTED -> DistributionCapabilities(
        enabled = setOf(AppFeature.LYRICS_NETWORK),
        lyricsSources = setOf(LRCLIB),
      )
    }

  /** MIME types accepted for opening a file, narrowed to what the build can actually play. */
  fun acceptsMime(mime: String, profile: DistributionProfile): Boolean {
    val normalized = mime.substringBefore(';').trim().lowercase()
    if (normalized.isEmpty()) return false
    if (normalized == "application/x-bittorrent" || normalized.endsWith("torrent")) {
      return capabilitiesFor(profile).supports(AppFeature.LIBTORRENT)
    }
    if (normalized.startsWith("audio/") || normalized.startsWith("video/") || normalized.startsWith("image/") ||
      normalized in setOf("application/x-subrip", "text/plain", "application/octet-stream", "application/pdf")
    ) {
      return true
    }
    return false
  }
}

/** Validation for a user-supplied AI endpoint and its key. */
sealed interface EndpointCheck {
  data object Valid : EndpointCheck

  data class Rejected(val reason: String) : EndpointCheck
}

object CustomEndpointPolicy {
  fun validate(url: String): EndpointCheck {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return EndpointCheck.Rejected("Enter an endpoint URL")
    val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
      ?: return EndpointCheck.Rejected("The endpoint URL is not valid")
    if (!uri.scheme.equals("https", ignoreCase = true)) return EndpointCheck.Rejected("The endpoint must use HTTPS")
    if (!uri.userInfo.isNullOrEmpty()) return EndpointCheck.Rejected("Do not put credentials in the endpoint URL")
    val host = uri.host?.lowercase()?.removeSurrounding("[", "]") ?: return EndpointCheck.Rejected("The endpoint has no host")
    if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
      return EndpointCheck.Rejected("Local hostnames are not allowed")
    }
    val literalIp = parseIpv4(host)
    if (literalIp != null) {
      val (a, b) = literalIp
      val privateRange = a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254)
      if (privateRange) return EndpointCheck.Rejected("Private network addresses are not allowed")
    }
    if (host == "::1" || host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80")) {
      return EndpointCheck.Rejected("Private network addresses are not allowed")
    }
    return EndpointCheck.Valid
  }

  fun redactedLogLine(statusCode: Int, url: String, body: String?): String {
    val host = runCatching { java.net.URI(url.trim()).host }.getOrNull() ?: "endpoint"
    val hadBody = !body.isNullOrBlank()
    return "AI request to $host failed with HTTP $statusCode (response body ${if (hadBody) "present" else "empty"}, details redacted)"
  }

  private fun parseIpv4(host: String): Pair<Int, Int>? {
    val parts = host.split('.')
    if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 }) return null
    return parts[0].toInt() to parts[1].toInt()
  }
}

/** Merged overlapping skip intervals and next/previous jump targets. */
data class SkipInterval(val startMs: Long, val endMs: Long)

object SkipIntervalPolicy {
  fun merge(intervals: List<SkipInterval>, durationMs: Long): List<SkipInterval> {
    val valid = intervals.filter { it.endMs > it.startMs }
      .map {
        val start = it.startMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
        val end = it.endMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
        SkipInterval(start, end)
      }
      .filter { it.endMs > it.startMs }
      .sortedBy { it.startMs }
    val merged = ArrayList<SkipInterval>()
    for (interval in valid) {
      val last = merged.lastOrNull()
      if (last != null && interval.startMs <= last.endMs) {
        merged[merged.lastIndex] = SkipInterval(last.startMs, maxOf(last.endMs, interval.endMs))
      } else {
        merged += interval
      }
    }
    return merged
  }

  fun nextSkipTarget(positionMs: Long, intervals: List<SkipInterval>, durationMs: Long): Long? {
    val merged = merge(intervals, durationMs)
    val inside = merged.firstOrNull { positionMs in it.startMs until it.endMs }
    if (inside != null) return inside.endMs
    return merged.firstOrNull { it.startMs > positionMs }?.startMs
  }

  fun previousSkipTarget(positionMs: Long, intervals: List<SkipInterval>, durationMs: Long): Long? {
    val merged = merge(intervals, durationMs)
    val inside = merged.firstOrNull { positionMs in (it.startMs + 1)..it.endMs }
    if (inside != null) return inside.startMs
    return merged.lastOrNull { it.endMs < positionMs }?.endMs
  }
}
