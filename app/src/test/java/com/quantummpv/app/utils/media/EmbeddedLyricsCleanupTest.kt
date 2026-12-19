package com.quantummpv.app.utils.media

import com.quantummpv.app.domain.lyrics.LyricsSourceType
import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddedLyricsCleanupTest {
  @Test
  fun embeddedVocalistLabelsAreDroppedAndOtherTextKept() {
    val embedded = LyricsUtils.parseLyrics("[00:01.00]v1: Hello\n[00:02.00]V2 : v3:World\n[00:03.00]love v1: you", LyricsSourceType.EMBEDDED)
    assertEquals(listOf("Hello", "World", "love v1: you"), embedded.synced.orEmpty().map { it.line })
    val online = LyricsUtils.parseLyrics("[00:01.00]v1: Hello", LyricsSourceType.ONLINE)
    assertEquals(listOf("v1: Hello"), online.synced.orEmpty().map { it.line })
  }
}
