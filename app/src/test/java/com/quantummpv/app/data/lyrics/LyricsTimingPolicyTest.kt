package com.quantummpv.app.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTimingPolicyTest {
  @Test
  fun editedTimingBeatsSynchronizedBeatsPlain() {
    assertEquals(TimingSource.EDITED, LyricsTimingPolicy.precedence(setOf(TimingSource.PLAIN, TimingSource.SYNCHRONIZED, TimingSource.EDITED)))
    assertEquals(TimingSource.SYNCHRONIZED, LyricsTimingPolicy.precedence(setOf(TimingSource.PLAIN, TimingSource.SYNCHRONIZED)))
    assertEquals(TimingSource.PLAIN, LyricsTimingPolicy.precedence(setOf(TimingSource.PLAIN)))
  }

  @Test
  fun enhancedLrcWordTimingsAndBackingVocals() {
    val words = LyricsTimingPolicy.parseEnhancedLrcLine(
      lineStartMs = 1000,
      body = "Hello <00:01.20> world <00:02.00> (yeah)",
      lineEndMs = 3000,
    )
    assertEquals(listOf("Hello", "world", "(yeah)"), words.map { it.text })
    assertEquals(1000L, words[0].startMs)
    assertEquals(1200L, words[0].endMs)
    assertEquals(1200L, words[1].startMs)
    assertEquals(2000L, words[1].endMs)
    assertEquals(2000L, words[2].startMs)
    assertEquals(3000L, words[2].endMs)
    assertTrue(words[2].isBacking)
  }

  @Test
  fun lrcParsingAppliesOffsetSortsAndComputesEndTimes() {
    val lrc = "[offset:500]\n[00:05.00] second\n[00:01.50] first\n"
    val lines = LyricsTimingPolicy.parseLrc(lrc)
    assertEquals(listOf("first", "second"), lines.map { it.text })
    assertEquals(1000L, lines[0].startMs)
    assertEquals(4500L, lines[0].endMs)
    assertEquals(4500L, lines[1].startMs)
    assertNull(lines[1].endMs)
  }

  @Test
  fun rtlDetectionCoversArabicUrduAndHebrewButNotLatin() {
    assertTrue(LyricsTimingPolicy.isRtlText("مرحبا"))
    assertTrue(LyricsTimingPolicy.isRtlText("שלום"))
    assertFalse(LyricsTimingPolicy.isRtlText("Hello world"))
    assertFalse(LyricsTimingPolicy.isRtlText("नमस्ते"))
  }

  @Test
  fun translationModesKeepOriginalSeparateOrReplaceIt() {
    val lines = listOf(LyricLine(1000, 2000, "Hello"), LyricLine(2000, 3000, "World"))
    val dual = LyricsTimingPolicy.attachAuxiliary(
      lines,
      translations = mapOf(1000L to "नमस्ते"),
      romanizations = mapOf(1000L to "namaste"),
      mode = TranslationMode.DUAL,
    )
    assertEquals("Hello", dual[0].text)
    assertEquals("नमस्ते", dual[0].translation)
    assertEquals("namaste", dual[0].romanization)
    val replaced = LyricsTimingPolicy.attachAuxiliary(lines, mapOf(1000L to "नमस्ते"), mode = TranslationMode.REPLACE)
    assertEquals("नमस्ते", replaced[0].text)
    assertNull(replaced[0].translation)
    assertEquals("World", replaced[1].text)
  }

  @Test
  fun ttmlParsingKeepsBackingVocalsSeparateAndRejectsDoctype() {
    val xml = """
      <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
        <body><div>
          <p begin="00:00:01.000" end="00:00:03.000">Main line <span ttm:role="x-bg">(backing)</span></p>
          <p begin="3.5s" end="5s">مرحبا</p>
        </div></body>
      </tt>
    """.trimIndent()
    val lines = TtmlLyricsParser.parse(xml)
    assertEquals(2, lines.size)
    assertEquals("Main line", lines[0].text)
    assertEquals("(backing)", lines[0].backing.single().text)
    assertEquals(1000L, lines[0].startMs)
    assertEquals(3000L, lines[0].endMs)
    assertTrue(lines[1].isRtl)
    assertEquals(3500L, lines[1].startMs)
    assertTrue(TtmlLyricsParser.parse("<!DOCTYPE x [<!ENTITY y 'z'>]><tt></tt>").isEmpty())
  }
}
