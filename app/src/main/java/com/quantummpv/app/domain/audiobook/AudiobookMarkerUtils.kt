/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.audiobook

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import com.quantummpv.app.database.dao.AudiobookDao
import com.quantummpv.app.ui.player.resolveUri
import com.quantummpv.app.utils.logging.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object AudiobookMarkerUtils {
  private const val TAG = "AudiobookMarkerUtils"

  private val knownAudiobookPaths = ConcurrentHashMap.newKeySet<String>()
  private val knownAudiobookDirectories = ConcurrentHashMap.newKeySet<String>()

  // Keyed by the plain absolute path. Library scans ask about the same few directories once per
  // media row, and resolving a canonical path costs several filesystem calls on every lookup.
  private val rawDirectoryCache = ConcurrentHashMap<String, Boolean>()

  fun clearCache() {
    rawDirectoryCache.clear()
  }

  fun registerAudiobookPath(pathOrUri: String?) {
    if (pathOrUri.isNullOrBlank()) return
    var added = knownAudiobookPaths.add(pathOrUri)
    val dirPath =
      when {
        pathOrUri.startsWith("content://") -> null
        else -> {
          // A single imported file hides only itself; its folder may hold everything else the user has.
          File(pathOrUri).takeIf { it.isDirectory }?.absolutePath
        }
      }
    if (dirPath != null) {
      added = knownAudiobookDirectories.add(dirPath.trimEnd('/')) || added
    }
    // A newly known audiobook can turn earlier negative answers positive.
    if (added) rawDirectoryCache.clear()
  }

  fun isAudiobookDirectory(directory: File?): Boolean {
    if (directory == null) return false
    val rawKey = directory.absolutePath
    rawDirectoryCache[rawKey]?.let { return it }
    val result = resolveAudiobookDirectory(directory)
    rawDirectoryCache[rawKey] = result
    return result
  }

  // Only imported folders count. 2.x wrote a marker beside every imported file and never hid anything
  // for it, so reading markers from disk would make whole folders disappear after the upgrade.
  private fun resolveAudiobookDirectory(directory: File): Boolean {
    val path = runCatching { directory.canonicalPath }.getOrElse { directory.absolutePath }.trimEnd('/')
    return knownAudiobookDirectories.any { path == it || path.startsWith("$it/") }
  }

  /**
   * [isAudiobookPath] for a path known to be a media file (a MediaStore row). Its parent is derived
   * from the string, so a library scan costs no filesystem call per file, only one per directory.
   */
  fun isAudiobookMediaFile(path: String?): Boolean {
    if (path.isNullOrBlank()) return false
    val parent = path.trimEnd('/').substringBeforeLast('/', "")
    if (parent.isEmpty() || path.contains("://")) return isAudiobookPath(path)
    if (knownAudiobookPaths.contains(path)) return true
    if (knownAudiobookDirectories.any { parent == it || parent.startsWith("$it/") }) return true
    return isAudiobookDirectory(File(parent))
  }

  /** [isAudiobookPath] for a path known to be a directory, without a per-call filesystem check. */
  fun isAudiobookDirectoryPath(path: String?): Boolean {
    if (path.isNullOrBlank()) return false
    if (path.contains("://")) return isAudiobookPath(path)
    if (knownAudiobookPaths.contains(path)) return true
    val cleanPath = path.trimEnd('/')
    if (knownAudiobookDirectories.any { cleanPath == it || cleanPath.startsWith("$it/") }) return true
    return isAudiobookDirectory(File(path))
  }

  fun isAudiobookPath(path: String?): Boolean {
    if (path.isNullOrBlank()) return false

    if (knownAudiobookPaths.contains(path)) return true

    val cleanPath = path.trimEnd('/')
    if (knownAudiobookDirectories.any { cleanPath == it || cleanPath.startsWith("$it/") }) {
      return true
    }

    val file = File(path)
    val dir = if (file.isDirectory) file else file.parentFile
    return isAudiobookDirectory(dir)
  }

  fun resolveUriToDirectory(
    context: Context,
    uri: Uri?,
  ): File? {
    if (uri == null) return null
    return runCatching {
      if (DocumentsContract.isTreeUri(uri)) {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        when {
          docId.startsWith("primary:") -> {
            val relPath = docId.substringAfter("primary:")
            File("/storage/emulated/0/$relPath").takeIf { it.exists() }
              ?: File(Environment.getExternalStorageDirectory(), relPath).takeIf { it.exists() }
          }
          docId.contains(":") -> {
            val volume = docId.substringBefore(":")
            val relPath = docId.substringAfter(":")
            File("/storage/$volume/$relPath").takeIf { it.exists() }
          }
          else -> null
        }
      } else {
        val resolved = uri.resolveUri(context, allowFdFallback = false)
        if (resolved != null) {
          val f = File(resolved)
          if (f.isDirectory) f else f.parentFile
        } else {
          val path = uri.path
          if (path != null) {
            val f = File(path)
            if (f.isDirectory) f else f.parentFile
          } else {
            null
          }
        }
      }
    }.getOrNull()
  }

  /** Remembers an imported folder, so its files stay out of the video and music libraries. */
  fun registerFolder(
    context: Context,
    folderUri: Uri?,
  ) {
    val dir = resolveUriToDirectory(context, folderUri)?.takeIf { it.isDirectory } ?: return
    registerAudiobookPath(dir.absolutePath)
  }

  suspend fun syncKnownAudiobooks(
    context: Context,
    dao: AudiobookDao,
  ) {
    val _ =
      runCatching {
        val tracks = dao.getAllTracks()
        val books = dao.getAllBooks()

        books.forEach { book ->
          val uri = runCatching { Uri.parse(book.sourceKey) }.getOrNull()
          // A folder import's key is its tree; a file import's key is only a digest.
          if (uri != null && DocumentsContract.isTreeUri(uri)) registerFolder(context, uri)
        }

        tracks.forEach { track ->
          registerAudiobookPath(track.uri)
          val uri = runCatching { Uri.parse(track.uri) }.getOrNull() ?: return@forEach
          registerAudiobookPath(uri.resolveUri(context, allowFdFallback = false))
        }

        clearCache()
      }
  }
}
