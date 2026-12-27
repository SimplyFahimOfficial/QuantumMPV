/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.repository

import android.util.Log
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import com.quantummpv.app.data.network.credentials.NetworkCredentialStorageException
import com.quantummpv.app.data.network.credentials.NetworkCredentialCipher
import com.quantummpv.app.data.network.credentials.AndroidNetworkCredentialKey
import com.quantummpv.app.data.jellyfin.JellyfinClient
import com.quantummpv.app.database.dao.JellyfinPendingOpDao
import com.quantummpv.app.database.entities.JellyfinPendingOpEntity
import com.quantummpv.app.domain.jellyfin.JellyfinCredential
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOperation
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOps
import com.quantummpv.app.domain.jellyfin.JellyfinRequestPolicy
import com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity
import com.quantummpv.app.domain.jellyfin.JellyfinSessions
import com.quantummpv.app.utils.CredentialRedaction
import com.quantummpv.app.database.dao.JellyfinServerDao
import com.quantummpv.app.database.entities.JellyfinServerEntity
import com.quantummpv.app.domain.jellyfin.JellyfinAuthResult
import com.quantummpv.app.domain.jellyfin.JellyfinItem
import com.quantummpv.app.domain.jellyfin.JellyfinServer
import com.quantummpv.app.domain.jellyfin.JellyfinSortOrder
import com.quantummpv.app.domain.jellyfin.JellyfinUser
import com.quantummpv.app.utils.media.PlaybackSubtitleTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

class JellyfinRepository(
  private val dao: JellyfinServerDao,
  private val client: JellyfinClient,
  private val credentialCipher: NetworkCredentialCipher =
    NetworkCredentialCipher(AndroidNetworkCredentialKey::getOrCreate),
  private val pendingDao: JellyfinPendingOpDao? = null,
) {
  init {
    JellyfinSessions.allowCleartext = client::isCleartextAllowed
  }

  val allServers: Flow<List<JellyfinServer>> =
    dao
      .getAllServers()
      .map { list -> list.map { decryptAndMigrate(it) }.also { servers -> JellyfinSessions.retain(servers.map { it.id }.toSet()) } }
      .flowOn(Dispatchers.IO)

  suspend fun getServerById(id: Long): JellyfinServer? = dao.getServerById(id)?.let { decryptAndMigrate(it) }

  suspend fun saveServer(server: JellyfinServer): Long =
    dao.insert(server.toStorageEntity()).also { JellyfinSessions.put(it, server.serverUrl, server.accessToken) }

  suspend fun updateServer(server: JellyfinServer) {
    dao.update(server.toStorageEntity())
    JellyfinSessions.put(server.id, server.serverUrl, server.accessToken)
  }

  suspend fun deleteServer(server: JellyfinServer) {
    pendingDao?.deleteForServer(server.id)
    dao.delete(JellyfinServerEntity.fromDomain(server))
    JellyfinSessions.remove(server.id)
  }

  /** Token headers for a transfer bound to one server account; empty when that account is not signed in. */
  suspend fun requestHeaders(
    serverId: Long?,
    accountId: String?,
    url: String,
  ): Map<String, String> {
    if (serverId == null) {
      // The player's quality download knows only the URL.
      allServers.first()
      return JellyfinSessions.headersFor(url)
    }
    val server = getServerById(serverId) ?: return emptyMap()
    if (accountId != null && accountId != server.userId) return emptyMap()
    return JellyfinRequestPolicy.headersFor(server.serverUrl, url, server.accessToken, client.isCleartextAllowed())
  }

  private suspend fun resolveCredential(identity: JellyfinResourceIdentity): JellyfinCredential? {
    val server = getServerById(identity.serverId) ?: return null
    if (server.userId.trim() != identity.accountId.trim() || server.accessToken.isBlank()) return null
    return JellyfinCredential(server.serverUrl, server.accessToken)
  }

  suspend fun authenticate(
    serverUrl: String,
    username: String,
    password: String,
  ): Result<JellyfinAuthResult> = client.authenticate(serverUrl, username, password)

  suspend fun validateToken(
    serverUrl: String,
    token: String,
  ): Result<JellyfinUser> = client.validateToken(serverUrl, token)

  suspend fun getLibraries(server: JellyfinServer): Result<List<JellyfinItem>> =
    client.getUserLibraries(server.serverUrl, server.userId, server.accessToken)

  suspend fun getResumeItems(
    server: JellyfinServer,
    limit: Int = 16,
  ): Result<List<JellyfinItem>> = client.getResumeItems(server.serverUrl, server.userId, server.accessToken, limit).mapItems(server)

  suspend fun getLatestMedia(
    server: JellyfinServer,
    parentId: String? = null,
    limit: Int = 16,
    groupItems: Boolean = true,
  ): Result<List<JellyfinItem>> =
    client.getLatestMedia(server.serverUrl, server.userId, parentId, limit, server.accessToken, groupItems).mapItems(server)

  suspend fun getSuggestions(
    server: JellyfinServer,
    limit: Int = 16,
  ): Result<List<JellyfinItem>> = client.getSuggestions(server.serverUrl, server.userId, limit, server.accessToken).mapItems(server)

  suspend fun getSimilarItems(
    server: JellyfinServer,
    itemId: String,
    limit: Int = 12,
  ): Result<List<JellyfinItem>> =
    client.getSimilarItems(server.serverUrl, server.userId, itemId, limit, server.accessToken).mapItems(server)

  suspend fun getItem(
    server: JellyfinServer,
    itemId: String,
  ): Result<JellyfinItem> {
    val result = client.getItem(server.serverUrl, server.userId, itemId, server.accessToken)
    if (result.isFailure) return result
    val overlaid = overlayLocalState(server, listOf(result.getOrThrow())).firstOrNull()
    return if (overlaid == null) {
      Result.failure(IOException("HTTP 404 Jellyfin item is pending deletion"))
    } else {
      Result.success(overlaid)
    }
  }

  suspend fun deleteItem(
    server: JellyfinServer,
    itemId: String,
  ): Result<Unit> =
    withOfflineQueue(server, itemId, JellyfinPendingOperation.DELETE) {
      client.deleteItem(server.serverUrl, itemId, server.accessToken)
    }

  suspend fun getPerson(
    server: JellyfinServer,
    personName: String,
  ): Result<JellyfinItem> = client.getPerson(server.serverUrl, server.userId, personName, server.accessToken)

  suspend fun getPersonMedia(
    server: JellyfinServer,
    personId: String? = null,
    personName: String? = null,
    limit: Int = 100,
    personTypes: String? = null,
  ): Result<List<JellyfinItem>> =
    client.getPersonMedia(server.serverUrl, server.userId, personId, personName, server.accessToken, limit, personTypes).mapItems(server)

  suspend fun getStudios(
    server: JellyfinServer,
    limit: Int = 100,
  ): Result<List<JellyfinItem>> = client.getStudios(server.serverUrl, server.userId, server.accessToken, limit)

  suspend fun getItems(
    server: JellyfinServer,
    parentId: String? = null,
    artistIds: String? = null,
    searchTerm: String? = null,
    sortBy: com.quantummpv.app.domain.jellyfin.JellyfinSortBy = com.quantummpv.app.domain.jellyfin.JellyfinSortBy.NAME,
    sortOrder: JellyfinSortOrder = JellyfinSortOrder.ASCENDING,
    isPlayed: Boolean? = null,
    isFavorite: Boolean? = null,
    genres: String? = null,
    includeItemTypes: String? = null,
    startIndex: Int = 0,
    limit: Int = 100,
    studioIds: String? = null,
  ): Result<com.quantummpv.app.domain.jellyfin.JellyfinQueryResult> =
    client.getItems(
      serverUrl = server.serverUrl,
      userId = server.userId,
      parentId = parentId,
      artistIds = artistIds,
      searchTerm = searchTerm,
      sortBy = sortBy,
      sortOrder = sortOrder,
      isPlayed = isPlayed,
      isFavorite = isFavorite,
      genres = genres,
      includeItemTypes = includeItemTypes,
      startIndex = startIndex,
      limit = limit,
      token = server.accessToken,
      studioIds = studioIds,
    ).map { it.copy(items = overlayLocalState(server, it.items)) }

  suspend fun getArtists(
    server: JellyfinServer,
    parentId: String? = null,
    sortBy: com.quantummpv.app.domain.jellyfin.JellyfinSortBy = com.quantummpv.app.domain.jellyfin.JellyfinSortBy.NAME,
    sortOrder: JellyfinSortOrder = JellyfinSortOrder.ASCENDING,
    startIndex: Int = 0,
    limit: Int = 500,
    albumArtistsOnly: Boolean = false,
  ): Result<com.quantummpv.app.domain.jellyfin.JellyfinQueryResult> =
    client.getArtists(
      serverUrl = server.serverUrl,
      userId = server.userId,
      parentId = parentId,
      sortBy = sortBy,
      sortOrder = sortOrder,
      startIndex = startIndex,
      limit = limit,
      token = server.accessToken,
      albumArtistsOnly = albumArtistsOnly,
    )

  suspend fun getGenres(
    server: JellyfinServer,
    parentId: String,
  ): Result<List<String>> =
    client.getGenres(
      serverUrl = server.serverUrl,
      userId = server.userId,
      parentId = parentId,
      token = server.accessToken,
    )

  suspend fun getSeasons(
    server: JellyfinServer,
    seriesId: String,
  ): Result<List<JellyfinItem>> =
    client.getSeasons(
      serverUrl = server.serverUrl,
      userId = server.userId,
      seriesId = seriesId,
      token = server.accessToken,
    ).mapItems(server)

  suspend fun getEpisodes(
    server: JellyfinServer,
    seriesId: String,
    seasonId: String,
  ): Result<List<JellyfinItem>> =
    client.getEpisodes(
      serverUrl = server.serverUrl,
      userId = server.userId,
      seriesId = seriesId,
      seasonId = seasonId,
      token = server.accessToken,
    ).mapItems(server)

  suspend fun getSubtitleTracks(
    server: JellyfinServer,
    itemId: String,
  ): Result<List<PlaybackSubtitleTrack>> =
    client.getSubtitleTracks(
      serverUrl = server.serverUrl,
      token = server.accessToken,
      userId = server.userId,
      itemId = itemId,
    )

  fun getStreamUrl(
    server: JellyfinServer,
    item: JellyfinItem,
  ): String =
    client.getStreamUrl(
      serverUrl = server.serverUrl,
      itemId = item.id,
      isAudio = item.isAudio,
    )

  fun getImageUrl(
    server: JellyfinServer,
    item: JellyfinItem,
    maxWidth: Int = 400,
  ): String {
    val targetItemId =
      if (item.primaryImageTag.isNullOrBlank() &&
        !item.albumId.isNullOrBlank() &&
        !item.albumPrimaryImageTag.isNullOrBlank()
      ) {
        item.albumId
      } else {
        item.id
      }
    val targetTag = item.primaryImageTag ?: item.albumPrimaryImageTag
    return client.getImageUrl(
      serverUrl = server.serverUrl,
      itemId = targetItemId,
      imageTag = targetTag,
      maxWidth = maxWidth,
      token = server.accessToken,
    )
  }

  fun getBackdropUrl(
    server: JellyfinServer,
    item: JellyfinItem,
    maxWidth: Int = 1280,
  ): String =
    client.getBackdropUrl(
      serverUrl = server.serverUrl,
      itemId = item.id,
      imageTag = item.backdropImageTag,
      maxWidth = maxWidth,
      token = server.accessToken,
    )

  suspend fun reportPlaybackStart(
    serverUrl: String,
    token: String,
    itemId: String,
    positionTicks: Long,
  ) = client.reportPlaybackStart(serverUrl, token, itemId, positionTicks)

  suspend fun reportPlaybackProgress(
    serverUrl: String,
    token: String,
    itemId: String,
    positionTicks: Long,
    isPaused: Boolean = false,
  ) = client.reportPlaybackProgress(serverUrl, token, itemId, positionTicks, isPaused)

  suspend fun reportPlaybackStopped(
    serverUrl: String,
    token: String,
    itemId: String,
    positionTicks: Long,
  ) = client.reportPlaybackStopped(serverUrl, token, itemId, positionTicks)

  suspend fun markPlayed(
    server: JellyfinServer,
    item: JellyfinItem,
  ): Result<Unit> = markPlayedById(server, item.id)

  suspend fun markPlayedById(
    server: JellyfinServer,
    itemId: String,
  ): Result<Unit> =
    withOfflineQueue(server, itemId, JellyfinPendingOperation.PLAYED) {
      client.markPlayed(server.serverUrl, server.userId, itemId, server.accessToken)
    }

  suspend fun syncPlaybackPosition(
    server: JellyfinServer,
    itemId: String,
    positionTicks: Long,
  ): Result<Unit> =
    withOfflineQueue(server, itemId, JellyfinPendingOperation.PROGRESS, positionTicks) {
      client.syncPlaybackPosition(server.serverUrl, server.accessToken, itemId, positionTicks)
    }

  suspend fun markUnplayed(
    server: JellyfinServer,
    item: JellyfinItem,
  ): Result<Unit> =
    withOfflineQueue(server, item.id, JellyfinPendingOperation.UNPLAYED) {
      client.markUnplayed(server.serverUrl, server.userId, item.id, server.accessToken)
    }

  suspend fun toggleFavorite(
    server: JellyfinServer,
    item: JellyfinItem,
    isFavorite: Boolean,
  ): Result<Unit> = toggleFavorite(server, item.id, isFavorite)

  suspend fun toggleFavorite(
    server: JellyfinServer,
    itemId: String,
    isFavorite: Boolean,
  ): Result<Unit> =
    withOfflineQueue(
      server,
      itemId,
      if (isFavorite) JellyfinPendingOperation.FAVORITE else JellyfinPendingOperation.UNFAVORITE,
    ) {
      client.toggleFavorite(server.serverUrl, server.userId, itemId, isFavorite, server.accessToken)
    }

  /** Keeps a playback position whose stop report never reached the server of [streamUrl]. */
  suspend fun queueUnsentStop(
    streamUrl: String,
    token: String,
    itemId: String,
    positionTicks: Long,
  ) {
    val server =
      allServers.first().firstOrNull {
        it.accessToken == token && JellyfinRequestPolicy.isUnderServer(it.serverUrl, streamUrl)
      } ?: return
    val identity = JellyfinResourceIdentity(server.id, server.userId, itemId)
    withItemLock(identity) {
      pendingDao?.upsert(
        JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks.coerceAtLeast(0L)),
      )
    }
  }

  suspend fun createPlaylist(
    server: JellyfinServer,
    name: String,
    itemIds: List<String> = emptyList(),
  ): Result<String> =
    client.createPlaylist(
      serverUrl = server.serverUrl,
      userId = server.userId,
      token = server.accessToken,
      name = name,
      itemIds = itemIds,
    )

  suspend fun addToPlaylist(
    server: JellyfinServer,
    playlistId: String,
    itemIds: List<String>,
  ): Result<Unit> =
    client.addToPlaylist(
      serverUrl = server.serverUrl,
      userId = server.userId,
      token = server.accessToken,
      playlistId = playlistId,
      itemIds = itemIds,
    )

  /** Replays queued edits for this server account only; each op is removed by its snapshot key. */
  suspend fun syncPending(server: JellyfinServer): Int = syncPendingMutex.withLock { syncPendingLocked(server) }

  private suspend fun syncPendingLocked(server: JellyfinServer): Int {
    val pending = pendingDao ?: return 0
    var completed = 0
    val serverLastPlayed = mutableMapOf<String, Long?>()
    do {
      var replaced = false
      for (due in pending.getDueForAccount(server.id, server.userId.trim(), System.currentTimeMillis())) {
        // Replay and direct edits of one item exclude each other, and the op is re-read under the lock so
        // a removed one is skipped. A replaced op moved in time, so its old slot is wrong: it is replayed
        // from a fresh due list, after the ops that are now older than it.
        val done =
          withItemLock(JellyfinPendingOps.identityOf(due)) {
            val op = pending.getByKey(due.opKey)
            when {
              op == null || op.rejected -> false
              op.updatedAt != due.updatedAt -> false.also { replaced = true }
              else -> replayLocked(pending, op, serverLastPlayed)
            }
          }
        if (done) completed++
      }
    } while (replaced)
    return completed
  }

  /** True when [op] reached the server or was superseded by newer server state. */
  private suspend fun replayLocked(
    pending: JellyfinPendingOpDao,
    op: JellyfinPendingOpEntity,
    serverLastPlayed: MutableMap<String, Long?>,
  ): Boolean {
    val identity = JellyfinPendingOps.identityOf(op)
    val credential = resolveCredential(identity)
    if (credential == null) {
      recordPendingFailure(pending, op, IOException("Jellyfin credentials unavailable"))
      return false
    }
    if (op.operation in SERVER_PROGRESS_OPERATIONS) {
      // An older played/position edit of this item that is still waiting (backoff) must reach the server first.
      val blocked =
        pending
          .getServerStateOpsForItem(identity.serverId, identity.accountId, identity.itemId)
          .any { it.opKey != op.opKey && !it.rejected && it.updatedAt < op.updatedAt }
      if (blocked) return false
      // Server state is read once per item before this pass writes anything: replaying PLAYED stamps
      // a fresh lastPlayedDate that would otherwise make the same item's queued PROGRESS look superseded.
      // An op whose baseline is unknown needs its own read taken after that write.
      val snapshotKey = "${identity.accountId}|${identity.itemId}"
      if (op.baselineUnknown || snapshotKey !in serverLastPlayed) {
        val fetched = client.getItem(credential.serverUrl, identity.accountId, identity.itemId, credential.token)
        if (fetched.isFailure) {
          recordPendingFailure(pending, op, fetched.exceptionOrNull())
          return false
        }
        serverLastPlayed[snapshotKey] = JellyfinPendingOps.parseServerLastPlayedMillis(fetched.getOrNull()?.lastPlayedDate)
      }
      // A newer server date may be another device's edit (with an unknown baseline we cannot rule that out), so the edit is dropped, not sent.
      if (JellyfinPendingOps.supersededBy(op, serverLastPlayed[snapshotKey])) {
        pending.deleteIfUnchanged(op.opKey, op.updatedAt)
        return true
      }
      // Nothing newer than the op is on the server, so this read is the baseline later edits are judged against.
      if (op.baselineUnknown) pending.setBaseline(op.opKey, op.updatedAt, serverLastPlayed[snapshotKey])
    }
    val result: Result<Unit> =
      when (op.operation) {
        JellyfinPendingOperation.PROGRESS ->
          client.syncPlaybackPosition(credential.serverUrl, credential.token, identity.itemId, op.positionTicks)
        JellyfinPendingOperation.PLAYED ->
          client.markPlayed(credential.serverUrl, identity.accountId, identity.itemId, credential.token)
        JellyfinPendingOperation.UNPLAYED ->
          client.markUnplayed(credential.serverUrl, identity.accountId, identity.itemId, credential.token)
        JellyfinPendingOperation.FAVORITE ->
          client.toggleFavorite(credential.serverUrl, identity.accountId, identity.itemId, true, credential.token)
        JellyfinPendingOperation.UNFAVORITE ->
          client.toggleFavorite(credential.serverUrl, identity.accountId, identity.itemId, false, credential.token)
        JellyfinPendingOperation.DELETE ->
          client.deleteItem(credential.serverUrl, identity.itemId, credential.token)
        else -> Result.success(Unit)
      }
    if (result.isSuccess) {
      pending.deleteIfUnchanged(op.opKey, op.updatedAt)
      if (op.operation in SERVER_PROGRESS_OPERATIONS) recordOwnReplayBaseline(pending, op, identity, credential)
      return true
    }
    recordPendingFailure(pending, op, result.exceptionOrNull())
    return false
  }

  /**
   * Our own replay moves the server's lastPlayedDate. Remember where it landed on this item's other queued
   * state ops, so a failed later attempt cannot mistake our own write for a newer foreign edit.
   */
  private suspend fun recordOwnReplayBaseline(
    pending: JellyfinPendingOpDao,
    done: JellyfinPendingOpEntity,
    identity: JellyfinResourceIdentity,
    credential: JellyfinCredential,
  ) {
    val remaining =
      pending.getServerStateOpsForItem(identity.serverId, identity.accountId, identity.itemId).filter { it.opKey != done.opKey }
    if (remaining.isEmpty()) return
    // Unreadable means unknown: keep that explicit so a later successful read can record the baseline.
    val baseline =
      client
        .getItem(credential.serverUrl, identity.accountId, identity.itemId, credential.token)
        .getOrNull()
        ?.let { JellyfinPendingOps.parseServerLastPlayedMillis(it.lastPlayedDate) }
    remaining.forEach {
      if (baseline != null) pending.setBaseline(it.opKey, it.updatedAt, baseline) else pending.markBaselineUnknown(it.opKey, it.updatedAt, System.currentTimeMillis())
    }
  }

  // shortcut: one mutex per item for the process lifetime (a few bytes each), prune if item counts reach the millions.
  private val itemLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

  private suspend fun <T> withItemLock(
    identity: JellyfinResourceIdentity,
    block: suspend () -> T,
  ): T =
    itemLocks
      .getOrPut("${identity.serverId}|${identity.accountId.trim()}|${identity.itemId.trim()}") { Mutex() }
      .withLock { block() }

  /**
   * Keeps the op durable: outages and server errors only back off; a definitive HTTP 4xx marks it
   * rejected so it stops replaying but stays visible for the user to retry or discard.
   */
  private suspend fun recordPendingFailure(
    pending: JellyfinPendingOpDao,
    op: JellyfinPendingOpEntity,
    error: Throwable?,
  ) {
    pending.markFailed(
      opKey = op.opKey,
      updatedAt = op.updatedAt,
      error = CredentialRedaction.redactMessage(error?.message.orEmpty()),
      nextAttemptAt = System.currentTimeMillis() + JellyfinPendingOps.backoffMillis(op.attempts),
      rejected = isPermanentRejection(error),
    )
  }

  /**
   * Applies pending local edits to server items and drops queued progress superseded by a newer
   * server `lastPlayedDate`. Operations are matched only within this server/account.
   */
  internal suspend fun overlayLocalState(
    server: JellyfinServer,
    items: List<JellyfinItem>,
  ): List<JellyfinItem> {
    val pending = pendingDao ?: return items
    val byItem = pending.getForAccount(server.id, server.userId.trim()).filterNot { it.rejected }.groupBy { it.itemId }
    if (byItem.isEmpty()) return items
    return items.mapNotNull { item ->
      val itemOps = byItem[item.id] ?: return@mapNotNull item
      val serverEpoch = JellyfinPendingOps.parseServerLastPlayedMillis(item.lastPlayedDate)
      // A list read may predate our replay, so it never records a baseline: only replay's fresh read under the item lock does.
      val stale = JellyfinPendingOps.staleOperations(itemOps, serverEpoch)
      stale.forEach { pending.deleteIfUnchanged(it.opKey, it.updatedAt) }
      JellyfinPendingOps.overlay(item, itemOps - stale.toSet(), serverEpoch)
    }
  }

  private suspend fun Result<List<JellyfinItem>>.mapItems(server: JellyfinServer): Result<List<JellyfinItem>> =
    map { items -> overlayLocalState(server, items) }

  /** Runs [remote]; when the server cannot be reached the edit is queued and reported as done. */
  private suspend fun withOfflineQueue(
    server: JellyfinServer,
    itemId: String,
    operation: String,
    positionTicks: Long = 0,
    remote: suspend () -> Result<Unit>,
  ): Result<Unit> {
    val identity = JellyfinResourceIdentity(server.id, server.userId, itemId)
    return withItemLock(identity) {
      val key = JellyfinPendingOps.operationKey(identity, operation)
      val existing = pendingDao?.getByKey(key)
      val result = remote()
      if (result.isSuccess) {
        if (existing != null) pendingDao?.deleteIfUnchanged(key, existing.updatedAt)
        if (operation == JellyfinPendingOperation.PLAYED || operation == JellyfinPendingOperation.UNPLAYED) {
          // A direct played/unplayed edit resets the position, so an older queued position must not replay over it.
          val progressKey = JellyfinPendingOps.operationKey(identity, JellyfinPendingOperation.PROGRESS)
          pendingDao?.getByKey(progressKey)?.let { pendingDao.deleteIfUnchanged(progressKey, it.updatedAt) }
        }
        return@withItemLock result
      }
      val error = result.exceptionOrNull()
      val pending = pendingDao
      if (isOfflineFailure(error) && pending != null) {
        val queuedAt = maxOf(System.currentTimeMillis(), existing?.updatedAt?.plus(1) ?: 0L)
        pending.upsert(JellyfinPendingOps.pendingOp(identity, operation, positionTicks, updatedAt = queuedAt))
        if (operation == JellyfinPendingOperation.PLAYED || operation == JellyfinPendingOperation.UNPLAYED) {
          // The reset replaces an older queued position; one reported after it stays and replays after it.
          val progressKey = JellyfinPendingOps.operationKey(identity, JellyfinPendingOperation.PROGRESS)
          pending.getByKey(progressKey)?.takeIf { it.updatedAt < queuedAt }?.let { pending.deleteIfUnchanged(progressKey, it.updatedAt) }
        }
        Result.success(Unit)
      } else {
        result
      }
    }
  }

  private fun isOfflineFailure(error: Throwable?): Boolean {
    if (error !is IOException) return false
    val message = error.message.orEmpty()
    return !Regex("\\bHTTP 4\\d\\d\\b|\\bDelete item failed: 4\\d\\d\\b").containsMatchIn(message)
  }

  /** A definitive client-error answer (not auth, timeout or throttling) will not change on retry. */
  private fun isPermanentRejection(error: Throwable?): Boolean {
    if (error !is IOException) return false
    val code = HTTP_4XX.find(error.message.orEmpty())?.groupValues?.get(1)?.toInt() ?: return false
    return code !in RETRYABLE_4XX
  }

  /**
   * Never throws: this runs inside [allServers], which JellyfinViewModel collects without a catch.
   * A token whose Keystore key is gone (e.g. a backup restored on another device) reads as empty so
   * the server stays listed as signed out; a failed legacy re-encryption keeps the readable token.
   */
  private suspend fun decryptAndMigrate(entity: JellyfinServerEntity): JellyfinServer {
    if (entity.accessToken.isEmpty()) return entity.toDomain().also { JellyfinSessions.remove(it.id) }
    val token = if (credentialCipher.isEncrypted(entity.accessToken)) {
      runCatching { credentialCipher.decrypt(entity.accessToken) }
        .onFailure { Log.w(TAG, "Jellyfin token can no longer be decrypted; treating server as signed out", it) }
        .getOrDefault("")
    } else {
      runCatching {
        dao.replaceAccessToken(entity.id, expectedToken = entity.accessToken, newToken = encryptForStorage(entity.accessToken))
      }.onFailure { Log.w(TAG, "Could not encrypt legacy Jellyfin token; keeping it for now", it) }
      entity.accessToken
    }
    JellyfinSessions.put(entity.id, entity.serverUrl, token)
    return entity.toDomain().copy(accessToken = token)
  }

  private fun JellyfinServer.toStorageEntity(): JellyfinServerEntity =
    JellyfinServerEntity.fromDomain(this).let { entity -> entity.copy(accessToken = encryptForStorage(entity.accessToken)) }

  private fun encryptForStorage(value: String): String =
    if (value.isEmpty()) "" else try {
      if (credentialCipher.isEncrypted(value)) value else credentialCipher.encrypt(value)
    } catch (e: Exception) {
      throw NetworkCredentialStorageException(e)
    }

  private val syncPendingMutex = Mutex()

  private companion object {
    const val TAG = "JellyfinRepository"
    val HTTP_4XX = Regex("\\bHTTP (4\\d\\d)\\b")
    val RETRYABLE_4XX = setOf(401, 403, 408, 429)
    val SERVER_PROGRESS_OPERATIONS =
      setOf(
        JellyfinPendingOperation.PROGRESS,
        JellyfinPendingOperation.PLAYED,
        JellyfinPendingOperation.UNPLAYED,
      )
  }
}
