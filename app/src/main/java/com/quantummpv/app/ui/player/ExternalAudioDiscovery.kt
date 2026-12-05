/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import android.content.Context
import android.net.Uri
import android.system.ErrnoException
import android.system.Os
import android.util.Log
import com.quantummpv.app.preferences.MpvConfigOverridePolicy
import com.quantummpv.app.utils.storage.FileTypeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Adds audio files that sit next to a local video under the same name (`Movie.mkv` + `Movie.mka`)
 * as unselected audio tracks. Adapted from mpvRx 45832909: it checks exact filenames and never
 * lists a directory, so it costs the same in a folder of ten files or ten thousand.
 */
internal object ExternalAudioDiscovery {
  private const val TAG = "ExternalAudioDiscovery"

  private val extensions = FileTypeUtils.AUDIO_EXTENSIONS.sorted().flatMap { listOf(it, it.uppercase(Locale.ROOT)) }

  suspend fun autoload(
    context: Context,
    generation: Long,
  ): Unit =
    withContext(Dispatchers.IO) {
      if (MpvConfigOverridePolicy.isOwnedByMpvConf("audio-file-auto")) return@withContext
      if (!PlaybackSession.isCurrentGeneration(generation)) return@withContext
      val item = PlaybackSession.state.value.currentItem ?: return@withContext
      if (item.audiobook != null || item.networkSource != null || item.isDefinitelyAudioOnly()) return@withContext
      // A music file with cover art has an image "video" track; that is not a video.
      if (TrackKeys.tracks("video").isEmpty() || PlaybackSession.getPropertyBoolean("current-tracks/video/image") == true) {
        return@withContext
      }
      val mediaFile = localFile(context, item) ?: return@withContext
      for (candidate in companionCandidates(mediaFile)) {
        currentCoroutineContext().ensureActive()
        if (!addIfAbsent(candidate.absolutePath, generation, candidate.nameWithoutExtension)) return@withContext
      }
    }

  /** Readable audio files named like [mediaFile], one per file even where names differ only by case. */
  internal fun companionCandidates(mediaFile: File): List<File> {
    val directory = mediaFile.parentFile ?: return emptyList()
    val baseName = mediaFile.nameWithoutExtension.ifBlank { return emptyList() }
    val seen = hashSetOf<Any>()
    return extensions
      .map { File(directory, "$baseName.$it") }
      .filter { it != mediaFile && it.isFile && it.canRead() && seen.add(fileIdentity(it.absolutePath) ?: it.absolutePath) }
  }

  /** False when load [generation] is over. mpv's own track list is checked, so a file is never added twice. */
  fun addIfAbsent(
    path: String,
    generation: Long,
    title: String? = null,
  ): Boolean {
    val identity = fileIdentity(path)
    return PlaybackSession.addExternalAudioForGeneration(generation, path, title) { existing ->
      existing == path || (identity != null && identity == fileIdentity(existing))
    }
  }

  private fun localFile(
    context: Context,
    item: PlaybackItem,
  ): File? {
    val original = Uri.parse(item.originalUri)
    if (original.scheme?.lowercase(Locale.ROOT) !in setOf(null, "file", "content")) return null
    return sequenceOf(item.originalUri, item.playableUri)
      .mapNotNull { source -> if (source.startsWith('/')) source else Uri.parse(source).resolveLocalPath(context) }
      .map(::File)
      .firstOrNull(File::isAbsolute)
  }

  /** Device and inode, so `/sdcard/a.mka`, `/storage/emulated/0/a.mka` and an open `fd://` compare equal. */
  private fun fileIdentity(path: String): Pair<Long, Long>? {
    val localPath =
      when {
        path.startsWith('/') -> path
        path.startsWith("file://") -> Uri.parse(path).path
        path.startsWith("fd://") -> path.removePrefix("fd://").toIntOrNull()?.let { "/proc/self/fd/$it" }
        else -> null
      } ?: return null
    return try {
      Os.stat(localPath).let { it.st_dev to it.st_ino }
    } catch (error: ErrnoException) {
      Log.d(TAG, "Could not inspect external audio path", error)
      null
    } catch (_: RuntimeException) {
      // Local unit tests run without android.system.Os.
      null
    }
  }
}
