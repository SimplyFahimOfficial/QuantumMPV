package com.quantummpv.app.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSelectionPolicyTest {
  private val tracks = listOf(
    SubtitleTrack(1, "eng", "ass", isExternal = true),
    SubtitleTrack(2, "en", "srt", isExternal = false),
    SubtitleTrack(3, "Arabic", "srt", isExternal = false),
    SubtitleTrack(4, "ara", "ass", isExternal = true),
  )

  @Test
  fun aliasesAndRegionTagsNormalizeToCanonicalLanguages() {
    assertEquals("en", SubtitleSelectionPolicy.normalizeLanguage("eng"))
    assertEquals("en", SubtitleSelectionPolicy.normalizeLanguage("en-US"))
    assertEquals("ar", SubtitleSelectionPolicy.normalizeLanguage("ara"))
    assertNull(SubtitleSelectionPolicy.normalizeLanguage(null))
    assertTrue(SubtitleSelectionPolicy.isSameLanguage("English", "en-GB"))
  }

  @Test
  fun preferredFormatWinsOverExternalPreference() {
    assertEquals(2, SubtitleSelectionPolicy.bestTrack(tracks, "en", preferredFormat = "srt")!!.id)
    assertEquals(1, SubtitleSelectionPolicy.bestTrack(tracks, "en")!!.id)
    assertNull(SubtitleSelectionPolicy.bestTrack(tracks, "ja"))
  }

  @Test
  fun secondaryCandidatesExcludePrimary() {
    val candidates = SubtitleSelectionPolicy.secondaryCandidates(tracks, primaryId = 1)
    assertTrue(candidates.none { it.id == 1 })
    assertEquals(3, candidates.size)
  }

  @Test
  fun cyclingWrapsToOffAndSkipsOffWhenDisabled() {
    assertEquals(1, SubtitleSelectionPolicy.cycle(tracks, null))
    assertEquals(2, SubtitleSelectionPolicy.cycle(tracks, 1))
    assertNull(SubtitleSelectionPolicy.cycle(tracks, 4))
    assertEquals(1, SubtitleSelectionPolicy.cycle(tracks, 4, includeOff = false))
    assertNull(SubtitleSelectionPolicy.cycle(emptyList(), null))
  }
}
