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
import com.quantummpv.app.data.jellyfin.JellyfinClient
import com.quantummpv.app.data.network.credentials.AndroidNetworkCredentialKey
import com.quantummpv.app.data.network.credentials.NetworkCredentialCipher
import com.quantummpv.app.data.network.credentials.NetworkCredentialStorageException
import com.quantummpv.app.database.dao.JellyfinPendingOpDao
import com.quantummpv.app.database.dao.JellyfinServerDao
import com.quantummpv.app.database.entities.JellyfinPendingOpEntity
import com.quantummpv.app.database.entities.JellyfinServerEntity
import com.quantummpv.app.domain.jellyfin.JellyfinAuthResult
import com.quantummpv.app.domain.jellyfin.JellyfinCredential
import com.quantummpv.app.domain.jellyfin.JellyfinItem
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOperation
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOps
import com.quantummpv.app.domain.jellyfin.JellyfinRequestPolicy
import com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity
import com.quantummpv.app.domain.jellyfin.JellyfinServer
import com.quantummpv.app.domain.jellyfin.JellyfinUser
import com.quantummpv.app.utils.CredentialRedaction
import com.quantummpv.app.utils.media.PlaybackSubtitleTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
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
  val allServers: Flow<List<JellyfinServer>> =
    dao.getAllServers().map { list -> list.map { decryptAndMigrate(it) } }.flowOn(Dispatchers.IO)

  suspend fun getServerById(id: Long): JellyfinServer? = dao.getServerById(id)?.let { decryptAndMigrate(it) }

  suspend fun saveServer(server: JellyfinServer): Long = dao.insert(server.toStorageEntity())

  suspend fun updateServer(server: JellyfinServer) = dao.update(server.toStorageEntity())

  suspend fun deleteServer(server: JellyfinServer) {
    pendingDao?.deleteForServer(server.id)
    dao.deleteById(server.id)
  }

  suspend fun authenticate(serverUrl: String, username: String, password: String): Result<JellyfinAuthResult> =
    client.authenticate(serverUrl, username, password)

  suspend fun validateToken(serverUrl: String, token: String): Result<JellyfinUser> =
    client.validateToken(serverUrl, token)

  /**
   * Resolves the decrypted credential from the secure store only when a request needs it, and
   * refuses to hand it to a request bound to a different server account.
   */
  suspend fun resolveCredential(identity: JellyfinResourceIdentity): JellyfinCredential? {
    val server = getServerById(identity.serverId) ?: return null
    if (server.userId.trim() != identity.accountId.trim()) return null
    if (server.accessToken.isBlank()) return null
    return JellyfinCredential(server.serverUrl, server.accessToken)
  }

  fun isCleartextAllowed(): Boolean = client.isCleartextAllowed()

  fun credentialHeaders(credential: JellyfinCredential, requestUrl: String): Map<String, String> {
    val policyHeaders =
      JellyfinRequestPolicy.headersFor(
        serverUrl = credential.serverUrl,
        requestUrl = requestUrl,
        token = credential.token,
        allowCleartext = client.isCleartextAllowed(),
      )
    val authorization = JellyfinClient.authHeader(credential.token)
    return policyHeaders + mapOf("X-Emby-Authorization" to authorization)
  }

  suspend fun getLibraries(server: JellyfinServer): Result<List<JellyfinItem>> =
    client.getUserLibraries(server.serverUrl, server.userId, server.accessToken).mapItems(server)

  suspend fun getResumeItems(server: JellyfinServer, limit: Int = 16): Result<List<JellyfinItem>> =
    client.getResumeItems(server.serverUrl, server.userId, server.accessToken, limit).mapItems(server)

  suspend fun getLatestMedia(server: JellyfinServer, parentId: String? = null, limit: Int = 16, groupItems: Boolean = true): Result<List<JellyfinItem>> =
    client.getLatestMedia(server.serverUrl, server.userId, parentId, limit, server.accessToken, groupItems).mapItems(server)

  suspend fun getSuggestions(server: JellyfinServer, limit: Int = 16): Result<List<JellyfinItem>> =
    client.getSuggestions(server.serverUrl, server.userId, limit, server.accessToken).mapItems(server)

  suspend fun getSimilarItems(server: JellyfinServer, itemId: String, limit: Int = 12): Result<List<JellyfinItem>> =
    client.getSimilarItems(server.serverUrl, server.userId, itemId, limit, server.accessToken).mapItems(server)

  suspend fun getItem(server: JellyfinServer, itemId: String): Result<JellyfinItem> {
    val result = client.getItem(server.serverUrl, server.userId, itemId, server.accessToken)
    if (result.isFailure) return result
    val overlaid = overlayLocalItem(server, result.getOrThrow())
    return if (overlaid == null) {
      Result.failure(IOException("HTTP 404 Jellyfin item is pending deletion"))
    } else {
      Result.success(overlaid)
    }
  }

  suspend fun deleteItem(server: JellyfinServer, itemId: String): Result<Unit> =
    withOfflineQueue(
      server = server,
      identity = JellyfinResourceIdentity(server.id, server.userId, itemId),
      operation = JellyfinPendingOperation.DELETE,
    ) { client.deleteItem(server.serverUrl, itemId, server.accessToken) }

  suspend fun getItems(
    server: JellyfinServer,
    parentId: String? = null,
    artistIds: String? = null,
    searchTerm: String? = null,
    sortBy: com.quantummpv.app.domain.jellyfin.JellyfinSortBy = com.quantummpv.app.domain.jellyfin.JellyfinSortBy.NAME,
    sortOrder: com.quantummpv.app.domain.jellyfin.JellyfinSortOrder = com.quantummpv.app.domain.jellyfin.JellyfinSortOrder.ASCENDING,
    isPlayed: Boolean? = null,
    isFavorite: Boolean? = null,
    genres: String? = null,
    includeItemTypes: String? = null,
    startIndex: Int = 0,
    limit: Int = 100,
    studioIds: String? = null,
    personIds: String? = null,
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
      personIds = personIds,
    ).map { result ->
      result.copy(items = overlayLocalState(server, result.items))
    }

  suspend fun getStudios(server: JellyfinServer): Result<List<JellyfinItem>> = client.getStudios(server.serverUrl, server.userId, server.accessToken).mapItems(server)

  suspend fun getArtists(
    server: JellyfinServer,
    parentId: String? = null,
    sortBy: com.quantummpv.app.domain.jellyfin.JellyfinSortBy = com.quantummpv.app.domain.jellyfin.JellyfinSortBy.NAME,
    sortOrder: com.quantummpv.app.domain.jellyfin.JellyfinSortOrder = com.quantummpv.app.domain.jellyfin.JellyfinSortOrder.ASCENDING,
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
    ).map { result ->
      result.copy(items = overlayLocalState(server, result.items))
    }

  suspend fun getGenres(server: JellyfinServer, parentId: String): Result<List<String>> = client.getGenres(server.serverUrl, server.userId, parentId, server.accessToken)
  suspend fun getSeasons(server: JellyfinServer, seriesId: String): Result<List<JellyfinItem>> = client.getSeasons(server.serverUrl, server.userId, seriesId, server.accessToken).mapItems(server)
  suspend fun getEpisodes(server: JellyfinServer, seriesId: String, seasonId: String): Result<List<JellyfinItem>> = client.getEpisodes(server.serverUrl, server.userId, seriesId, seasonId, server.accessToken).mapItems(server)
  suspend fun getSubtitleTracks(server: JellyfinServer, itemId: String): Result<List<PlaybackSubtitleTrack>> = client.getSubtitleTracks(server.serverUrl, server.accessToken, server.userId, itemId)

  fun getStreamUrl(server: JellyfinServer, item: JellyfinItem): String = client.getStreamUrl(serverUrl = server.serverUrl, itemId = item.id, token = server.accessToken, isAudio = item.isAudio)

  fun getImageUrl(server: JellyfinServer, item: JellyfinItem, maxWidth: Int = 400): String {
    val targetItemId = if (item.primaryImageTag.isNullOrBlank() && !item.albumId.isNullOrBlank() && !item.albumPrimaryImageTag.isNullOrBlank()) item.albumId else item.id
    val targetTag = item.primaryImageTag ?: item.albumPrimaryImageTag
    return client.getImageUrl(serverUrl = server.serverUrl, itemId = targetItemId, imageTag = targetTag, maxWidth = maxWidth, token = server.accessToken)
  }

  fun getBackdropUrl(server: JellyfinServer, item: JellyfinItem, maxWidth: Int = 1280): String = client.getBackdropUrl(serverUrl = server.serverUrl, itemId = item.id, imageTag = item.backdropImageTag, maxWidth = maxWidth, token = server.accessToken)

  suspend fun reportPlaybackStart(
    identity: JellyfinResourceIdentity,
    positionTicks: Long,
  ): Result<Unit> = reportWithQueue(identity, positionTicks, isPaused = false) { credential ->
    client.reportPlaybackStart(credential.serverUrl, credential.token, identity.itemId, positionTicks)
  }

  suspend fun reportPlaybackProgress(
    identity: JellyfinResourceIdentity,
    positionTicks: Long,
    isPaused: Boolean = false,
  ): Result<Unit> = reportWithQueue(identity, positionTicks, isPaused) { credential ->
    client.reportPlaybackProgress(credential.serverUrl, credential.token, identity.itemId, positionTicks, isPaused)
  }

  suspend fun reportPlaybackStopped(
    identity: JellyfinResourceIdentity,
    positionTicks: Long,
  ): Result<Unit> = reportWithQueue(identity, positionTicks, isPaused = false) { credential ->
    client.reportPlaybackStopped(credential.serverUrl, credential.token, identity.itemId, positionTicks)
  }

  suspend fun reportPlaybackStart(serverUrl: String, token: String, itemId: String, positionTicks: Long): Result<Unit> =
    client.reportPlaybackStart(serverUrl, token, itemId, positionTicks)

  suspend fun reportPlaybackProgress(serverUrl: String, token: String, itemId: String, positionTicks: Long, isPaused: Boolean = false): Result<Unit> =
    client.reportPlaybackProgress(serverUrl, token, itemId, positionTicks, isPaused)

  suspend fun reportPlaybackStopped(serverUrl: String, token: String, itemId: String, positionTicks: Long): Result<Unit> =
    client.reportPlaybackStopped(serverUrl, token, itemId, positionTicks)

  suspend fun markPlayed(server: JellyfinServer, item: JellyfinItem): Result<Unit> =
    withOfflineQueue(server, item.identity(server), JellyfinPendingOperation.PLAYED) {
      client.markPlayed(serverUrl = server.serverUrl, userId = server.userId, itemId = item.id, token = server.accessToken)
    }

  suspend fun markUnplayed(server: JellyfinServer, item: JellyfinItem): Result<Unit> =
    withOfflineQueue(server, item.identity(server), JellyfinPendingOperation.UNPLAYED) {
      client.markUnplayed(serverUrl = server.serverUrl, userId = server.userId, itemId = item.id, token = server.accessToken)
    }

  suspend fun toggleFavorite(server: JellyfinServer, item: JellyfinItem, isFavorite: Boolean): Result<Unit> =
    withOfflineQueue(
      server,
      item.identity(server),
      if (isFavorite) JellyfinPendingOperation.FAVORITE else JellyfinPendingOperation.UNFAVORITE,
    ) {
      client.toggleFavorite(serverUrl = server.serverUrl, userId = server.userId, itemId = item.id, isFavorite = isFavorite, token = server.accessToken)
    }

  suspend fun toggleFavorite(server: JellyfinServer, itemId: String, isFavorite: Boolean): Result<Unit> =
    withOfflineQueue(
      server,
      JellyfinResourceIdentity(server.id, server.userId, itemId),
      if (isFavorite) JellyfinPendingOperation.FAVORITE else JellyfinPendingOperation.UNFAVORITE,
    ) {
      client.toggleFavorite(serverUrl = server.serverUrl, userId = server.userId, itemId = itemId, isFavorite = isFavorite, token = server.accessToken)
    }

  suspend fun createPlaylist(server: JellyfinServer, name: String, itemIds: List<String> = emptyList()): Result<String> = client.createPlaylist(serverUrl = server.serverUrl, userId = server.userId, token = server.accessToken, name = name, itemIds = itemIds)
  suspend fun addToPlaylist(server: JellyfinServer, playlistId: String, itemIds: List<String>): Result<Unit> = client.addToPlaylist(serverUrl = server.serverUrl, userId = server.userId, token = server.accessToken, playlistId = playlistId, itemIds = itemIds)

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
      // The first successful read after our own replay is the baseline; later foreign edits are newer than it.
      if (op.baselineUnknown) pending.setBaseline(op.opKey, op.updatedAt, serverLastPlayed[snapshotKey])
      if (JellyfinPendingOps.supersededBy(op, serverLastPlayed[snapshotKey])) {
        pending.deleteIfUnchanged(op.opKey, op.updatedAt)
        return true
      }
    }
    val result: Result<Unit> =
      when (op.operation) {
        JellyfinPendingOperation.PROGRESS ->
          client.reportPlaybackProgress(credential.serverUrl, credential.token, identity.itemId, op.positionTicks, op.isPaused)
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
      if (baseline != null) pending.setBaseline(it.opKey, it.updatedAt, baseline) else pending.markBaselineUnknown(it.opKey, it.updatedAt)
    }
  }

  /** When the next queued edit becomes due; null when nothing is waiting. */
  suspend fun nextPendingAttemptAt(server: JellyfinServer): Long? =
    pendingDao?.earliestAttempt(server.id, server.userId.trim())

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

  fun observeRejectedPending(server: JellyfinServer): Flow<Int> =
    pendingDao?.observeRejectedCount(server.id, server.userId.trim()) ?: flowOf(0)

  fun observeWaitingPending(server: JellyfinServer): Flow<Int> =
    pendingDao?.observeWaitingCount(server.id, server.userId.trim()) ?: flowOf(0)

  suspend fun retryRejectedPending(server: JellyfinServer): Int =
    pendingDao?.retryRejected(server.id, server.userId.trim()) ?: 0

  suspend fun discardRejectedPending(server: JellyfinServer): Int =
    pendingDao?.discardRejected(server.id, server.userId.trim()) ?: 0

  /**
   * Applies pending local edits to server items and drops queued progress superseded by a newer
   * server `lastPlayedDate`. Operations are matched only within this server/account.
   */
  suspend fun overlayLocalState(server: JellyfinServer, items: List<JellyfinItem>): List<JellyfinItem> {
    val pending = pendingDao ?: return items
    val ops = pending.getForAccount(server.id, server.userId.trim()).filterNot { it.rejected }
    if (ops.isEmpty()) return items
    val byItem = ops.groupBy { it.itemId }
    return items.mapNotNull { item ->
      val itemOps =
        byItem[item.id].orEmpty().filter { op ->
          op.editionId.isNullOrBlank() || op.editionId == item.editionId
        }
      if (itemOps.isEmpty()) {
        item
      } else {
        val serverEpoch = JellyfinPendingOps.parseServerLastPlayedMillis(item.lastPlayedDate)
        // A server read that carries a date also recovers a baseline our own replay could not read.
        val known =
          itemOps.map { op ->
            if (!op.baselineUnknown || serverEpoch == null) {
              op
            } else {
              pending.setBaseline(op.opKey, op.updatedAt, serverEpoch)
              op.copy(serverBaseline = serverEpoch, baselineUnknown = false)
            }
          }
        val stale = JellyfinPendingOps.staleOperations(known, serverEpoch)
        stale.forEach { pending.deleteIfUnchanged(it.opKey, it.updatedAt) }
        JellyfinPendingOps.overlay(item, known - stale.toSet(), serverEpoch)
      }
    }
  }

  suspend fun overlayLocalItem(server: JellyfinServer, item: JellyfinItem): JellyfinItem? =
    overlayLocalState(server, listOf(item)).firstOrNull()

  private suspend fun Result<List<JellyfinItem>>.mapItems(server: JellyfinServer): Result<List<JellyfinItem>> =
    map { items -> overlayLocalState(server, items) }

  private suspend fun withOfflineQueue(
    server: JellyfinServer,
    identity: JellyfinResourceIdentity,
    operation: String,
    remote: suspend () -> Result<Unit>,
  ): Result<Unit> =
    withItemLock(identity) {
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
        pending.upsert(JellyfinPendingOps.pendingOp(identity = identity, operation = operation, updatedAt = queuedAt))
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

  private suspend fun reportWithQueue(
    identity: JellyfinResourceIdentity,
    positionTicks: Long,
    isPaused: Boolean,
    remote: suspend (JellyfinCredential) -> Result<Unit>,
  ): Result<Unit> = withItemLock(identity) {
    val credential =
      resolveCredential(identity)
        ?: return@withItemLock Result.failure(IOException("Jellyfin credentials unavailable"))
    val key = JellyfinPendingOps.operationKey(identity, JellyfinPendingOperation.PROGRESS)
    val existing = pendingDao?.getByKey(key)
    val reportedAt = maxOf(System.currentTimeMillis(), existing?.updatedAt?.plus(1) ?: 0L)
    val result = remote(credential)
    if (result.isSuccess) {
      progressWatermarks[key] = maxOf(progressWatermarks[key] ?: Long.MIN_VALUE, reportedAt)
      if (existing != null) pendingDao?.deleteIfUnchanged(key, existing.updatedAt)
      return@withItemLock result
    }
    val error = result.exceptionOrNull()
    if (isOfflineFailure(error)) {
      if ((progressWatermarks[key] ?: Long.MIN_VALUE) > reportedAt) return@withItemLock result
      val pending = pendingDao
      if (pending != null) {
        val current = pending.getByKey(key)
        if (current != null && current.updatedAt >= reportedAt) return@withItemLock result
        pending.upsert(
          JellyfinPendingOps.pendingOp(
            identity = identity,
            operation = JellyfinPendingOperation.PROGRESS,
            positionTicks = positionTicks.coerceAtLeast(0L),
            isPaused = isPaused,
            updatedAt = maxOf(System.currentTimeMillis(), reportedAt, current?.updatedAt?.plus(1) ?: 0L),
          ),
        )
        return@withItemLock Result.success(Unit)
      }
    }
    return@withItemLock result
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

  private fun JellyfinItem.identity(server: JellyfinServer): JellyfinResourceIdentity =
    JellyfinResourceIdentity(server.id, server.userId, id, editionId)

  /**
   * Never throws: this runs inside [allServers], which JellyfinViewModel collects without a catch.
   * A token whose Keystore key is gone (e.g. a backup restored on another device) reads as empty so
   * the server stays listed as signed out; a failed legacy re-encryption keeps the readable token.
   */
  private suspend fun decryptAndMigrate(entity: JellyfinServerEntity): JellyfinServer {
    if (entity.accessToken.isEmpty()) return entity.toDomain()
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

  private val progressWatermarks = java.util.concurrent.ConcurrentHashMap<String, Long>()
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
