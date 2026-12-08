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
}
