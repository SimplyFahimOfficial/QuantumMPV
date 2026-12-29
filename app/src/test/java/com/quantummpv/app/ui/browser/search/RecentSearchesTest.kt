package com.quantummpv.app.ui.browser.search

import com.quantummpv.app.preferences.preference.Preference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import org.junit.Assert.assertEquals
import org.junit.Test

class RecentSearchesTest {
  private class Stored(
    var value: String = "",
  ) : Preference<String> {
    override fun key() = SEARCH_HISTORY_KEY
    override fun get() = value
    override fun set(value: String) { this.value = value }
    override fun isSet() = value.isNotEmpty()
    override fun delete() { value = "" }
    override fun defaultValue() = ""
    override fun changes() = flowOf(value)
    override fun stateIn(scope: CoroutineScope) = error("unused")
  }

  @Test
  fun newestFirstWithoutDuplicatesAndCappedAtEight() {
    val history = Stored()
    (1..10).forEach { history.rememberSearch("q$it") }
    history.rememberSearch(" Q5 ")
    history.rememberSearch("  ")

    assertEquals(listOf("Q5", "q10", "q9", "q8", "q7", "q6", "q4", "q3"), recentSearches(history.get()))
  }
}
