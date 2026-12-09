package com.quantummpv.app.ui.preferences

import com.quantummpv.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSettingsFavoritesTest {
  // Stands in for Resources.getResourceEntryName, which unit tests do not have.
  private val entryName = { id: Int -> if (id == R.string.pref_format_badges_title) "pref_format_badges_title" else "id$id" }

  @Test
  fun aPinnedSettingIsSavedByNameAndFoundAgain() {
    val key = "${PlayerControlsPreferencesScreen.javaClass.name}|pref_format_badges_title"
    val pinned = SearchablePreferences.favorites(setOf(key), entryName)
    assertTrue(pinned.isNotEmpty())
    assertTrue(pinned.all { it.titleRes == R.string.pref_format_badges_title && it.favoriteKey(entryName) == key })
  }

  @Test
  fun unknownKeysFromAnOlderVersionAreIgnored() {
    assertEquals(emptyList<SearchablePreference>(), SearchablePreferences.favorites(setOf("gone|pref_removed"), entryName))
  }
}
