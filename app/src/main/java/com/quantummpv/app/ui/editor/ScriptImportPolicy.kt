/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.editor

/**
 * Validation for scripts and configs imported from an external URI. The URI is treated as data:
 * only its scheme, the provider-supplied display name and the reported size are inspected, and the
 * name is reduced to a safe basename before it is written into the storage owner's directory.
 */
object ScriptImportPolicy {
  const val MAX_IMPORT_BYTES: Long = 2L * 1024 * 1024
  private const val MAX_NAME_LENGTH = 128
  private val allowedExtensions = setOf("lua", "js", "conf")

  data class SafeImport(
    val fileName: String,
    val extension: String,
  )

  fun acceptImport(
    scheme: String?,
    displayName: String?,
    sizeBytes: Long?,
  ): SafeImport? {
    if (!scheme.equals("content", ignoreCase = true)) return null
    if (sizeBytes != null && (sizeBytes < 0 || sizeBytes > MAX_IMPORT_BYTES)) return null
    return sanitizeImportedName(displayName)
  }

  fun sanitizeImportedName(rawName: String?): SafeImport? {
    val base =
      rawName
        .orEmpty()
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .trim()
    if (base.isEmpty() || base.length > MAX_NAME_LENGTH) return null
    if (base == "." || base == ".." || base.startsWith(".")) return null
    if (base.any { it.isISOControl() || it in "<>:\"|?*" }) return null
    val extension = base.substringAfterLast('.', "").lowercase()
    if (extension !in allowedExtensions) return null
    val stem = base.substringBeforeLast('.').trim()
    if (stem.isEmpty()) return null
    return SafeImport(fileName = "$stem.$extension", extension = extension)
  }

  fun mimeTypeFor(extension: String): String =
    when (extension.lowercase()) {
      "lua", "js" -> "text/plain"
      "conf" -> "text/plain"
      else -> "application/octet-stream"
    }

  /**
   * External editors get a write grant only for an already-saved script; unsaved edits stay in
   * the in-app Sora editor so the storage owner remains the single writer.
   */
  fun canOpenExternally(
    isNewScript: Boolean,
    hasUnsavedChanges: Boolean,
  ): Boolean = !isNewScript && !hasUnsavedChanges
}
