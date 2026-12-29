/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.download

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.R
import com.quantummpv.app.database.dao.DownloadItemDao
import com.quantummpv.app.database.entities.DownloadItemEntity
import com.quantummpv.app.domain.jellyfin.JellyfinRequestPolicy
import com.quantummpv.app.domain.torrent.TorrentStreamingEngine
import com.quantummpv.app.domain.torrent.magnetWithoutFileSelection
import com.quantummpv.app.domain.torrent.parseMagnet
import com.quantummpv.app.network.SharedHttpClient
import com.quantummpv.app.network.awaitResponse
import com.quantummpv.app.utils.logging.Log
import com.quantummpv.app.utils.media.PlaybackSubtitleTrack
import com.quantummpv.app.utils.storage.FileTypeUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.Collections
import java.util.concurrent.TimeUnit
import com.quantummpv.app.ui.components.AppToast as Toast

/**
 * In-app direct-file download engine: streams with OkHttp straight into the selected
 * download folder (an ID-owned partial file, published without replacement), resumes interrupted
 * transfers with Range requests, and reports live progress/speed. Runs inside
 * [DirectDownloadService] so transfers survive backgrounding, with the same
 * notification treatment as the yt-dlp engine.
 *
 * Subtitle sidecars are fetched eagerly and non-fatally next to the video with the same
 * basename, so the player's sibling-subtitle autoload picks them up for local playback.
 */
class AppDownloadManager(
  private val context: Context,
  private val dao: DownloadItemDao,
  val locations: DownloadLocations,
  private val outputReservations: DownloadOutputReservations,
  /** Jellyfin tokens are never saved with a job; they are looked up when the request is made. */
  private val jellyfinHeaders: suspend (DownloadItemEntity, String) -> Map<String, String> = { _, _ -> emptyMap() },
) {
  /** Live notification/UI info for the transfer currently on the wire. */
  data class ActiveSnapshot(
    val id: Long,
    val title: String,
    val progress: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
  )

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mainHandler = Handler(Looper.getMainLooper())
  private val sidecarOwnership by lazy {
    context.getSharedPreferences("download_sidecar_ownership", Context.MODE_PRIVATE)
  }

  private val httpClient =
    SharedHttpClient.derive {
      connectTimeout(30, TimeUnit.SECONDS)
      readTimeout(60, TimeUnit.SECONDS)
    }

  // A redirect would carry the Jellyfin token to whatever host it names.
  private val noRedirectClient by lazy {
    httpClient
      .newBuilder()
      .followRedirects(false)
      .followSslRedirects(false)
      .build()
  }

  private val cancelledIds: MutableSet<Long> = Collections.synchronizedSet(mutableSetOf<Long>())
  private val torrentEnqueueMutex = Mutex()

  // A blocked read only notices a cancel when its call is closed.
  @Volatile private var activeCall: Pair<Long, Call>? = null

  private val _activeSnapshot = MutableStateFlow<ActiveSnapshot?>(null)

  /** Snapshot of the currently transferring item (speed for the Downloads screen). */
  val activeSnapshot: StateFlow<ActiveSnapshot?> = _activeSnapshot.asStateFlow()

  /** All registry rows, newest first. */
  val downloads: StateFlow<List<AppDownload>> =
    dao
      .observeAll()
      .map { entities -> entities.map(::AppDownload) }
      .stateIn(scope, SharingStarted.Eagerly, emptyList())

  init {
    // Rows left QUEUED/RUNNING by a killed process resume from their .part files.
    scope.launch {
      val rows = dao.getAll()
      rows.mapNotNull(::upgradedTorrentRow).forEach { dao.updateSource(it.id, it.url, it.sourceUrl) }
      val unfinished =
        rows.filter {
          AppDownloadStatus.from(it.status).let { s -> s == AppDownloadStatus.QUEUED || s == AppDownloadStatus.RUNNING }
        }
      if (unfinished.isNotEmpty()) {
        // Only a row still marked running changes: writing the whole row back would undo a cancel that just landed.
        unfinished.forEach { dao.transition(it.id, AppDownloadStatus.RUNNING.name, AppDownloadStatus.QUEUED.name) }
        DirectDownloadService.start(context)
      }
    }
  }

  fun enqueueVideo(
    url: String,
    directory: File,
    fileName: String,
    meta: DownloadMetadata,
    headers: Map<String, String> = emptyMap(),
    subtitles: List<PlaybackSubtitleTrack> = emptyList(),
  ) {
    val jellyfin = meta.source == DownloadSources.JELLYFIN

    fun clean(value: String) = if (jellyfin) JellyfinRequestPolicy.stripCredentialQuery(value) else value
    scope.launch {
      runCatching {
        val reservation = outputReservations.reserve(directory, fileName)
        try {
          val queuedAt = System.currentTimeMillis()
          val job =
              DownloadItemEntity(
                url = clean(url),
                dirPath = directory.absolutePath,
                fileName = reservation.fileName,
                // Auth headers ride along for the worker, encoded as simple lines.
                stagingPath = encodeHeaders(headers.filterKeys { it.lowercase() !in CREDENTIAL_HEADERS }),
                status = AppDownloadStatus.QUEUED.name,
                source = meta.source,
                title = meta.title,
                posterUrl = meta.posterUrl?.let(::clean),
                sourceUrl = meta.sourceUrl?.let(::clean),
                jellyfinServerId = meta.jellyfinServerId,
                jellyfinItemId = meta.jellyfinItemId,
                jellyfinSeriesName = meta.jellyfinSeriesName,
                seasonNumber = meta.seasonNumber,
                episodeNumber = meta.episodeNumber,
                isAudio = meta.isAudio,
                timeQueued = queuedAt,
                jellyfinAccountId = meta.jellyfinAccountId,
              )
          val id = dao.insert(job)
          enqueueSubtitleSidecars(directory, subtitles, job.copy(id = id))
        } finally {
          withContext(NonCancellable) { outputReservations.release(reservation) }
        }
        DirectDownloadService.start(context)
      }.onFailure { error ->
        if (error is CancellationException) throw error
        Log.e(TAG, "Failed to enqueue download for $url", error)
        mainHandler.post {
          Toast
            .makeText(
              context,
              context.getString(R.string.downloads_failed) + ": " + (error.message ?: error.javaClass.simpleName),
              Toast.LENGTH_LONG,
            ).show()
        }
      }
    }
  }

  fun enqueueTorrent(
    source: String,
    fileIndex: Int,
    fileName: String,
    size: Long,
    title: String,
    posterUrl: String?,
  ) {
    scope.launch {
      try {
        val magnet = parseMagnet(source)
        check(BuildConfig.ENABLE_TORRENT && magnet != null && fileIndex >= 0 && size > 0L) {
          context.getString(R.string.torrent_picker_download_unavailable)
        }
        val key = torrentDownloadKey(magnet.infoHash, fileIndex)
        val queued =
          torrentEnqueueMutex.withLock {
            val existing =
              dao.getAll().map(::AppDownload).firstOrNull {
                it.entity.source == DownloadSources.TORRENT &&
                  it.entity.sourceUrl == key &&
                  (it.isActive || it.isPlayable)
              }
            if (existing != null) return@withLock false
            val directory = locations.torrentsDir(title)
            val reservation = outputReservations.reserve(directory, fileName)
            try {
              dao.insert(
                DownloadItemEntity(
                  url = "${magnetWithoutFileSelection(magnet.cleanMagnetUri)}&so=$fileIndex",
                  dirPath = directory.absolutePath,
                  fileName = reservation.fileName,
                  totalBytes = size,
                  source = DownloadSources.TORRENT,
                  sourceUrl = key,
                  title = fileName,
                  posterUrl = posterUrl,
                  isAudio = fileName.substringAfterLast('.', "").lowercase() in FileTypeUtils.AUDIO_EXTENSIONS,
                ),
              )
            } finally {
              withContext(NonCancellable) { outputReservations.release(reservation) }
            }
            true
          }
        if (queued) DirectDownloadService.start(context)
        val message = if (queued) R.string.downloads_started else R.string.downloads_already_downloaded
        mainHandler.post { Toast.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show() }
      } catch (error: CancellationException) {
        throw error
      } catch (error: Exception) {
        Log.e(TAG, "Could not queue torrent file", error)
        mainHandler.post {
          Toast.makeText(context, context.getString(R.string.downloads_failed), Toast.LENGTH_LONG).show()
        }
      }
    }
  }

  /** Runs queued rows sequentially until the queue drains. Called from the service. */
  suspend fun drainQueue(onUpdate: (ActiveSnapshot) -> Unit) {
    try {
      while (true) {
        currentCoroutineContext().ensureActive()
        val next =
          dao
            .getAll()
            .filter { it.status == AppDownloadStatus.QUEUED.name }
            .minByOrNull { it.timeQueued } ?: break
        runDownload(next, onUpdate)
      }
    } finally {
      _activeSnapshot.value = null
    }
  }

  fun queuedCount(): Int = downloads.value.count { it.status == AppDownloadStatus.QUEUED }

  /** Cancels whatever transfer the service is currently running. */
  fun cancelActive() {
    _activeSnapshot.value?.let { cancel(it.id) }
  }

  /** Android ended the service: fail the transfer but keep its partial file, so Retry resumes it. */
  fun interruptActive() {
    val id = _activeSnapshot.value?.id ?: return
    activeCall?.takeIf { it.first == id }?.second?.cancel()
    scope.launch {
      dao.findById(id)?.takeIf { it.status == AppDownloadStatus.RUNNING.name }?.let {
        dao.update(it.copy(status = AppDownloadStatus.FAILED.name, failureReason = "Android stopped the download. Retry to resume."))
      }
    }
  }

  internal suspend fun runDownload(
    entity: DownloadItemEntity,
    onUpdate: (ActiveSnapshot) -> Unit,
  ) {
    val id = entity.id
    cancelledIds.remove(id)
    if (dao.transition(id, AppDownloadStatus.QUEUED.name, AppDownloadStatus.RUNNING.name) == 0) return

    val directory = File(entity.dirPath)
    val finalFile = File(directory, entity.fileName)
    val partFile = partialFile(entity)

    val result =
      runCatching {
        if (!directory.exists()) directory.mkdirs()
        if (entity.source == DownloadSources.TORRENT) {
          val total = transferTorrent(entity, partFile, onUpdate)
          if (id in cancelledIds || dao.findById(id) == null) throw CancelledDownloadException()
          DownloadOutputReservations.publish(partFile, finalFile)
          return@runCatching total
        }
        try {
          transferHttp(entity, partFile, finalFile, onUpdate)
        } catch (_: RestartDownloadException) {
          // The partial file was discarded, so this attempt starts from zero.
          transferHttp(entity, partFile, finalFile, onUpdate)
        }
      }

    result
      .onSuccess { total ->
        dao.findById(id)?.let {
          dao.update(
            it.copy(
              status = AppDownloadStatus.SUCCESS.name,
              progress = 100,
              totalBytes = total,
              failureReason = null,
              stagingPath = null,
            ),
          )
        }
        notifyCompletedMedia(context, finalFile)
      }.onFailure { error ->
        if (error is CancellationException) throw error
        when {
          error is CancelledDownloadException || id in cancelledIds -> {
            discardPartial(partFile)
            dao.findById(id)?.let { dao.update(it.copy(status = AppDownloadStatus.CANCELLED.name)) }
          }
          else -> {
            Log.e(TAG, "Download failed for item $id (${entity.source})", error)
            // Keep the .part file so retry resumes from where it stopped.
            dao.findById(id)?.let {
              dao.update(
                it.copy(
                  status = AppDownloadStatus.FAILED.name,
                  failureReason = error.message ?: error.javaClass.simpleName,
                ),
              )
            }
          }
        }
      }
    cancelledIds.remove(id)
  }

  private suspend fun requestHeaders(
    entity: DownloadItemEntity,
    url: String,
  ): Map<String, String> =
    decodeHeaders(entity.stagingPath) +
      if (entity.source == DownloadSources.JELLYFIN) jellyfinHeaders(entity, url) else emptyMap()

  private fun clientFor(entity: DownloadItemEntity) =
    if (entity.source == DownloadSources.JELLYFIN) noRedirectClient else httpClient

  private fun resumeFile(partFile: File) = File(partFile.parentFile, partFile.name + RESUME_SUFFIX)

  private fun discardPartial(partFile: File) {
    partFile.delete()
    resumeFile(partFile).delete()
  }

  /**
   * One HTTP attempt. Bytes are appended only when the server proves (strong ETag and Content-Range)
   * that the partial file belongs to the same resource; the file is published only when complete.
   */
  private suspend fun transferHttp(
    entity: DownloadItemEntity,
    partFile: File,
    finalFile: File,
    onUpdate: (ActiveSnapshot) -> Unit,
  ): Long {
    val id = entity.id
    val resumeFile = resumeFile(partFile)
    val partialLength = if (partFile.isFile) partFile.length() else 0L
    val saved =
      resumeFile
        .takeIf { it.isFile }
        ?.let { HttpResumeMetadata.parse(it.readText()) }
        ?.takeIf { it.canResume(entity.url, partialLength) }

    // Transparent gzip would hide Content-Length and make completeness unverifiable.
    val requestBuilder = Request.Builder().url(entity.url).get().header("Accept-Encoding", "identity")
    requestHeaders(entity, entity.url).forEach { (key, value) -> requestBuilder.header(key, value) }
    if (saved != null) {
      requestBuilder.header("Range", "bytes=$partialLength-")
      requestBuilder.header("If-Range", saved.strongEtag)
    }

    val call = clientFor(entity).newCall(requestBuilder.build())
    activeCall = id to call
    return call.awaitResponse().use { response ->
      if (response.code == 416) {
        discardPartial(partFile)
        throw RestartDownloadException("Server rejected the resume range (HTTP 416)")
      }
      val append = response.code == 206
      check(response.code == 200 || append) { "HTTP ${response.code}" }
      val body = response.body
      val totalBytes: Long
      if (append) {
        val range =
          saved?.let {
            HttpResumeValidation.validatePartial(
              it,
              partialLength,
              response.header("ETag"),
              response.header("Content-Range"),
              body.contentLength(),
            )
          }
        if (range == null) {
          discardPartial(partFile)
          throw RestartDownloadException("Partial response could not be verified")
        }
        totalBytes = requireNotNull(range.total)
      } else {
        totalBytes = body.contentLength().coerceAtLeast(0L)
        // Without a length, only chunked and HTTP/2 bodies can tell a complete transfer from a cut one.
        check(
          totalBytes > 0 ||
            response.header("Transfer-Encoding")?.trim().equals("chunked", ignoreCase = true) ||
            response.protocol == Protocol.HTTP_2,
        ) { "Response is missing a valid Content-Length" }
        discardPartial(partFile)
        val etag = HttpResumeValidation.strongEtag(response.header("ETag"))
        if (etag != null && totalBytes > 0) {
          resumeFile.writeText(HttpResumeMetadata(etag, totalBytes, HttpResumeMetadata.hashUrl(entity.url)).encode())
        }
      }

      var downloaded = if (append) partialLength else 0L
      var windowBytes = 0L
      var windowStart = System.currentTimeMillis()
      var lastDbWrite = 0L

      body.byteStream().use { input ->
        FileOutputStream(partFile, append).use { output ->
          val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
          while (true) {
            currentCoroutineContext().ensureActive()
            if (id in cancelledIds) throw CancelledDownloadException()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            downloaded += read
            windowBytes += read

            val now = System.currentTimeMillis()
            if (now - windowStart >= PROGRESS_INTERVAL_MS) {
              val speed = windowBytes * 1000 / (now - windowStart).coerceAtLeast(1)
              windowBytes = 0
              windowStart = now
              val progress =
                if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
              val snapshot =
                ActiveSnapshot(
                  id = id,
                  title = entity.title.ifBlank { entity.fileName },
                  progress = progress,
                  downloadedBytes = downloaded,
                  totalBytes = totalBytes,
                  speedBytesPerSec = speed,
                )
              _activeSnapshot.value = snapshot
              onUpdate(snapshot)
              if (now - lastDbWrite >= DB_WRITE_INTERVAL_MS) {
                lastDbWrite = now
                dao.findById(id)?.let { dao.update(it.copy(progress = progress, totalBytes = totalBytes)) }
              }
            }
          }
        }
      }

      if (id in cancelledIds || dao.findById(id) == null) throw CancelledDownloadException()
      check(totalBytes == 0L || downloaded == totalBytes) { "Truncated response ($downloaded of $totalBytes bytes)" }
      DownloadOutputReservations.publish(partFile, finalFile)
      resumeFile.delete()
      totalBytes.takeIf { it > 0 } ?: finalFile.length()
    }
  }

  private suspend fun transferTorrent(
    entity: DownloadItemEntity,
    partFile: File,
    onUpdate: (ActiveSnapshot) -> Unit,
  ): Long =
    coroutineScope {
      val request = requireNotNull(parseMagnet(entity.url))
      val index = requireNotNull(request.fileIdx)
      val title = entity.title.ifBlank { entity.fileName }
      val initial = ActiveSnapshot(entity.id, title, 0, 0, entity.totalBytes, 0)
      _activeSnapshot.value = initial
      onUpdate(initial)
      var lastProgress = -1
      val transfer =
        async {
          TorrentStreamingEngine(context).downloadFile(request.cleanMagnetUri, index, partFile) { bytes, total, speed ->
            val progress = (bytes.toDouble() / total * 100).toInt().coerceIn(0, 99)
            val snapshot = ActiveSnapshot(entity.id, title, progress, bytes, total, speed)
            _activeSnapshot.value = snapshot
            onUpdate(snapshot)
            if (progress != lastProgress) {
              lastProgress = progress
              dao.findById(entity.id)?.let { dao.update(it.copy(progress = progress, totalBytes = total)) }
            }
          }
        }
      while (!transfer.isCompleted) {
        if (entity.id in cancelledIds) throw CancelledDownloadException()
        delay(400L)
      }
      transfer.await()
    }

  /**
   * Fetches external subtitle tracks as sidecar files named `<videoBaseName>.<label>.<ext>`.
   * Failures are logged and skipped: subtitles must never block a video download.
   */
  private fun enqueueSubtitleSidecars(
    directory: File,
    tracks: List<PlaybackSubtitleTrack>,
    entity: DownloadItemEntity,
  ) {
    if (tracks.isEmpty()) return
    val downloadId = entity.id
    val queuedAt = entity.timeQueued
    val baseName = entity.fileName.substringBeforeLast('.')
    scope.launch {
      tracks.forEachIndexed { index, track ->
        runCatching {
          val extension = subtitleExtension(track.url)
          val label =
            DownloadLocations
              .sanitizeName(track.languageCode ?: track.label.ifBlank { "sub${index + 1}" })
              .replace(' ', '_')
              .take(24)
          val target = File(directory, "$baseName.$label.$extension")
          if (target.isFile && target.length() > 0) return@forEachIndexed
          val request = Request.Builder().url(track.url).get()
          requestHeaders(entity, track.url).forEach { (key, value) -> request.header(key, value) }
          clientFor(entity).newCall(request.build()).awaitResponse().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = response.body.bytes()
            check(body.isNotEmpty()) { "Empty subtitle body" }
            if (dao.findById(downloadId) == null) return@forEachIndexed
            if (!directory.exists()) directory.mkdirs()
            Files.write(target.toPath(), body, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            val owner = "$downloadId:$queuedAt"
            synchronized(sidecarOwnership) {
              val names = sidecarOwnership.getStringSet(owner, emptySet()).orEmpty() + target.name
              check(
                sidecarOwnership.edit().putStringSet(owner, names).commit(),
              ) { "Could not record subtitle ownership" }
            }
            if (dao.findById(downloadId) == null) {
              if (!target.delete()) Log.w(TAG, "Could not remove subtitle from deleted download $downloadId")
              sidecarOwnership.edit().remove(owner).apply()
              return@forEachIndexed
            }
          }
          Log.d(TAG, "Saved subtitle sidecar: ${target.name}")
        }.onFailure { error ->
          if (error is CancellationException) throw error
          Log.w(TAG, "Subtitle sidecar failed for ${track.url}: ${error.message}")
        }
      }
    }
  }

  /** Sidecar subtitle files saved next to a completed download. */
  fun sidecarSubtitles(download: AppDownload): List<File> {
    val owned = ownedSidecars(download).filter(File::isFile)
    val baseName = download.entity.fileName.substringBeforeLast('.')
    val siblings =
      download.file.parentFile
        ?.listFiles()
        .orEmpty()
    val mediaFiles =
      siblings.filter {
        it.isFile && it.extension.lowercase() in (FileTypeUtils.VIDEO_EXTENSIONS + FileTypeUtils.AUDIO_EXTENSIONS)
      }
    if (mediaFiles.any {
        it.name != download.entity.fileName &&
          it.nameWithoutExtension.equals(baseName, ignoreCase = true)
      }
    ) {
      Log.w(TAG, "Subtitle ownership is ambiguous for download ${download.entity.id}")
      return owned
    }
    val longerBases =
      mediaFiles.map { it.nameWithoutExtension }.filter {
        it.startsWith(
          "$baseName.",
          ignoreCase = true,
        )
      }
    val inferred =
      siblings.filter { file ->
        file.isFile &&
          file.name != download.entity.fileName &&
          !file.name.endsWith(PART_SUFFIX) &&
          (
            file.nameWithoutExtension.equals(baseName, ignoreCase = true) ||
              file.nameWithoutExtension.startsWith("$baseName.", ignoreCase = true)
          ) &&
          longerBases.none {
            file.nameWithoutExtension.equals(it, ignoreCase = true) ||
              file.nameWithoutExtension.startsWith("$it.", ignoreCase = true)
          } &&
          file.extension.lowercase() in SUBTITLE_EXTENSIONS
      }
    return (owned + inferred).distinctBy(File::getAbsolutePath)
  }

  private fun ownedSidecars(download: AppDownload): List<File> {
    val directory = download.file.parentFile ?: return emptyList()
    val owner = "${download.id}:${download.entity.timeQueued}"
    // 2.x listed a video's subtitles in a hidden file beside it.
    val manifest = legacySidecarManifest(directory, download.entity.fileName)
    val baseName = download.entity.fileName.substringBeforeLast('.')
    val legacy = if (manifest.isFile) manifest.readLines().filter { it.startsWith("$baseName.") } else emptyList()
    return (sidecarOwnership.getStringSet(owner, emptySet()).orEmpty() + legacy).mapNotNull { name ->
      if (File(name).name != name) {
        Log.w(TAG, "Ignoring invalid subtitle ownership record for download ${download.id}")
        null
      } else {
        File(directory, name)
      }
    }
  }

  private fun stopTransfer(id: Long) {
    cancelledIds.add(id)
    activeCall?.takeIf { it.first == id }?.second?.cancel()
  }

  fun cancel(id: Long) {
    stopTransfer(id)
    scope.launch {
      // The worker handles rows it is streaming; queued rows are finalized here.
      dao.transition(id, AppDownloadStatus.QUEUED.name, AppDownloadStatus.CANCELLED.name)
    }
  }

  fun retry(id: Long) {
    scope.launch {
      val entity = dao.findById(id) ?: return@launch
      dao.update(
        entity.copy(
          status = AppDownloadStatus.QUEUED.name,
          failureReason = null,
        ),
      )
      DirectDownloadService.start(context)
    }
  }

  /** Removes the registry entry; optionally deletes the file and its subtitle sidecars. */
  fun remove(
    download: AppDownload,
    deleteFile: Boolean,
  ) {
    scope.launch {
      val entity = download.entity
      if (download.isActive) stopTransfer(entity.id)
      // Only a finished download owns the file at its name; otherwise it may be someone else's.
      val published = dao.findById(entity.id)?.status == AppDownloadStatus.SUCCESS.name
      dao.delete(entity.id)
      discardPartial(partialFile(entity))
      if (deleteFile) {
        ownedSidecars(download).forEach {
          runCatching {
            if (it.exists() && !it.delete()) Log.w(TAG, "Could not delete owned subtitle ${it.name}")
          }.onFailure { error -> Log.w(TAG, "Could not delete owned subtitle ${it.name}", error) }
        }
        if (published) {
          runCatching { download.file.delete() }
          download.file.parentFile?.let { legacySidecarManifest(it, entity.fileName).delete() }
        }
      }
      sidecarOwnership.edit().remove("${download.id}:${entity.timeQueued}").apply()
    }
  }

  // Same name as QuantumMPV 2.x, so its interrupted downloads resume.
  private fun partialFile(entity: DownloadItemEntity): File =
    File(entity.dirPath, ".quantummpv-download-${entity.id}-${entity.timeQueued}$PART_SUFFIX")

  /** Completed, still-on-disk download of a Jellyfin item for this server account, if any. */
  fun playableForJellyfinItem(
    serverId: Long,
    accountId: String,
    itemId: String,
  ): AppDownload? = downloads.value.firstOrNull { it.isJellyfinItem(serverId, accountId, itemId) && it.isPlayable }

  /** Any live or completed entry for a Jellyfin item, used to avoid duplicates. */
  fun entryForJellyfinItem(
    serverId: Long,
    accountId: String,
    itemId: String,
  ): AppDownload? =
    downloads.value.firstOrNull { it.isJellyfinItem(serverId, accountId, itemId) && (it.isActive || it.isPlayable) }

  // Rows saved before accounts were recorded belong to whoever is signed in to that server.
  private fun AppDownload.isJellyfinItem(
    serverId: Long,
    accountId: String,
    itemId: String,
  ): Boolean =
    entity.jellyfinItemId == itemId &&
      entity.jellyfinServerId == serverId.toString() &&
      (entity.jellyfinAccountId == null || entity.jellyfinAccountId == accountId)

  private class RestartDownloadException(
    message: String,
  ) : IOException(message)

  private class CancelledDownloadException : IOException("Cancelled")

  companion object {
    private const val TAG = "AppDownloadManager"

    /**
     * QuantumMPV 2.x kept the magnet as given and `torrent:<hash>:<index>` beside it. This engine reads
     * the file index from the magnet and finds rows by [torrentDownloadKey]. Null for any other row.
     */
    internal fun upgradedTorrentRow(entity: DownloadItemEntity): DownloadItemEntity? {
      val key = entity.sourceUrl?.takeIf { entity.source == DownloadSources.TORRENT && it.startsWith("torrent:") }
      val hash = key?.removePrefix("torrent:")?.substringBefore(':') ?: return null
      val index = key.substringAfterLast(':').toIntOrNull()?.takeIf { it >= 0 } ?: return null
      val magnet = parseMagnet(entity.url)?.cleanMagnetUri ?: "magnet:?xt=urn:btih:$hash"
      return entity.copy(
        url = "${magnetWithoutFileSelection(magnet)}&so=$index",
        sourceUrl = torrentDownloadKey(hash, index),
      )
    }

    private fun legacySidecarManifest(
      directory: File,
      videoFileName: String,
    ): File {
      val digest =
        java.security.MessageDigest
          .getInstance("SHA-256")
          .digest(videoFileName.substringBeforeLast('.').toByteArray(Charsets.UTF_8))
          .joinToString("") { "%02x".format(it) }
          .take(16)
      return File(directory, ".quantummpv-sidecars-$digest.txt")
    }

    internal fun torrentDownloadKey(
      infoHash: String,
      fileIndex: Int,
    ): String = "magnet:?xt=urn:btih:${infoHash.lowercase()}&so=$fileIndex"

    internal fun notifyCompletedMedia(
      context: Context,
      file: File,
    ) {
      fun notifyLibraryChanged() {
        com.quantummpv.app.repository.MediaFileRepository
          .clearCache()
        com.quantummpv.app.utils.media.MediaLibraryEvents
          .notifyChanged()
      }

      runCatching {
        android.media.MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null) { _, _ ->
          notifyLibraryChanged()
        }
      }.onFailure { error ->
        Log.w(TAG, "Could not index downloaded media", error)
        notifyLibraryChanged()
      }
    }

    private const val PART_SUFFIX = ".part"
    private const val RESUME_SUFFIX = ".resume"
    private val CREDENTIAL_HEADERS =
      setOf("x-emby-token", "x-emby-authorization", "x-mediabrowser-token", "authorization")
    private const val PROGRESS_INTERVAL_MS = 750L
    private const val DB_WRITE_INTERVAL_MS = 1_500L

    val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub", "sup", "idx", "txt")

    fun subtitleExtension(url: String): String {
      val path = url.substringBefore('?').substringBefore('#')
      val ext = path.substringAfterLast('.', "").lowercase()
      return if (ext in SUBTITLE_EXTENSIONS) ext else "srt"
    }

    /** Headers are stored one per line as `name: value` in the registry row. */
    fun encodeHeaders(headers: Map<String, String>): String? =
      headers.takeIf { it.isNotEmpty() }?.entries?.joinToString("\n") { "${it.key}: ${it.value}" }

    fun decodeHeaders(encoded: String?): Map<String, String> =
      encoded
        ?.lineSequence()
        ?.mapNotNull { line ->
          val separator = line.indexOf(": ")
          if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 2)
        }?.toMap()
        .orEmpty()
  }
}
