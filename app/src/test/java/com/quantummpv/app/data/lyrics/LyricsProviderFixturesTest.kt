/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.lyrics

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsProviderFixturesTest {
  private val json = Json { ignoreUnknownKeys = true }
  private val ref = TrackRef(title = "Bohemian Rhapsody", artist = "Queen")
  private val ttml =
    """<tt xmlns="http://www.w3.org/ns/ttml"><body><div>
      <p begin="00:01.000" end="00:03.000">Is this the real life?</p>
      <p begin="00:04.000" end="00:06.000">Is this just fantasy?</p>
    </div></body></tt>"""

  @Test
  fun lrclibGetAndSearchFixturesMatchOnlyTheRequestedRecording() {
    val getFixture =
      """
      {
        "id": 41792,
        "name": "Bohemian Rhapsody",
        "artistName": "Queen",
        "albumName": "A Night at the Opera",
        "duration": 355.0,
        "instrumental": false,
        "plainLyrics": "Is this the real life?\nIs this just fantasy?",
        "syncedLyrics": "[00:01.00] Is this the real life?\n[00:04.00] Is this just fantasy?"
      }
      """.trimIndent()
    val get = json.decodeFromString<LrcLibResponse>(getFixture)
    assertEquals("Queen", get.artistName)
    assertTrue(LyricsTrackMatcher.matches(ref, get.name, get.artistName, 355, get.duration))
    assertNotNull(get.syncedLyrics)

    val searchFixture =
      """
      [
        {
          "id": 1,
          "name": "Bohemian Rhapsody (Remix)",
          "artistName": "Some Cover Band",
          "albumName": "Covers",
          "duration": 355.0,
          "plainLyrics": null,
          "syncedLyrics": null
        },
        {
          "id": 2,
          "name": "Bohemian Rhapsody",
          "artistName": "Queen",
          "albumName": "A Night at the Opera",
          "duration": 354.5,
          "plainLyrics": "Is this the real life?",
          "syncedLyrics": "[00:01.00] Is this the real life?"
        }
      ]
      """.trimIndent()
    val results = json.decodeFromString<List<LrcLibResponse>>(searchFixture)
    assertEquals(2, results.size)
    val chosen = results.filter { LyricsTrackMatcher.matches(ref, it.name, it.artistName, 355, it.duration) }
    assertEquals(listOf(2), chosen.map { it.id })
    assertFalse(LyricsTrackMatcher.matches(ref, "Bohemian Rhapsody - Live", "Queen", 355, 355.0))
  }

  @Test
  fun betterLyricsJsonAndRawTtmlFixturesProduceSyncedLyrics() {
    val wrapped = """{"ttml": ${jsonString(ttml)}, "source": "better_lyrics"}"""
    val fromJson = requireNotNull(ExtraLyricsParser.betterLyricsToLyrics(wrapped))
    assertEquals(listOf("Is this the real life?", "Is this just fantasy?"), fromJson.synced?.map { it.line })
    assertTrue(fromJson.areFromRemote)

    val fromRaw = requireNotNull(ExtraLyricsParser.betterLyricsToLyrics(ttml))
    assertEquals(fromJson.synced, fromRaw.synced)
    assertNull(
      ExtraLyricsParser.betterLyricsToLyrics(
        """<!DOCTYPE tt [<!ENTITY x "boom">]><tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="00:01.000" end="00:02.000">&x;</p></div></body></tt>""",
      ),
    )
    assertNull(ExtraLyricsParser.betterLyricsToLyrics("<html>404</html>"))
  }

  @Test
  fun lrcRedSearchFixturePicksTheIsrcOfTheMatchingHitOnly() {
    val fixture =
      """
      {
        "hits": [
          { "isrc": "GBUM71029605", "title": "Bohemian Rhapsody", "artist": "Some Cover Band", "duration": 355.0 },
          { "isrc": "not-an-isrc", "title": "Bohemian Rhapsody", "artist": "Queen", "duration": 355.0 },
          { "isrc": "gbum71029604", "title": "Bohemian Rhapsody", "artist": "Queen", "duration": 354.5 }
        ]
      }
      """.trimIndent()
    assertEquals("GBUM71029604", ExtraLyricsParser.lrcRedIsrc(fixture, ref, 355))
    assertNull(ExtraLyricsParser.lrcRedIsrc(fixture, ref, 120))
    assertNull(ExtraLyricsParser.lrcRedIsrc("not json", ref, 355))
    assertNull(ExtraLyricsParser.lrcRedIsrc("""{"hits": []}""", ref, 355))
  }

  @Test
  fun everyProviderNamedInTheAuditIsEitherAvailableOrCarriesANamedBlocker() {
    val available = LyricsProviderCatalog.providers.filter { it.availability == ProviderAvailability.Available }
    assertEquals(listOf("lrclib", "better_lyrics"), available.map { it.id })
    val blockers = LyricsProviderCatalog.providers.filter { it.availability == ProviderAvailability.NamedBlocker }
    assertTrue(blockers.map { it.id }.containsAll(listOf("genius", "musixmatch", "megalobiz", "kugou", "bini", "unison", "simpmusic", "lyrics_plus")))
    assertTrue(blockers.all { !it.blocker.isNullOrBlank() })
    assertEquals(available.map { it.id }.toSet(), LyricsProviderCatalog.defaultEnabledIds())
    assertEquals(available.map { it.id }, LyricsProviderCatalog.activeProviders(setOf("lrclib", "better_lyrics", "genius")).map { it.id })
  }

  private fun jsonString(value: String): String =
    kotlinx.serialization.json.JsonPrimitive(value).toString()
}
