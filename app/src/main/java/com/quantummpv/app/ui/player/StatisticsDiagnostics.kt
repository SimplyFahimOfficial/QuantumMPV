/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import kotlin.math.roundToInt

/**
 * Formatting for the app statistics page's cache, torrent and battery diagnostics. Pure Kotlin so
 * missing/unknown sensor values and unit boundaries can be checked in unit tests.
 */
internal object StatisticsDiagnostics {
  data class Snapshot(
    val playbackPositionMs: Long? = null,
    val cacheEndMs: Long? = null,
    val torrentPeers: Int? = null,
    val torrentDownBytesPerSecond: Long? = null,
    val batteryPercent: Int? = null,
    val batteryTemperatureC: Float? = null,
    val charging: Boolean? = null,
  )

  /** Seconds buffered ahead of the playhead; null when either position is unknown. */
  fun cacheAheadSeconds(snapshot: Snapshot): Double? {
    val position = snapshot.playbackPositionMs ?: return null
    val cacheEnd = snapshot.cacheEndMs ?: return null
    if (position < 0L || cacheEnd < 0L) return null
    return ((cacheEnd - position).coerceAtLeast(0L)) / 1000.0
  }

  fun cacheLine(snapshot: Snapshot): String {
    val ahead = cacheAheadSeconds(snapshot)
    return if (ahead == null) {
      "Cache: unknown"
    } else {
      "Cache: +%.1f s ahead".format(roundToTenth(ahead))
    }
  }

  fun torrentLine(snapshot: Snapshot): String {
    val peers = snapshot.torrentPeers
    val speed = snapshot.torrentDownBytesPerSecond
    if (peers == null && speed == null) return "Torrent: not active"
    val peersText = peers?.let { "${it.coerceAtLeast(0)} peers" } ?: "peers unknown"
    val speedText = speed?.let { "${formatRate(it)}/s" } ?: "rate unknown"
    return "Torrent: $peersText, $speedText"
  }

  fun batteryLine(snapshot: Snapshot): String {
    val percent = snapshot.batteryPercent?.coerceIn(0, 100)
    val temperature = snapshot.batteryTemperatureC?.takeIf { it.isFinite() }
    if (percent == null && temperature == null) return "Battery: unknown"
    val parts = buildList {
      percent?.let { add("$it%") }
      temperature?.let { add("%.1f°C".format(roundToTenth(it.toDouble()))) }
      snapshot.charging?.let { add(if (it) "charging" else "discharging") }
    }
    return "Battery: ${parts.joinToString(", ")}"
  }

  fun formatRate(bytesPerSecond: Long): String {
    val clamped = bytesPerSecond.coerceAtLeast(0L)
    return when {
      clamped >= 1_000_000_000L -> "%.2f GB".format(clamped / 1_000_000_000.0)
      clamped >= 1_000_000L -> "%.1f MB".format(clamped / 1_000_000.0)
      clamped >= 1_000L -> "%.1f KB".format(clamped / 1_000.0)
      else -> "$clamped B"
    }
  }

  fun lines(snapshot: Snapshot): List<String> = listOf(cacheLine(snapshot), torrentLine(snapshot), batteryLine(snapshot))

  private fun roundToTenth(value: Double): Double = value * 10.0.roundToInt() / 10.0
}
