package com.quantummpv.app.ui.player.clip

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipSubtitlesTest {
  @Test
  fun srtCuesAreParsedWithTagsRemovedAndTheDelayApplied() {
    val srt = "1\r\n00:00:01,000 --> 00:00:02,500\r\n<i>Hello</i>\r\nthere\r\n\r\n2\r\n00:00:02,000 --> 00:00:03,000\r\n{\\an8}Top\r\n"
    val cues = parseTextCues(srt, delayMs = 500)
    assertEquals(listOf(ClipCue(1500, 3000, "Hello\nthere"), ClipCue(2500, 3500, "Top")), cues)
    assertEquals("Hello\nthere\nTop", cuesAt(cues, 2600))
    assertEquals("", cuesAt(cues, 3500))
  }

  @Test
  fun webVttShortTimestampsAndEmptyCuesAreHandled() {
    val vtt = "WEBVTT\n\n00:05.250 --> 00:06.000 line:90%\nShort\n\n00:07.000 --> 00:06.000\nBackwards\n\n00:08.000 --> 00:09.000\n\n"
    assertEquals(listOf(ClipCue(5250, 6000, "Short")), parseTextCues(vtt))
  }

  @Test
  fun legacyEncodingsAndByteOrderMarksDecode() {
    assertEquals("Café", decodeSubtitleText("Café".toByteArray(Charsets.UTF_8)))
    assertEquals("Café", decodeSubtitleText("Café".toByteArray(charset("windows-1252"))))
    assertEquals("Hé", decodeSubtitleText(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "Hé".toByteArray(Charsets.UTF_16LE)))
    assertEquals("x", decodeSubtitleText(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 'x'.code.toByte())))
  }

  @Test
  fun aDocumentPickedSubtitleIsFoundThroughItsDocumentAndDisplayName() {
    val documents = mapOf("fd://42" to "content://docs/document/msf%3A7")
    val names = mapOf("content://docs/document/msf%3A7" to "Movie.en.SRT")

    assertEquals(
      ClipSubtitleSource("content://docs/document/msf%3A7", "Movie.en.SRT"),
      clipSubtitleSource("fd://42", documents::get, names::get),
    )
    assertEquals(ClipSubtitleSource("/sdcard/a.vtt", "a.vtt"), clipSubtitleSource("/sdcard/a.vtt", documents::get, names::get))
    assertEquals(null, clipSubtitleSource("fd://9", documents::get, names::get))
    assertEquals(null, clipSubtitleSource("/sdcard/a.ass", documents::get, names::get))
    assertEquals(null, clipSubtitleSource(null, documents::get, names::get))
  }
}

class CueIndexTest {
  @Test
  fun matchesALinearScanForOverlappingAndLongCues() {
    val cues =
      listOf(ClipCue(0, 100_000, "long"), ClipCue(1000, 2000, "a"), ClipCue(1500, 2500, "b"), ClipCue(3000, 3100, "c"), ClipCue(200_000, 200_500, "d"))
    val index = CueIndex(cues)
    for (t in listOf(-1L, 0L, 999L, 1000L, 1600L, 2000L, 2600L, 3050L, 100_000L, 150_000L, 200_100L, 300_000L)) {
      val expected = cues.filter { t >= it.startMs && t < it.endMs }.joinToString("\n") { it.text }
      assertEquals("at $t", expected, index.at(t))
    }
    assertEquals("", CueIndex(emptyList()).at(5))
  }
}
