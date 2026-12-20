/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.network

import java.net.InetAddress
import java.util.Locale

/**
 * User-initiated LAN discovery rules: every candidate is checked against the single selected
 * interface/scope, DNS-SD service types are limited to the ones this app can open, and results
 * are merged with existing DLNA entries without duplicates or cross-host redirects.
 */
object LanDiscoveryPolicy {
  val allowedServiceTypes: Set<String> =
    setOf("_smb._tcp", "_webdav._tcp", "_webdavs._tcp", "_http._tcp", "_ftp._tcp", "_sftp-ssh._tcp")

  enum class Kind { SMB, WEBDAV, FTP, SFTP, DLNA }

  data class Scope(
    val interfaceName: String?,
    val interfaceAddresses: Set<String>,
    val subnetPrefixBits: Int = 24,
    val allowLoopback: Boolean = false,
  )

  data class Candidate(
    val kind: Kind,
    val host: String,
    val port: Int? = null,
    val name: String? = null,
    val source: String = "dns-sd",
  )

  fun normalizeServiceType(type: String): String? {
    val cleaned = type.trim().lowercase(Locale.ROOT).trimEnd('.')
    return cleaned.takeIf { it in allowedServiceTypes }
  }

  /** True when the address belongs to the selected interface's subnet and is a LAN address. */
  fun isInSelectedLan(host: String, scope: Scope): Boolean {
    val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
    if (address.isLoopbackAddress) return scope.allowLoopback
    if (address.isAnyLocalAddress || address.isMulticastAddress) return false
    val raw = address.address
    if (raw.size != 4) return address.isSiteLocalAddress || address.isLinkLocalAddress
    for (interfaceAddress in scope.interfaceAddresses) {
      val network = runCatching { InetAddress.getByName(interfaceAddress) }.getOrNull()?.address ?: continue
      if (network.size != 4) continue
      val prefix = scope.subnetPrefixBits.coerceIn(8, 32)
      if (samePrefix(raw, network, prefix)) return true
    }
    return false
  }

  private fun samePrefix(first: ByteArray, second: ByteArray, prefixBits: Int): Boolean {
    val fullBytes = prefixBits / 8
    val remainingBits = prefixBits % 8
    for (i in 0 until fullBytes) {
      if (first[i] != second[i]) return false
    }
    if (remainingBits > 0) {
      val mask = (0xFF shl (8 - remainingBits)) and 0xFF
      if ((first[fullBytes].toInt() and mask) != (second[fullBytes].toInt() and mask)) return false
    }
    return true
  }

  fun canonicalKey(candidate: Candidate): String {
    val host =
      candidate.host.trim().lowercase(Locale.ROOT)
        .trimEnd('.')
        .removePrefix("[")
        .removeSuffix("]")
    return "${candidate.kind.name}|$host|${candidate.port ?: 0}"
  }

  /** Merges discovered candidates into existing entries, pruning anything outside the scope. */
  fun merge(
    existing: List<Candidate>,
    discovered: List<Candidate>,
    scope: Scope,
  ): List<Candidate> {
    val merged = linkedMapOf<String, Candidate>()
    for (candidate in existing + discovered) {
      if (!isInSelectedLan(candidate.host, scope)) continue
      val key = canonicalKey(candidate)
      val previous = merged[key]
      merged[key] = if (previous == null) candidate else preferRicher(previous, candidate)
    }
    return merged.values.sortedWith(compareBy({ it.kind.ordinal }, { it.host.lowercase(Locale.ROOT) }, { it.port ?: 0 }))
  }

  private fun preferRicher(first: Candidate, second: Candidate): Candidate {
    val firstHasName = !first.name.isNullOrBlank()
    val secondHasName = !second.name.isNullOrBlank()
    return when {
      !firstHasName && secondHasName -> second
      firstHasName && !secondHasName -> first
      (first.port ?: 0) == 0 && (second.port ?: 0) != 0 -> second
      else -> first
    }
  }

  /** DLNA redirects stay on the same host; a different host is a new user-initiated target. */
  fun isAllowedDlnaRedirect(fromHost: String, toHost: String): Boolean {
    val from = fromHost.trim().lowercase(Locale.ROOT).trimEnd('.')
    val to = toHost.trim().lowercase(Locale.ROOT).trimEnd('.')
    return from.isNotEmpty() && from == to
  }

  /** Rejects XML carrying DOCTYPE/ENTITY declarations before handing it to the XML parser. */
  fun isSafeXmlDocument(body: String): Boolean {
    val upper = body.uppercase(Locale.ROOT)
    if ("<!DOCTYPE" in upper || "<!ENTITY" in upper) return false
    val trimmed = body.trimStart()
    return trimmed.startsWith("<?xml") || trimmed.startsWith("<root") || trimmed.startsWith("<device") || trimmed.startsWith("<s:envelope") || trimmed.startsWith("<")
  }
}

/** Runs bounded LAN probes with a fixed concurrency cap and cancellation between probes. */
class BoundedLanProbe(
  private val maxConcurrent: Int = 4,
) {
  fun run(
    targets: List<String>,
    isCancelled: () -> Boolean,
    probe: (String) -> LanDiscoveryPolicy.Candidate?,
  ): List<LanDiscoveryPolicy.Candidate> {
    val results = mutableListOf<LanDiscoveryPolicy.Candidate>()
    var index = 0
    val batch = mutableListOf<String>()
    while (index < targets.size) {
      if (isCancelled()) break
      batch.clear()
      val end = minOf(index + maxConcurrent.coerceAtLeast(1), targets.size)
      for (i in index until end) batch += targets[i]
      index = end
      for (target in batch) {
        if (isCancelled()) break
        probe(target)?.let(results::add)
      }
    }
    return results
  }
}
