package com.quantummpv.app.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtraLyricsTest {
  private val ttml =
    """<tt xmlns="http://www.w3.org/ns/ttml"><body><div>
      <p begin="00:01.000" end="00:03.000">Hello world</p>
      <p begin="00:12.000" end="00:14.000">Second line</p>
    </div></body></tt>"""

  @Test
  fun lineSyncedTtmlBecomesTimedLinesWithAnInstrumentalGap() {
    val lines = requireNotNull(TtmlLyrics.parse(ttml))
    assertEquals(listOf(1000, 3000, 12000), lines.map { it.time })
    assertEquals(listOf("Hello world", "", "Second line"), lines.map { it.line })
  }

  @Test
  fun aLineSyncedLineKeepsItsTranslationAndRomanisationOut() {
    val withTranslation =
      """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><body><div>
        <p begin="00:01.000" end="00:03.000">Hola<span ttm:role="x-translation">Hello</span><span ttm:role="x-roman">Ola</span></p>
      </div></body></tt>"""
    assertEquals(listOf("Hola"), requireNotNull(TtmlLyrics.parse(withTranslation)).map { it.line })
  }

  @Test
  fun wordTimingKeepsNestedTranslationsOutAndSplitsAfterPunctuation() {
    val ttml =
      """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><body><div>
        <p begin="00:01.000" end="00:03.000"><span begin="00:01.000" end="00:01.500">Hello<span ttm:role="x-translation">Hola</span></span>, <span begin="00:02.000" end="00:02.500">world</span></p>
      </div></body></tt>"""
    val words = requireNotNull(TtmlLyrics.parse(ttml)).first().words.orEmpty()
    assertEquals(listOf("Hello,", "world"), words.map { it.word })
    assertEquals(listOf(1000, 2000), words.map { it.time })
  }

  @Test
  fun aDoctypeIsRefusedSoNoEntityIsExpanded() {
    val hostile = """<!DOCTYPE tt [<!ENTITY x SYSTEM "file:///etc/passwd">]><tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="1s">&x;</p></div></body></tt>"""
    assertNull(TtmlLyrics.parse(hostile))
  }

  @Test
  fun theMatcherWantsTheSameRecording() {
    val ref = TrackRef("Song (Live)", "A & B")
    assertTrue(LyricsTrackMatcher.matches(ref, "Song - Live", "B", 200, 201.0))
    assertFalse(LyricsTrackMatcher.matches(ref, "Song", "A", 200, 201.0))
    assertFalse(LyricsTrackMatcher.matches(TrackRef("Song", "A"), "Song", "A", 200, 260.0))
  }
}

class LyricsTrackIdentityTest {
  @Test
  fun lrclibCoverRejectsDifferentSongArtistOrVersion() {
    val ref = TrackRef("Tum Hi Ho", "Arijit Singh")
    assertTrue(LyricsTrackMatcher.matches(ref, "Tum Hi Ho", "Arijit Singh", 240, 242.0))
    assertTrue(!LyricsTrackMatcher.matches(ref, "Tum Hi Ho", "Cover Singer", 240, 242.0))
    assertTrue(!LyricsTrackMatcher.matches(ref, "Tum Hi Ho (Live)", "Arijit Singh", 240, 242.0))
    assertTrue(!LyricsTrackMatcher.matches(ref, "Tum Hi Ho", "Arijit Singh", 240, 300.0))
    assertTrue(!LyricsTrackMatcher.matches(TrackRef("Tum Hi Ho", ""), "Different Song", "Someone", 0, 0.0))
  }
}

class LyricsProviderContractTest {
  @Test
  fun catalogHasAvailableDefaultsAndNamedBlockers() {
    val enabled = LyricsProviderCatalog.defaultEnabledIds()
    assertTrue("lrclib" in enabled)
    assertTrue("better_lyrics" in enabled)
    val blockers = LyricsProviderCatalog.providers.filter { it.availability == ProviderAvailability.NamedBlocker }
    val expected = setOf(
      "better_portato", "bini", "lyrics_plus", "simpmusic", "unison", "kugou",
      "genius", "megalobiz", "youtube_transcript", "musixmatch",
    )
    assertEquals(expected, blockers.map { it.id }.toSet())
    assertTrue(blockers.all { !it.blocker.isNullOrBlank() })
    assertEquals(enabled, LyricsProviderCatalog.activeProviders(enabled).map { it.id }.toSet())
    assertTrue(LyricsProviderCatalog.activeProviders(emptySet()).isEmpty())
  }

  @Test
  fun cacheKeyIsPerProviderAndNormalized() {
    val ref = TrackRef("  Tum  Hi Ho ", "Arijit Singh")
    val lrclib = LyricsProviderBudget.cacheKey("lrclib", ref)
    val better = LyricsProviderBudget.cacheKey("better_lyrics", ref)
    assertTrue(lrclib != better)
    assertEquals(lrclib, LyricsProviderBudget.cacheKey("lrclib", TrackRef("tum hi ho", "arijit singh")))
    assertEquals(lrclib, LyricsProviderBudget.cacheKey("lrclib", ref, durationSeconds = null))
    assertTrue(lrclib != LyricsProviderBudget.cacheKey("lrclib", ref, durationSeconds = 120))
    assertEquals(
      LyricsProviderBudget.cacheKey("lrclib", ref, durationSeconds = 121),
      LyricsProviderBudget.cacheKey("lrclib", ref, durationSeconds = 124),
    )
  }

  @Test
  fun budgetCapsAndPickerRetryFallsBackToNextProvider() {
    val limits = LyricsProviderBudget.Limits(maxRetriesPerProvider = 1, maxProviderAttempts = 2)
    assertTrue(LyricsProviderBudget.shouldRetry(1, ProviderOutcome.Error(true, "timeout"), limits))
    assertTrue(!LyricsProviderBudget.shouldRetry(2, ProviderOutcome.Error(true, "timeout"), limits))
    assertTrue(!LyricsProviderBudget.shouldRetry(1, ProviderOutcome.Error(false, "404"), limits))
    assertTrue(LyricsProviderBudget.withinLimits(1024, 1000, limits))
    assertTrue(!LyricsProviderBudget.withinLimits(limits.maxResponseBytes + 1, 0, limits))
    assertTrue(!LyricsProviderBudget.withinLimits(0, limits.perProviderTimeoutMs + 1, limits))

    val active = listOf("lrclib", "better_lyrics")
    var state = ProviderSelectionState().start("lrclib")
    state = state.finish("lrclib", ProviderOutcome.Error(true, "timeout"), active, limits)
    assertEquals("lrclib", state.currentProviderId)
    assertTrue(state.loading)
    state = state.finish("lrclib", ProviderOutcome.Error(true, "timeout"), active, limits)
    assertEquals("better_lyrics", state.currentProviderId)
    state = state.finish("better_lyrics", ProviderOutcome.LyricsFound("better_lyrics", synced = true), active, limits)
    assertTrue(!state.loading)
    assertTrue(state.outcome is ProviderOutcome.LyricsFound)
    val empty = ProviderSelectionState().start("lrclib").finish("lrclib", ProviderOutcome.Empty, active, limits)
    assertEquals("better_lyrics", empty.currentProviderId)
    val exhausted = empty.finish("better_lyrics", ProviderOutcome.Empty, active, limits)
    assertEquals(null, exhausted.currentProviderId)
    assertTrue(!exhausted.loading)
    assertEquals("No lyrics found", exhausted.message)
  }
}
