/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.network

/** A saved SMB connection that may need to be linked again after an IP or host change. */
data class SavedSmbConnection(
  val savedHost: String,
  val savedName: String,
  val share: String,
)

/** One device discovered on the current LAN. */
data class DiscoveredSmbHost(
  val host: String,
  val name: String,
  val shares: List<String>,
)

sealed interface RelinkSuggestion {
  data class Match(val discovered: DiscoveredSmbHost, val shareAvailable: Boolean, val reason: String) : RelinkSuggestion

  data class ManualEntry(val reason: String) : RelinkSuggestion
}

/** Suggests a unique relink target for a saved SMB connection without silently picking an ambiguous host. */
object SmbRelinkPolicy {
  fun suggest(
    saved: SavedSmbConnection,
    discovered: List<DiscoveredSmbHost>,
  ): RelinkSuggestion {
    val savedHost = saved.savedHost.trim().lowercase().removeSuffix(".")
    val savedName = saved.savedName.trim().lowercase()
    val exact = discovered.filter {
      it.host.trim().lowercase().removeSuffix(".") == savedHost
    }
    if (exact.size == 1) {
      val host = exact.single()
      val share = host.shares.any { it.equals(saved.share, ignoreCase = true) }
      return RelinkSuggestion.Match(
        host,
        share,
        if (share) "Same host and share still available" else "Host found again; the saved share is missing",
      )
    }
    val byName = if (savedName.isEmpty()) emptyList() else {
      discovered.filter { it.name.trim().lowercase() == savedName }
    }
    if (byName.size == 1) {
      val host = byName.single()
      return RelinkSuggestion.Match(
        host,
        host.shares.any { it.equals(saved.share, ignoreCase = true) },
        "Host name matches; the address may have changed",
      )
    }
    if (exact.size > 1 || byName.size > 1) {
      return RelinkSuggestion.ManualEntry("Several devices match this connection; choose the host yourself")
    }
    return RelinkSuggestion.ManualEntry("No matching device was found; enter the address manually")
  }

  /** When the saved share disappeared, pick an available replacement only if exactly one share matches case-insensitively. */
  fun replacementShare(savedShare: String, availableShares: List<String>): String? {
    val normalized = savedShare.trim().lowercase()
    val matches = availableShares.filter { it.trim().lowercase() == normalized }
    return if (matches.size == 1) matches.single() else null
  }
}
