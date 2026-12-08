package com.quantummpv.app.utils.media

import org.junit.Assert.assertEquals
import org.junit.Test

class SharedUrlExtractorTest {
  @Test
  fun shoutcastSemicolonSuffixIsKept() {
    assertEquals("http://radio.example:8000/;", SharedUrlExtractor.normalizeInput("Listen: http://radio.example:8000/; now"))
    assertEquals("http://radio.example:8000/;", SharedUrlExtractor.normalizeInput("http://radio.example:8000/;."))
    assertEquals("http://radio.example:8000/;stream/1", SharedUrlExtractor.normalizeInput("http://radio.example:8000/;stream/1."))
  }

  @Test
  fun ordinarySentencePunctuationIsStillTrimmed() {
    assertEquals("https://example.com/page", SharedUrlExtractor.normalizeInput("see https://example.com/page; then"))
    assertEquals("https://example.com/", SharedUrlExtractor.normalizeInput("see https://example.com/."))
  }
}
