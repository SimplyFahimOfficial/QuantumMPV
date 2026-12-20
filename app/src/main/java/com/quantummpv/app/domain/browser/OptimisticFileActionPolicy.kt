/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.browser

/** One browser entry as the file list shows it. */
data class BrowserEntry(
  val path: String,
  val displayName: String,
  val isDirectory: Boolean,
  val parentPath: String,
)

/** An optimistic move/copy/rename/delete the user sees immediately, keyed by its target paths. */
sealed interface OptimisticAction {
  data class Move(val from: BrowserEntry, val to: BrowserEntry) : OptimisticAction
  data class Delete(val entry: BrowserEntry) : OptimisticAction
  data class Rename(val entry: BrowserEntry, val newName: String) : OptimisticAction
}

/** Result of committing or rolling back an optimistic action against the visible list. */
data class OptimisticListState(
  val entries: List<BrowserEntry>,
  val pending: List<OptimisticAction>,
)

/** Applies optimistic list changes immediately and restores the previous order on failure or undo. */
object OptimisticFileActionPolicy {
  fun apply(entries: List<BrowserEntry>, action: OptimisticAction): OptimisticListState {
    val updated = when (action) {
      is OptimisticAction.Move -> entries.filter { it.path != action.from.path } + action.to
      is OptimisticAction.Delete -> entries.filter { it.path != action.entry.path }
      is OptimisticAction.Rename -> entries.map {
        if (it.path == action.entry.path) it.copy(displayName = action.newName) else it
      }
    }
    return OptimisticListState(updated, listOf(action))
  }

  /** Failure rolls the list back to [before] and clears the pending action. */
  fun rollback(before: List<BrowserEntry>, failed: OptimisticAction): OptimisticListState =
    OptimisticListState(before, emptyList())

  /** Undo of a committed optimistic action re-applies its inverse on the current list. */
  fun undo(current: List<BrowserEntry>, committed: List<OptimisticAction>): List<BrowserEntry> {
    var entries = current
    for (action in committed.asReversed()) {
      entries = when (action) {
        is OptimisticAction.Move -> entries.filter { it.path != action.to.path } + action.from
        is OptimisticAction.Delete -> if (entries.any { it.path == action.entry.path }) entries else entries + action.entry
        is OptimisticAction.Rename -> entries.map {
          if (it.path == action.entry.path) it.copy(displayName = action.entry.displayName) else it
        }
      }
    }
    return entries
  }

  /** Deletion undo targets a single snackbar; actions older than this window are no longer offered. */
  fun canUndo(nowMs: Long, actionAtMs: Long, windowMs: Long = 8_000L): Boolean =
    nowMs >= actionAtMs && nowMs - actionAtMs <= windowMs
}
