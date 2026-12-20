/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.network

import java.util.Locale

/**
 * SMB share root selection: enumerated shares exclude administrative/administrative-style shares
 * so a server that exposes them is never silently opened there; typing a share name by hand is
 * still possible as the fallback when enumeration is denied.
 */
object SmbSharePolicy {
  fun isAdminShare(name: String): Boolean {
    val cleaned = name.trim()
    return cleaned.endsWith("$") && cleaned.length > 1
  }

  /** Filters and deduplicates enumerated shares, dropping admin and malformed names. */
  fun selectableRoots(shares: Iterable<String>): List<String> {
    val seen = linkedSetOf<String>()
    val result = mutableListOf<String>()
    for (raw in shares) {
      val name = raw.trim()
      if (!isValidShareName(name, allowAdmin = false)) continue
      val key = name.lowercase(Locale.ROOT)
      if (seen.add(key)) result += name
    }
    return result.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
  }

  fun isValidShareName(
    name: String,
    allowAdmin: Boolean = true,
  ): Boolean {
    val cleaned = name.trim()
    if (cleaned.isEmpty() || cleaned.length > 80) return false
    if (cleaned == "." || cleaned == "..") return false
    if (cleaned.any { it == '/' || it == '\\' || it.code < 0x20 }) return false
    if (!allowAdmin && isAdminShare(cleaned)) return false
    return true
  }

  /** Manual fallback: a single valid share segment or an explanatory error, never empty. */
  fun manualRoot(input: String): Result<String> {
    val cleaned = input.trim()
    if (cleaned.isEmpty()) return Result.failure(IllegalArgumentException("Enter a share name"))
    if (!isValidShareName(cleaned, allowAdmin = true)) {
      return Result.failure(IllegalArgumentException("Share name must be a single path segment"))
    }
    return Result.success(cleaned)
  }
}
