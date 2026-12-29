/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.preferences

import com.quantummpv.app.data.network.credentials.NetworkCredentialCipher
import com.quantummpv.app.preferences.preference.SecretPreferenceKeys

/**
 * What a settings backup may never carry. A settings file is untrusted input: anyone holding the
 * unlocked phone can import one, so it must not touch security state (the Secure Folder PIN,
 * recovery answers, biometric switch) or secrets. Types are validated by [SettingsManager].
 */
object SettingsBackupPolicy {
  private val excludedPrefixes = listOf("secure_folder_")

  // Caches and bookkeeping that are only meaningful on the device that wrote them.
  private val excludedKeys = setOf("wyzie_cached_sources_json", "ai_last_verified", PreferenceDefaultsGeneration.KEY)

  /** Name fragments that mark a value as a credential even if it was never wrapped in encryption. */
  private val secretNamePattern = Regex("(^|_)(api_key|apikey|token|password|passwd|secret|pin|hash|salt|cookie)(_|$)")

  fun isProtectedKey(key: String): Boolean =
    key in excludedKeys ||
      excludedPrefixes.any(key::startsWith) ||
      SecretPreferenceKeys.contains(key) ||
      secretNamePattern.containsMatchIn(key)

  fun isExportable(
    key: String,
    value: Any?,
  ): Boolean =
    value != null &&
      !isProtectedKey(key) &&
      !(value is String && NetworkCredentialCipher.isEncryptedValue(value))
}
