/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.utils.storage

import java.io.File
import java.nio.file.Files

/**
 * Deletes inside a folder without ever following a symbolic link: a link is removed as a link, so a
 * link to another folder cannot empty that folder. With [deletes] set, only matching files go, in every
 * subfolder (mpvRx ea95208b), and folders left empty are removed; everything else stays.
 */
internal object FolderDeletion {
  data class Outcome(
    val deletedAny: Boolean,
    val complete: Boolean,
  )

  /** True for a symbolic link, whatever it points to. Folder copy and move use the same rule as deletion. */
  fun isLink(file: File): Boolean = Files.isSymbolicLink(file.toPath())

  /** Removes [root] and everything under it. */
  fun deleteAll(root: File): Outcome = walk(root, deletes = null)

  /** Removes the files [deletes] accepts anywhere under [root], then the folders that became empty. */
  fun deleteMatching(
    root: File,
    deletes: (File) -> Boolean,
  ): Outcome = walk(root, deletes)

  private fun walk(
    root: File,
    deletes: ((File) -> Boolean)?,
  ): Outcome {
    if (!root.isDirectory || isLink(root)) return Outcome(deletedAny = false, complete = false)
    var deletedAny = false
    var complete = true

    fun remove(file: File) {
      if (file.delete()) deletedAny = true else complete = false
    }
    root
      .walkBottomUp()
      .onEnter { directory ->
        // A link to a folder is not entered; in delete-all mode the link itself goes.
        val link = directory != root && isLink(directory)
        if (link && deletes == null) remove(directory)
        !link
      }.onFail { _, _ -> complete = false }
      .forEach { file ->
        val link = isLink(file)
        when {
          deletes == null -> remove(file)
          link || file.isFile -> if (!link && deletes(file)) remove(file)
          file == root -> Unit
          else ->
            when (file.list()?.isEmpty()) {
              true -> if (!file.delete()) complete = false
              null -> complete = false
              false -> Unit
            }
        }
      }
    return Outcome(deletedAny, complete)
  }
}
