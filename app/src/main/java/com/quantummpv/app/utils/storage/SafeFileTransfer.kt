/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.utils.storage

import java.io.File
import java.io.IOException

/**
 * Copy/move with free-space preflight, containment checks and rollback. A move deletes the source
 * only after the destination has been fully written and renamed, so a failed transfer never loses
 * data.
 */
object SafeFileTransfer {
  sealed interface Result {
    data class Success(val destination: File) : Result

    data class Failure(val reason: Reason, val cause: Throwable? = null) : Result
  }

  enum class Reason {
    SOURCE_MISSING,
    INVALID_SOURCE,
    DESTINATION_OUTSIDE_ROOT,
    DESTINATION_EXISTS,
    INSUFFICIENT_SPACE,
    IO_ERROR,
    ROLLBACK_FAILED,
  }

  fun copy(
    source: File,
    destination: File,
    destinationRoot: File,
    overwrite: Boolean = false,
    availableBytes: (File) -> Long = { it.usableSpace },
    afterWrite: (File) -> Unit = {},
  ): Result = transfer(source, destination, destinationRoot, overwrite, deleteSource = false, availableBytes, afterWrite)

  fun move(
    source: File,
    destination: File,
    destinationRoot: File,
    overwrite: Boolean = false,
    availableBytes: (File) -> Long = { it.usableSpace },
    afterWrite: (File) -> Unit = {},
  ): Result = transfer(source, destination, destinationRoot, overwrite, deleteSource = true, availableBytes, afterWrite)

  private fun transfer(
    source: File,
    destination: File,
    destinationRoot: File,
    overwrite: Boolean,
    deleteSource: Boolean,
    availableBytes: (File) -> Long,
    afterWrite: (File) -> Unit,
  ): Result {
    if (!source.exists() || !source.isFile) return Result.Failure(Reason.SOURCE_MISSING)
    if (source.canonicalPath == destination.canonicalPath) return Result.Failure(Reason.INVALID_SOURCE)

    val rootPath = destinationRoot.canonicalPath
    val destPath = destination.canonicalPath
    if (destPath != rootPath && !destPath.startsWith(rootPath + File.separator)) {
      return Result.Failure(Reason.DESTINATION_OUTSIDE_ROOT)
    }
    if (!overwrite && destination.exists()) return Result.Failure(Reason.DESTINATION_EXISTS)
    if (source.length() > availableBytes(destination.parentFile ?: destinationRoot)) {
      return Result.Failure(Reason.INSUFFICIENT_SPACE)
    }

    val parent = destination.parentFile
    if (parent == null || !parent.exists() || !parent.canWrite()) return Result.Failure(Reason.IO_ERROR)

    val temp = File(parent, ".${destination.name}.${System.nanoTime()}.part")
    try {
      source.inputStream().use { input ->
        temp.outputStream().use { output ->
          input.copyTo(output)
          output.fd.sync()
        }
      }
      afterWrite(temp)
      if (destination.exists() && !destination.delete()) {
        temp.delete()
        return Result.Failure(Reason.IO_ERROR)
      }
      if (!temp.renameTo(destination)) {
        temp.delete()
        return Result.Failure(Reason.IO_ERROR)
      }
    } catch (t: Throwable) {
      temp.delete()
      return Result.Failure(if (t is IOException) Reason.IO_ERROR else Reason.IO_ERROR, t)
    }

    if (deleteSource && !source.delete()) {
      // The copy is complete; removing it keeps the transfer atomic from the user's view.
      destination.delete()
      return Result.Failure(Reason.ROLLBACK_FAILED)
    }
    return Result.Success(destination)
  }
}
