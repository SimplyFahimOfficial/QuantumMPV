package com.quantummpv.app.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbRelinkPolicyTest {
  private val saved = SavedSmbConnection("192.168.1.20", "LivingRoomNAS", "Media")

  @Test
  fun sameHostWithShareStillAvailableMatches() {
    val host = DiscoveredSmbHost("192.168.1.20", "nas", listOf("media"))
    val result = SmbRelinkPolicy.suggest(saved, listOf(host)) as RelinkSuggestion.Match
    assertEquals(host, result.discovered)
    assertTrue(result.shareAvailable)
  }

  @Test
  fun hostNameMatchAfterAddressChangeIsSuggested() {
    val host = DiscoveredSmbHost("192.168.1.50", "livingroomnas", listOf("Video", "Media"))
    val result = SmbRelinkPolicy.suggest(saved, listOf(host)) as RelinkSuggestion.Match
    assertEquals("192.168.1.50", result.discovered.host)
    assertTrue(result.reason.contains("name"))
    assertTrue(result.shareAvailable)
  }

  @Test
  fun ambiguousOrMissingDevicesRequireManualEntry() {
    val ambiguous = listOf(
      DiscoveredSmbHost("10.0.0.2", "LivingRoomNAS", listOf("Media")),
      DiscoveredSmbHost("10.0.0.3", "LivingRoomNAS", listOf("Media")),
    )
    assertTrue(SmbRelinkPolicy.suggest(saved, ambiguous) is RelinkSuggestion.ManualEntry)
    assertTrue(SmbRelinkPolicy.suggest(saved, emptyList()) is RelinkSuggestion.ManualEntry)
  }

  @Test
  fun replacementShareOnlyChosenWhenUnique() {
    assertEquals("Media", SmbRelinkPolicy.replacementShare("media", listOf("Music", "Media")))
    assertNull(SmbRelinkPolicy.replacementShare("media", listOf("Media", "MEDIA")))
    assertNull(SmbRelinkPolicy.replacementShare("media", listOf("Other")))
  }
}
