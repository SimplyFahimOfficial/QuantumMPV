package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditionQualityTest {
  private val variants =
    listOf(
      EditionNode(id = 0, title = "Bitrate: 800 kbps"),
      EditionNode(id = 1, title = "Bitrate: 5.000 Mbps"),
      EditionNode(id = 2, title = "Bitrate: 2.500 Mbps"),
    )

  @Test
  fun aStreamWithOneEditionOffersNoQualityChoice() {
    assertTrue(editionQualityTracks(emptyList(), activeEdition = null).isEmpty())
    assertTrue(editionQualityTracks(variants.take(1), activeEdition = 0).isEmpty())
  }

  @Test
  fun variantsAreListedHighestBitrateFirstAndKeepTheirEditionIndex() {
    val tracks = editionQualityTracks(variants, activeEdition = 0)

    assertEquals(listOf(1, 2, 0), tracks.map { it.editionIndex })
    assertEquals(listOf(5_000_000L, 2_500_000L, 800_000L), tracks.map { it.effectiveBitrate })
    assertTrue(tracks.all { it.isVideo })
  }

  @Test
  fun aQualityRowKeepsTheGenerationThatCreatedIt() {
    val oldTracks = editionQualityTracks(variants, activeEdition = 0, generation = 41)
    val newTracks = editionQualityTracks(variants, activeEdition = 0, generation = 42)
    assertTrue(oldTracks.all { it.editionGeneration == 41L })
    assertTrue(newTracks.all { it.editionGeneration == 42L })
    assertEquals(oldTracks.map { it.editionIndex }, newTracks.map { it.editionIndex })
  }

  @Test
  fun onlyTheActiveEditionIsSelected() {
    val tracks = editionQualityTracks(variants, activeEdition = 2)

    assertEquals(listOf(2), tracks.filter { it.isSelected }.map { it.editionIndex })
  }

  @Test
  fun idsAreUniqueAndCannotCollideWithRealTrackIds() {
    val ids = editionQualityTracks(variants, activeEdition = null).map { it.id }

    assertEquals(ids.size, ids.toSet().size)
    assertTrue(ids.all { it < 0 })
  }

  @Test
  fun anEditionWithoutIdOrTitleStillGetsAnEntry() {
    val tracks = editionQualityTracks(listOf(EditionNode(), EditionNode(title = " ")), activeEdition = 1)

    assertEquals(listOf(0, 1), tracks.map { it.editionIndex })
    assertEquals(listOf("#1", "#2"), tracks.map { it.title })
    assertEquals(listOf(false, true), tracks.map { it.isSelected })
  }
}
