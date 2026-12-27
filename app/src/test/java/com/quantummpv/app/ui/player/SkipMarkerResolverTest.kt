/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Multilingual chapter-title normalization (mpvRx edaa07c7, c63d9cac). */
class SkipMarkerResolverTest {
  private fun classify(
    title: String,
    intro: List<String> = listOf("intro", "opening", "opening theme", "générique"),
  ) = SkipMarkerResolver.classifyTitle(
    title = title,
    introKeywords = intro,
    outroKeywords = listOf("outro", "ending", "end credits", "credits"),
    recapKeywords = listOf("recap", "previously on"),
    creditsKeywords = listOf("credits", "end credits", "staff roll", "エンドロール"),
    previewKeywords = listOf("preview", "next episode", "次回予告"),
  )

  @Test
  fun splitsCamelCaseAndFoldsWidthAndDiacritics() {
    assertEquals(SkipSegmentType.INTRO, classify("OpeningTheme"))
    assertEquals(SkipSegmentType.INTRO, classify("ＯＰＥＮＩＮＧ"))
    assertEquals(SkipSegmentType.INTRO, classify("Generique"))
    assertEquals(SkipSegmentType.INTRO, classify("Générique de début"))
    assertEquals(SkipSegmentType.CREDITS, classify("EndCredits"))
    assertEquals(SkipSegmentType.PREVIEW, classify("次回予告"))
  }

  @Test
  fun latinKeywordsMatchWholeWordsOnly() {
    assertNull(classify("Introspection"))
    assertEquals(SkipSegmentType.INTRO, classify("Intro"))
  }

  @Test
  fun postCreditsScenesAreNotSkipped() {
    assertNull(classify("Post-Credits Scene"))
    assertNull(classify("PostCredits"))
    assertNull(classify("Mid credits stinger"))
    assertNull(classify("エンドロール後"))
    assertNull(classify("Scène post-générique"))
  }

  @Test
  fun chaptersMatchingIntroAndCreditsAreIntros() {
    assertEquals(SkipSegmentType.INTRO, classify("Opening Credits"))
    assertEquals(SkipSegmentType.INTRO, classify("Intro / Credits"))
    // Without an intro keyword, opening credits are still not end credits.
    assertNull(classify("Opening Credits", intro = emptyList()))
    assertEquals(SkipSegmentType.CREDITS, classify("Credits", intro = emptyList()))
  }

  @Test
  fun recapStillWins() {
    assertEquals(SkipSegmentType.RECAP, classify("Recap + Opening"))
  }
}
