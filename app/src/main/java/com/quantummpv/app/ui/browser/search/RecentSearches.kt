/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.browser.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.preferences.preference.Preference
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons

/** QuantumMPV's key and format: newest first, one entry per line. */
internal const val SEARCH_HISTORY_KEY = "media_search_history"
private const val MAX_RECENT_SEARCHES = 8

internal fun recentSearches(raw: String): List<String> = raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

internal fun Preference<String>.rememberSearch(query: String) {
  val trimmed = query.trim()
  if (trimmed.isEmpty()) return
  val older = recentSearches(get()).filterNot { it.equals(trimmed, ignoreCase = true) }
  set((listOf(trimmed) + older).take(MAX_RECENT_SEARCHES).joinToString("\n"))
}

/** What an empty search field shows. */
@Composable
internal fun RecentSearchList(
  history: Preference<String>,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val raw by history.collectAsState()
  val entries = recentSearches(raw)
  if (entries.isEmpty()) return
  LazyColumn(modifier = modifier.fillMaxSize()) {
    item(key = "header") {
      Row(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.ui_search_history),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.primary,
        )
        TextButton(onClick = { history.set("") }) { Text(stringResource(R.string.ui_clear_history)) }
      }
    }
    items(entries, key = { it }) { entry ->
      Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onSelect(entry) }.padding(start = 24.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(Icons.RoundedFilled.History, contentDescription = null)
        Text(
          text = entry,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
        )
        IconButton(onClick = { history.set(entries.filterNot { it == entry }.joinToString("\n")) }) {
          Icon(Icons.RoundedFilled.Close, contentDescription = stringResource(R.string.ui_search_remove_recent))
        }
      }
    }
  }
}
