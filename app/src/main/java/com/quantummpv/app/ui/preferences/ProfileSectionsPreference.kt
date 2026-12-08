/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.preferences

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.preferences.AppearancePreferences
import com.quantummpv.app.preferences.ProfileSection
import com.quantummpv.app.preferences.encode
import com.quantummpv.app.preferences.move
import com.quantummpv.app.preferences.parseProfileLayout
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons

/** Order and show the profile's shelves (mpvRx b556889c). Recently added keeps its existing switch. */
@Composable
internal fun ProfileSectionsPreference(preferences: AppearancePreferences) {
  val raw by preferences.profileLayout.collectAsState()
  val showRecentlyAdded by preferences.showRecentlyAddedShelf.collectAsState()
  val layout = remember(raw) { parseProfileLayout(raw) }
  Text(
    text = stringResource(R.string.pref_profile_sections_title),
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.settingsSearchTarget(R.string.pref_profile_sections_title).padding(horizontal = 16.dp, vertical = 8.dp),
  )
  layout.forEachIndexed { index, state ->
    val label = stringResource(state.section.labelRes())
    val visible = if (state.section == ProfileSection.RECENTLY_ADDED) showRecentlyAdded else state.visible
    Row(
      modifier =
        Modifier
          .padding(start = 16.dp, end = 8.dp)
          .then(
            if (state.section == ProfileSection.RECENTLY_ADDED) {
              Modifier.settingsSearchTarget(R.string.pref_appearance_recently_added_shelf_title)
            } else {
              Modifier
            },
          ),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
      IconButton(onClick = { preferences.profileLayout.set(layout.move(index, -1).encode()) }, enabled = index > 0) {
        Icon(Icons.RoundedFilled.KeyboardArrowUp, contentDescription = stringResource(R.string.pref_profile_section_move_up, label))
      }
      IconButton(onClick = { preferences.profileLayout.set(layout.move(index, 1).encode()) }, enabled = index < layout.lastIndex) {
        Icon(Icons.RoundedFilled.KeyboardArrowDown, contentDescription = stringResource(R.string.pref_profile_section_move_down, label))
      }
      Switch(
        checked = visible,
        onCheckedChange = { on ->
          if (state.section == ProfileSection.RECENTLY_ADDED) {
            preferences.showRecentlyAddedShelf.set(on)
          } else {
            preferences.profileLayout.set(layout.toMutableList().apply { this[index] = state.copy(visible = on) }.encode())
          }
        },
      )
    }
  }
  Text(
    text = stringResource(R.string.pref_profile_sections_summary),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.outline,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
  )
}

private fun ProfileSection.labelRes(): Int =
  when (this) {
    ProfileSection.CONTINUE_WATCHING -> R.string.library_insights_continue_watching
    ProfileSection.RECENTS -> R.string.pref_advanced_enable_recently_played_title
    ProfileSection.RECENTLY_ADDED -> R.string.profile_recently_added
    ProfileSection.PLAYLISTS -> R.string.ui_playlists
    ProfileSection.STATISTICS -> R.string.watch_stats_title
  }
