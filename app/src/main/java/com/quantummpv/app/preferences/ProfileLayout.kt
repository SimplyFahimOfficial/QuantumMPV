/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.preferences

/** The profile page's shelves, in their default order (mpvRx b556889c, e8b3d579). */
enum class ProfileSection(
  val visibleByDefault: Boolean,
) {
  CONTINUE_WATCHING(false),
  RECENTS(true),
  RECENTLY_ADDED(false),
  PLAYLISTS(true),
  STATISTICS(true),
}

/** One shelf and whether it is shown. */
data class ProfileSectionState(
  val section: ProfileSection,
  val visible: Boolean,
)

/**
 * Reads the saved order, `RECENTS,-PLAYLISTS,...`, where `-` hides a shelf. Unknown names are dropped and shelves
 * missing from an older value keep their default place and visibility, so an update never hides or loses one.
 */
fun parseProfileLayout(raw: String): List<ProfileSectionState> {
  val saved =
    raw
      .split(',')
      .mapNotNull { token ->
        val name = token.trim().removePrefix("-")
        ProfileSection.entries.firstOrNull { it.name == name }?.let { ProfileSectionState(it, !token.trim().startsWith("-")) }
      }.distinctBy { it.section }
  val missing = ProfileSection.entries.filter { section -> saved.none { it.section == section } }
  return missing.fold(saved) { list, section ->
    // Right after the shelf that comes before it by default, wherever the user moved that one.
    val at = list.indexOfLast { it.section.ordinal < section.ordinal } + 1
    list.toMutableList().apply { add(at, ProfileSectionState(section, section.visibleByDefault)) }
  }
}

/**
 * Whether the shelf shows. Recently added has a single switch, its opt-in setting (the Profile sections row edits that
 * setting), so its layout flag, hidden by default, is never consulted.
 */
fun ProfileSectionState.isShown(showRecentlyAdded: Boolean): Boolean = if (section == ProfileSection.RECENTLY_ADDED) showRecentlyAdded else visible

fun List<ProfileSectionState>.encode(): String = joinToString(",") { (if (it.visible) "" else "-") + it.section.name }

/** [this] with the shelf at [index] moved by [delta] places, clamped to the list. */
fun List<ProfileSectionState>.move(
  index: Int,
  delta: Int,
): List<ProfileSectionState> {
  val target = (index + delta).coerceIn(indices)
  if (index !in indices || target == index) return this
  return toMutableList().apply { add(target, removeAt(index)) }
}
