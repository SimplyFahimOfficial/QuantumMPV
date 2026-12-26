/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import android.content.Intent
import android.net.Uri
import com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity
import com.quantummpv.app.utils.media.HttpUtils
import com.quantummpv.app.utils.media.fileExtension
import com.quantummpv.app.utils.storage.FileTypeUtils
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

private val nextPlaybackQueueEntryId = java.util.concurrent.atomic.AtomicLong(1L)

enum class RepeatMode {
  OFF,
  ONE,
  ALL,
}

enum class PlaybackPhase {
  UNINITIALIZED,
  INITIALIZING,
  IDLE,
  LOADING,
  READY,
  BACKGROUND,
  STOPPING,
  ERROR,
}

/** Metadata needed to reopen a saved network item without putting credentials in a URI. */
data class NetworkPlaybackSource(
  val connectionId: Long,
  val relativePath: String,
)

/**
 * One self-contained queue item. Keeping these values together prevents URI/title/network path
 * lists from drifting out of alignment when a queue is moved or played in the background.
 */
data class PlaybackItem(
  val stableId: String,
  val originalUri: String,
  val playableUri: String = originalUri,
  val title: String? = null,
  val artist: String? = null,
  val mimeType: String? = null,
  val headers: Map<String, String> = emptyMap(),
  /** Headers supplied before URI-derived Referer/User-Agent fallbacks are added. */
  val callerSuppliedHeaders: Map<String, String> = headers,
  val networkSource: NetworkPlaybackSource? = null,
  val playlistItemId: Int? = null,
  val artworkUri: String? = null,
  val durationSeconds: Int? = null,
  /** File index inside a multi-file torrent; lets a series episode restart its stream. */
  val torrentFileIndex: Int? = null,
  val audiobook: AudiobookPlaybackInfo? = null,
  /** Jellyfin identity for this queue item only; other queue items never inherit it. */
  val jellyfinIdentity: JellyfinResourceIdentity? = null,
  /** UI identity of this queue entry: copies and moves keep it, even for the same media twice (mpvRx 1f40eb7c). */
  val queueEntryId: Long = nextPlaybackQueueEntryId.getAndIncrement(),
) {
  /** True while this torrent episode still points at its magnet/torrent source instead of a live stream URL. */
  fun requiresTorrentResolution(): Boolean = torrentFileIndex != null && playableUri == originalUri

  companion object {
    fun fromUri(
      uri: String,
      stableId: String? = null,
      playableUri: String = uri,
      title: String? = null,
      artist: String? = null,
      mimeType: String? = null,
      headers: Map<String, String> = emptyMap(),
      callerSuppliedHeaders: Map<String, String> = headers,
      networkSource: NetworkPlaybackSource? = null,
      playlistItemId: Int? = null,
      artworkUri: String? = null,
      durationSeconds: Int? = null,
      jellyfinIdentity: JellyfinResourceIdentity? = null,
    ): PlaybackItem =
      PlaybackItem(
        stableId =
          stableId
            ?: networkSource?.let { PlaybackIdentity.forNetwork(it.connectionId, it.relativePath) }
            ?: PlaybackIdentity.forUri(uri),
        originalUri = uri,
        playableUri = playableUri,
        title = title,
        artist = artist,
        mimeType = mimeType,
        headers = headers,
        callerSuppliedHeaders = callerSuppliedHeaders,
        networkSource = networkSource,
        playlistItemId = playlistItemId,
        artworkUri = artworkUri,
        durationSeconds = durationSeconds,
        jellyfinIdentity = jellyfinIdentity,
      )
  }
}

internal enum class DeclaredPlaybackMediaKind {
  AUDIO,
  VIDEO,
  UNKNOWN,
}

internal fun PlaybackItem.declaredMediaKind(): DeclaredPlaybackMediaKind {
  if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return DeclaredPlaybackMediaKind.AUDIO
  if (mimeType?.startsWith("video/", ignoreCase = true) == true) return DeclaredPlaybackMediaKind.VIDEO

  val extensions =
    sequenceOf(originalUri, playableUri, title)
      .filterNotNull()
      .map(String::fileExtension)
      .filter(String::isNotBlank)
      .toSet()
  if (extensions.any(FileTypeUtils.VIDEO_EXTENSIONS::contains)) return DeclaredPlaybackMediaKind.VIDEO
  if (extensions.any(FileTypeUtils.AUDIO_EXTENSIONS::contains)) return DeclaredPlaybackMediaKind.AUDIO
  if (sequenceOf(originalUri, playableUri).any { candidate ->
      candidate.contains("/Audio/", ignoreCase = true) ||
        candidate.contains("includeItemTypes=Audio", ignoreCase = true)
    } ||
    HttpUtils.isDirectRadioUrl(Uri.parse(originalUri)) ||
    (playableUri != originalUri && HttpUtils.isDirectRadioUrl(Uri.parse(playableUri)))
  ) {
    return DeclaredPlaybackMediaKind.AUDIO
  }
  return DeclaredPlaybackMediaKind.UNKNOWN
}

data class AudiobookPlaybackInfo(val bookId: Long, val trackId: Long)

internal fun PlaybackItem.isDefinitelyAudioOnly(): Boolean =
  declaredMediaKind() == DeclaredPlaybackMediaKind.AUDIO

internal enum class PlaybackVideoSelection {
  DISABLED,
  IMMEDIATE,
  DEFERRED,
}

internal fun PlaybackItem.videoSelection(): PlaybackVideoSelection =
  when (declaredMediaKind()) {
    DeclaredPlaybackMediaKind.AUDIO -> PlaybackVideoSelection.DISABLED
    DeclaredPlaybackMediaKind.VIDEO,
    DeclaredPlaybackMediaKind.UNKNOWN,
    -> PlaybackVideoSelection.IMMEDIATE
  }

data class PlaybackQueueState(
  val items: List<PlaybackItem> = emptyList(),
  val currentIndex: Int = -1,
  val isExplicitQueue: Boolean = false,
  val isM3u: Boolean = false,
  val repeatMode: RepeatMode = RepeatMode.OFF,
  val shuffleEnabled: Boolean = false,
  val shuffleOrder: List<Int> = emptyList(),
  val shufflePosition: Int = -1,
) {
  val currentItem: PlaybackItem?
    get() = items.getOrNull(currentIndex)

  val hasItems: Boolean
    get() = items.isNotEmpty()

  /** Several files queued only so autoplay has a next one; skip and shuffle controls leave it alone. */
  val isAutoplayOnly: Boolean
    get() = !isExplicitQueue && items.size > 1

  /** Whether titles come from the queue: after it advances, the launch intent names the previous file. */
  val namesItsItems: Boolean
    get() = isExplicitQueue || isAutoplayOnly

  /** Shuffle reorders only a queue the user chose; one built for autoplay plays in order. */
  val shuffles: Boolean
    get() = shuffleEnabled && isExplicitQueue

  /** True when the current item starts over at its end instead of the queue moving on. */
  val repeatsCurrentItem: Boolean
    get() = repeatMode == RepeatMode.ONE || (repeatMode == RepeatMode.ALL && !isExplicitQueue)
}

internal object PlaybackQueueReducer {
  fun replace(
    previous: PlaybackQueueState,
    items: List<PlaybackItem>,
    requestedIndex: Int,
    isExplicitQueue: Boolean,
    isM3u: Boolean,
  ): PlaybackQueueState {
    if (items.isEmpty()) {
      return previous.copy(
        items = emptyList(),
        currentIndex = -1,
        isExplicitQueue = false,
        isM3u = false,
        shuffleOrder = emptyList(),
        shufflePosition = -1,
      )
    }

    val index = requestedIndex.coerceIn(items.indices)
    return rebuildShuffle(
      previous.copy(
        items = items.toList(),
        currentIndex = index,
        isExplicitQueue = isExplicitQueue,
        isM3u = isM3u,
      ),
    )
  }

  fun select(
    previous: PlaybackQueueState,
    index: Int,
  ): PlaybackQueueState? {
    if (index !in previous.items.indices) return null
    val selected = previous.copy(currentIndex = index)
    if (!selected.shuffleEnabled) return selected

    val existingPosition = selected.shuffleOrder.indexOf(index)
    return if (existingPosition >= 0) {
      selected.copy(shufflePosition = existingPosition)
    } else {
      rebuildShuffle(selected)
    }
  }

  fun move(
    previous: PlaybackQueueState,
    from: Int,
    to: Int,
  ): PlaybackQueueState? {
    if (from !in previous.items.indices || to !in previous.items.indices) return null
    if (from == to) return previous

    val reordered = previous.items.toMutableList()
    reordered.add(to, reordered.removeAt(from))
    val newCurrentIndex =
      when {
        from == previous.currentIndex -> to
        from < previous.currentIndex && to >= previous.currentIndex -> previous.currentIndex - 1
        from > previous.currentIndex && to <= previous.currentIndex -> previous.currentIndex + 1
        else -> previous.currentIndex
      }

    return rebuildShuffle(previous.copy(items = reordered, currentIndex = newCurrentIndex))
  }

  fun insertNext(
    previous: PlaybackQueueState,
    additions: List<PlaybackItem>,
  ): PlaybackQueueState? = insert(previous, additions, playNext = true)

  fun append(
    previous: PlaybackQueueState,
    additions: List<PlaybackItem>,
  ): PlaybackQueueState? = insert(previous, additions, playNext = false)

  fun setRepeatMode(
    previous: PlaybackQueueState,
    repeatMode: RepeatMode,
  ): PlaybackQueueState = previous.copy(repeatMode = repeatMode)

  fun setShuffleEnabled(
    previous: PlaybackQueueState,
    enabled: Boolean,
  ): PlaybackQueueState =
    if (previous.shuffleEnabled == enabled) {
      previous
    } else if (enabled) {
      rebuildShuffle(previous.copy(shuffleEnabled = true))
    } else {
      previous.copy(
        shuffleEnabled = false,
        shuffleOrder = emptyList(),
        shufflePosition = -1,
      )
    }

  fun next(previous: PlaybackQueueState): PlaybackQueueState? = advance(previous, forward = true)

  fun previous(previous: PlaybackQueueState): PlaybackQueueState? = advance(previous, forward = false)

  fun hasNext(previous: PlaybackQueueState): Boolean = peek(previous, forward = true) != null

  fun hasPrevious(previous: PlaybackQueueState): Boolean = peek(previous, forward = false) != null

  fun peekNext(previous: PlaybackQueueState): PlaybackItem? = peek(previous, forward = true)

  fun peekPrevious(previous: PlaybackQueueState): PlaybackItem? = peek(previous, forward = false)

  private fun advance(
    previous: PlaybackQueueState,
    forward: Boolean,
  ): PlaybackQueueState? {
    if (previous.items.isEmpty()) return null

    val prepared = if (previous.shuffleEnabled && previous.shuffleOrder.size != previous.items.size) {
      rebuildShuffle(previous)
    } else {
      previous
    }

    val nextIndex = peekIndex(prepared, forward) ?: return null
    return if (prepared.shuffles) {
      prepared.copy(
        currentIndex = prepared.shuffleOrder[nextIndex],
        shufflePosition = nextIndex,
      )
    } else {
      prepared.copy(currentIndex = nextIndex)
    }
  }

  private fun peek(
    previous: PlaybackQueueState,
    forward: Boolean,
  ): PlaybackItem? {
    if (previous.items.isEmpty()) return null
    val prepared = if (previous.shuffleEnabled && previous.shuffleOrder.size != previous.items.size) {
      rebuildShuffle(previous)
    } else {
      previous
    }
    val nextIndex = peekIndex(prepared, forward) ?: return null
    val itemIndex = if (prepared.shuffles) prepared.shuffleOrder[nextIndex] else nextIndex
    return prepared.items.getOrNull(itemIndex)
  }

  private fun peekIndex(
    state: PlaybackQueueState,
    forward: Boolean,
  ): Int? {
    val position = if (state.shuffles) state.shufflePosition else state.currentIndex
    val lastIndex = if (state.shuffles) state.shuffleOrder.lastIndex else state.items.lastIndex
    if (position !in 0..lastIndex) return null

    return if (forward) {
      when {
        position < lastIndex -> position + 1
        state.repeatMode == RepeatMode.ALL -> 0
        else -> null
      }
    } else {
      when {
        position > 0 -> position - 1
        state.repeatMode == RepeatMode.ALL -> lastIndex
        else -> null
      }
    }
  }

  private fun insert(
    queued: PlaybackQueueState,
    additions: List<PlaybackItem>,
    playNext: Boolean,
  ): PlaybackQueueState? {
    if (additions.isEmpty() || queued.currentIndex !in queued.items.indices) return null
    // Queueing onto an autoplay-only queue drops the files still to come, so the addition plays next. Files already
    // passed stay, which keeps the playing item's index: the player reads an index change as a new track.
    val previous =
      if (queued.isExplicitQueue) {
        queued
      } else {
        val passed = queued.items.take(queued.currentIndex + 1)
        queued.copy(
          items = passed,
          shuffleOrder = if (queued.shuffleEnabled) passed.indices.toList() else emptyList(),
          shufflePosition = if (queued.shuffleEnabled) queued.currentIndex else -1,
        )
      }

    if (!previous.shuffleEnabled) {
      val insertionIndex = if (playNext) previous.currentIndex + 1 else previous.items.size
      val items = previous.items.toMutableList().apply { addAll(insertionIndex, additions) }
      return previous.copy(
        items = items,
        isExplicitQueue = true,
        isM3u = false,
      )
    }

    val prepared =
      if (previous.shuffleOrder.size == previous.items.size) {
        previous
      } else {
        rebuildShuffle(previous)
      }
    val firstAddedIndex = prepared.items.size
    val addedIndexes = additions.indices.map { firstAddedIndex + it }
    val insertionPosition =
      if (playNext) {
        (prepared.shufflePosition + 1).coerceIn(0, prepared.shuffleOrder.size)
      } else {
        prepared.shuffleOrder.size
      }
    val shuffleOrder = prepared.shuffleOrder.toMutableList().apply { addAll(insertionPosition, addedIndexes) }
    return prepared.copy(
      items = prepared.items + additions,
      isExplicitQueue = true,
      isM3u = false,
      shuffleOrder = shuffleOrder,
    )
  }

  private fun rebuildShuffle(state: PlaybackQueueState): PlaybackQueueState {
    if (!state.shuffleEnabled || state.items.isEmpty()) {
      return state.copy(shuffleOrder = emptyList(), shufflePosition = -1)
    }
    val currentIndex = state.currentIndex.coerceIn(state.items.indices)
    val remaining = state.items.indices.filter { it != currentIndex }.shuffled()
    return state.copy(
      currentIndex = currentIndex,
      shuffleOrder = listOf(currentIndex) + remaining,
      shufflePosition = 0,
    )
  }
}

object PlaybackIdentity {
  private const val VERSION_PREFIX = "media:v2:"

  fun forNetwork(
    connectionId: Long,
    relativePath: String,
  ): String = digest("network\u0000$connectionId\u0000${normalizeNetworkPath(relativePath)}")

  fun forUri(uri: String): String = digest("uri\u0000${canonicalizeUri(uri)}")

  /** Gives every URI representation of the same local file one playback-state key. */
  fun forLocalPath(path: String): String = digest("local\u0000${normalizeLocalPath(path)}")

  fun forTorrent(
    infoHash: String,
    fileIndex: Int,
  ): String = digest("torrent\u0000${infoHash.trim().lowercase(Locale.ROOT)}\u0000$fileIndex")

  /** Binds Jellyfin playback state to server, account, item and edition instead of a credentialed URL. */
  fun forJellyfin(
    serverId: Long,
    accountId: String,
    itemId: String,
    editionId: String? = null,
  ): String =
    digest(
      "jellyfin\u0000" +
        com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity(serverId, accountId, itemId, editionId).key,
    )

  private fun digest(value: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return VERSION_PREFIX +
      bytes.joinToString(separator = "") { byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
      }
  }

  private fun normalizeNetworkPath(path: String): String {
    val normalized = path.replace('\\', '/').split('/').fold(mutableListOf<String>()) { parts, part ->
      when (part) {
        "", "." -> Unit
        ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
        else -> parts += part
      }
      parts
    }
    return normalized.joinToString("/")
  }

  private fun normalizeLocalPath(path: String): String =
    runCatching { URI(null, null, path.replace('\\', '/'), null).normalize().path }
      .getOrDefault(path.replace('\\', '/'))
      .trim()

  private fun canonicalizeUri(raw: String): String {
    val parsed = runCatching { URI(raw) }.getOrNull() ?: return raw.trim()
    val scheme = parsed.scheme?.lowercase(Locale.ROOT)
    if (scheme != "http" && scheme != "https") return parsed.normalize().toString()

    val host = parsed.host?.lowercase(Locale.ROOT)
    val port =
      parsed.port.takeUnless { port ->
        port == -1 || (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
      } ?: -1
    return runCatching {
      URI(
        scheme,
        null,
        host,
        port,
        parsed.path.ifBlank { "/" },
        parsed.query,
        null,
      ).normalize().toString()
    }.getOrDefault(raw.trim())
  }
}

/** Reads the trusted Jellyfin identity from an in-process launch; extras on foreign intents are ignored. */
fun jellyfinIdentityFromLaunch(intent: Intent?): JellyfinResourceIdentity? {
  if (!InternalPlayerLaunch.isInternal(intent)) return null
  val serverId = intent?.getLongExtra(PlayerActivity.EXTRA_JELLYFIN_SERVER_ID, -1L) ?: -1L
  val accountId = intent?.getStringExtra(PlayerActivity.EXTRA_JELLYFIN_ACCOUNT_ID).orEmpty()
  val itemId = intent?.getStringExtra(PlayerActivity.EXTRA_JELLYFIN_ITEM_ID).orEmpty()
  if (serverId <= 0L || accountId.isBlank() || itemId.isBlank()) return null
  return JellyfinResourceIdentity(
    serverId = serverId,
    accountId = accountId,
    itemId = itemId,
    editionId = intent?.getStringExtra(PlayerActivity.EXTRA_JELLYFIN_EDITION_ID),
  )
}
