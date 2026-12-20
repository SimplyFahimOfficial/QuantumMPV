/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.utils.storage

import java.util.Locale

/**
 * Pure rules for SAF tree destinations: document-id parsing, overlapping root detection,
 * child-name safety and persisted-grant revocation checks.
 */
object TreeTransferPolicy {
  data class TreeRoot(val volume: String, val segments: List<String>)

  fun parseTreeDocumentId(documentId: String): TreeRoot? {
    val separator = documentId.indexOf(':')
    if (separator <= 0) return null
    val volume = documentId.substring(0, separator).trim()
    if (volume.isEmpty()) return null
    val path = documentId.substring(separator + 1)
    val segments = normalizeSegments(path) ?: return null
    return TreeRoot(volume.lowercase(Locale.ROOT), segments)
  }

  /** Returns canonical path segments, or null when the path contains `..` traversal. */
  fun normalizeSegments(path: String): List<String>? {
    val raw = path.split('/').filter { it.isNotEmpty() && it != "." }
    if (raw.any { it == ".." }) return null
    return raw
  }

  /** True when one root is equal to or an ancestor of the other on the same volume. */
  fun overlaps(first: TreeRoot, second: TreeRoot): Boolean {
    if (first.volume != second.volume) return false
    val shortest = minOf(first.segments.size, second.segments.size)
    for (i in 0 until shortest) {
      if (!first.segments[i].equals(second.segments[i], ignoreCase = true)) return false
    }
    return true
  }

  /** True when `sourcePath` lives inside the tree rooted at [documentId]. */
  fun isSourceUnderTree(sourcePath: String, documentId: String): Boolean {
    val root = parseTreeDocumentId(documentId) ?: return false
    val sourceSegments = normalizeSegments(sourcePath) ?: return false
    if (sourceSegments.size <= root.segments.size) return false
    val volume = sourceSegments.firstOrNull()?.lowercase(Locale.ROOT) ?: return false
    val volumeMatches =
      when (root.volume) {
        "primary" -> volume == "storage" && sourceSegments.getOrNull(1)?.lowercase(Locale.ROOT) == "emulated" && sourceSegments.getOrNull(2) == "0"
        else -> volume == "storage" && sourceSegments.getOrNull(1)?.equals(root.volume, ignoreCase = true) == true
      }
    if (!volumeMatches) return false
    val devicePathStart = if (root.volume == "primary") 3 else 2
    val devicePath = sourceSegments.drop(devicePathStart)
    if (devicePath.size <= root.segments.size) return false
    return root.segments.indices.all { devicePath[it].equals(root.segments[it], ignoreCase = true) }
  }

  /** A tree grant is active only while its persisted read/write permission is still held. */
  fun hasActiveGrant(persistedWriteUris: Set<String>, treeUri: String): Boolean = treeUri in persistedWriteUris

  fun isValidChildName(name: String): Boolean =
    name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name
}
