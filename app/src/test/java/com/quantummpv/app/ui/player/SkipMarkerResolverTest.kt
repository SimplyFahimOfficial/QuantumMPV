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

  private fun segment(
    type: SkipSegmentType,
    start: Double,
    end: Double,
    source: String,
  ) = SkipSegment(type = type, startSeconds = start, endSeconds = end, source = source)

  @Test
  fun providerSegmentsOverrideOverlappingChapterMarkers() {
    val chapterIntro = segment(SkipSegmentType.INTRO, 590.0, 640.0, "chapter")
    val providerIntro = segment(SkipSegmentType.INTRO, 600.0, 690.0, "introdb")

    val merged = SkipMarkerResolver.mergeWithPrecedence(listOf(chapterIntro, providerIntro))

    assertEquals(listOf(providerIntro), merged)
  }

  @Test
  fun skipDbTakesPrecedenceOverOtherProviders() {
    val introDb = segment(SkipSegmentType.INTRO, 10.0, 90.0, "introdb")
    val skipDb = segment(SkipSegmentType.INTRO, 20.0, 95.0, "skipdb")

    assertEquals(listOf(skipDb), SkipMarkerResolver.mergeWithPrecedence(listOf(introDb, skipDb)))
  }

  @Test
  fun coalescesOverlappingSegmentsFromTheSameSourceAndType() {
    val first = segment(SkipSegmentType.CREDITS, 1300.0, 1380.0, "introdb")
    val second = segment(SkipSegmentType.CREDITS, 1350.0, 1420.0, "introdb")
    val otherSource = segment(SkipSegmentType.CREDITS, 1390.0, 1450.0, "chapter")

    val merged = SkipMarkerResolver.mergeWithPrecedence(listOf(first, second, otherSource))

    assertEquals(1, merged.size)
    assertEquals(1300.0, merged.single().startSeconds)
    assertEquals(1420.0, merged.single().endSeconds)
    assertEquals("introdb", merged.single().source)
  }

  @Test
  fun overlappingDifferentTypesKeepTheMoreSpecificCue() {
    val outro = segment(SkipSegmentType.OUTRO, 1300.0, 1400.0, "introdb")
    val credits = segment(SkipSegmentType.CREDITS, 1320.0, 1390.0, "introdb")
    val preview = segment(SkipSegmentType.PREVIEW, 1410.0, 1440.0, "theintrodb")

    val merged = SkipMarkerResolver.mergeWithPrecedence(listOf(outro, credits, preview))

    assertEquals(listOf(credits, preview), merged)
  }

  @Test
  fun nonOverlappingCuesAndInvalidCuesAreHandledDeterministically() {
    val credits = segment(SkipSegmentType.CREDITS, 1300.0, 1400.0, "skipdb")
    val recap = segment(SkipSegmentType.RECAP, 5.0, 25.0, "chapter")
    val intro = segment(SkipSegmentType.INTRO, 25.0, 90.0, "chapter")
    val invalid = segment(SkipSegmentType.INTRO, 100.0, 100.0, "skipdb")

    val merged = SkipMarkerResolver.mergeWithPrecedence(listOf(credits, invalid, intro, recap))

    assertEquals(listOf(recap, intro, credits), merged)
  }
}
