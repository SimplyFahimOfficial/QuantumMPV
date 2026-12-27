/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackHttpHeadersTest {
  @Test
  fun preservesNativeMpvHeaderEntries() {
    assertEquals(
      linkedMapOf("Authorization" to "Bearer token", "X-Values" to "one,two", "X-Path" to "a\\b"),
      PlaybackHttpHeaders.fromHeaderFields(
        listOf("Authorization: Bearer token", "X-Values: one,two", "X-Path: a\\b"),
      ),
    )
  }

  @Test
  fun fallbacksDoNotReplaceConfiguredHeaders() {
    assertEquals(
      mapOf("referer" to "https://configured.example/", "User-Agent" to "fallback"),
      PlaybackHttpHeaders.withDefault(
        PlaybackHttpHeaders.withDefault(
          mapOf("referer" to "https://configured.example/"),
          "Referer",
          "https://generated.example/",
        ),
        "User-Agent",
        "fallback",
      ),
    )
  }
}
