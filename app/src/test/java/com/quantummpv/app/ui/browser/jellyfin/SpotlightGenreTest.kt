package com.quantummpv.app.ui.browser.jellyfin

import com.quantummpv.app.domain.jellyfin.JellyfinItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotlightGenreTest {
  private fun item(
    id: String,
    vararg genres: String,
  ) = JellyfinItem(id = id, name = id, type = "Movie", genres = genres.toList())

  @Test
  fun theGenreMostTitlesShareWinsWithAStableTieBreak() {
    val items = listOf(item("a", "Drama", "Crime"), item("b", "Crime"), item("c", "Drama", "Drama"), item("a", "Drama"))
    // "a" counts once and "c" names Drama twice, so Drama and Crime tie at 2 and the first name wins.
    assertEquals("Crime", spotlightGenre(items))
    assertNull(spotlightGenre(listOf(item("a", "Drama"), item("b", "Comedy"))))
    assertNull(spotlightGenre(listOf(item("a", "A|B"), item("b", "A|B"))))
  }
}
