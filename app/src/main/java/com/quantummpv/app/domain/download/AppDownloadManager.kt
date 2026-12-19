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
import android.util.Log
import android.widget.Toast
import com.quantummpv.app.R
import com.quantummpv.app.database.dao.DownloadItemDao
import com.quantummpv.app.database.entities.DownloadItemEntity
import com.quantummpv.app.network.SharedHttpClient
import com.quantummpv.app.network.awaitResponse
import com.quantummpv.app.utils.media.PlaybackSubtitleTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * In-app direct-file download engine: streams with OkHttp straight into the selected
 * download folder (`<name>.part` in place, renamed on completion), resumes interrupted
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

  private val httpClient =
    SharedHttpClient.derive {
      connectTimeout(30, TimeUnit.SECONDS)
      readTimeout(60, TimeUnit.SECONDS)
    }

  private val torrentEnqueueLock = kotlinx.coroutines.sync.Mutex()

  private val outputReservations = DownloadOutputReservations(dao)

  private val sidecarJobs = ConcurrentHashMap<String, Job>()

  private val cancelledSidecarKeys: MutableSet<String> =
    Collections.synchronizedSet(mutableSetOf<String>())

  private val cancelledIds: MutableSet<Long> = Collections.synchronizedSet(mutableSetOf<Long>())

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
      val unfinished =
        dao.getAll().filter {
          AppDownloadStatus.from(it.status).let { s -> s == AppDownloadStatus.QUEUED || s == AppDownloadStatus.RUNNING }
        }
      if (unfinished.isNotEmpty()) {
        // Conditional, so a row the user cancelled since the read above is not written back to the queue.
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
  ) {
    scope.launch { insertQueued(url, directory, fileName, meta, headers) }
  }

  private suspend fun insertQueued(
    url: String,
    directory: File,
    fileName: String,
    meta: DownloadMetadata,
    headers: Map<String, String> = emptyMap(),
  ) {
    run {
      runCatching {
        if (!directory.exists()) directory.mkdirs()
        check(directory.isDirectory && directory.canWrite()) {
          context.getString(R.string.downloads_location_invalid)
        }
        val reservation = outputReservations.reserve(directory, fileName)
        try {
          dao.insert(
            DownloadItemEntity(
              url = url,
              dirPath = directory.absolutePath,
              fileName = reservation.fileName,
              // Auth headers ride along for the worker, encoded as simple lines.
              stagingPath = encodeHeaders(headers),
              status = AppDownloadStatus.QUEUED.name,
              source = meta.source,
              title = meta.title,
              posterUrl = meta.posterUrl,
              sourceUrl = meta.sourceUrl,
              jellyfinServerId = meta.jellyfinServerId,
              jellyfinItemId = meta.jellyfinItemId,
              jellyfinSeriesName = meta.jellyfinSeriesName,
              seasonNumber = meta.seasonNumber,
              episodeNumber = meta.episodeNumber,
              isAudio = meta.isAudio,
            ),
          )
        } finally {
          outputReservations.release(reservation)
        }
        DirectDownloadService.start(context)
      }.onFailure { error -> reportEnqueueFailure(url, error) }
    }
  }

  private fun reportEnqueueFailure(
    url: String,
    error: Throwable,
  ) {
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

  /**
   * Queues one file of a torrent (mpvRx ef78e6a5) into `Torrents/<title> [<hash>]/<its path in the torrent>`, so two
   * torrents, or two files of one torrent with the same name, never share a destination. A file already queued or
   * downloaded is not queued twice, and a name another row or file already holds gets a numbered suffix. Allocation
   * runs under one lock, so two quick taps cannot claim the same destination.
   */
  fun enqueueTorrent(
    source: String,
    fileIndex: Int,
    filePath: String,
    title: String,
  ) {
    val key = torrentDownloadKey(source, fileIndex) ?: return
    scope.launch {
      // The database read and name allocation can throw too; report them like any other enqueue failure.
      runCatching { enqueueTorrentLocked(source, key, filePath, title) }.onFailure {
        if (it is kotlinx.coroutines.CancellationException) throw it
        reportEnqueueFailure(key, it)
      }
    }
  }

  private suspend fun enqueueTorrentLocked(
    source: String,
    key: String,
    filePath: String,
    title: String,
  ) {
    torrentEnqueueLock.withLock {
        val rows = dao.getAll()
        val existing = rows.filter { it.source == DownloadSources.TORRENT && it.sourceUrl == key }.map(::AppDownload)
        if (existing.any { it.isActive || it.isPlayable }) return@withLock
        val (directory, fileName) = torrentDestination(locations.root(), title, key, filePath) { candidate ->
          candidate.exists() || rows.any { File(it.dirPath, it.fileName) == candidate || File(it.dirPath, it.fileName + PART_SUFFIX) == candidate }
        }
        insertQueued(source, directory, fileName, DownloadMetadata(source = DownloadSources.TORRENT, title = title, sourceUrl = key))
      }
  }

  /** Runs queued rows sequentially until the queue drains. Called from the service. */
  suspend fun drainQueue(onUpdate: (ActiveSnapshot) -> Unit) {
    while (true) {
      val next =
        dao.getAll()
          .filter { it.status == AppDownloadStatus.QUEUED.name }
          .minByOrNull { it.timeQueued } ?: break
      runDownload(next, onUpdate)
    }
    _activeSnapshot.value = null
  }

  fun queuedCount(): Int = downloads.value.count { it.status == AppDownloadStatus.QUEUED }

  /** Cancels whatever transfer the service is currently running. */
  fun cancelActive() {
    _activeSnapshot.value?.let { cancel(it.id) }
  }

  internal suspend fun runDownload(
    entity: DownloadItemEntity,
    onUpdate: (ActiveSnapshot) -> Unit,
  ) {
    val id = entity.id
    // Claim the row only while it is still queued: a Cancel that won the race leaves it CANCELLED and it is skipped.
    // The cancel flag is not cleared here, so a Cancel tapped after the claim is still seen; retry() clears it.
    if (dao.transition(id, AppDownloadStatus.QUEUED.name, AppDownloadStatus.RUNNING.name) == 0) return

    val directory = File(entity.dirPath)
    val finalFile = File(directory, entity.fileName)
    val partFile = jobPartialFile(entity)

    val result =
      runCatching {
        if (!directory.exists()) directory.mkdirs()
        if (entity.source == DownloadSources.TORRENT) return@runCatching downloadTorrent(entity, partFile, finalFile, onUpdate)
        var resumeFrom = if (partFile.isFile) partFile.length() else 0L

        val requestBuilder = Request.Builder().url(entity.url).get()
        decodeHeaders(entity.stagingPath).forEach { (key, value) -> requestBuilder.header(key, value) }
        if (resumeFrom > 0) requestBuilder.header("Range", "bytes=$resumeFrom-")

        httpClient.newCall(requestBuilder.build()).awaitResponse().use { response ->
          if (resumeFrom > 0 && response.code != 206) {
            // Server ignored the range; start over.
            partFile.delete()
            resumeFrom = 0
          }
          check(response.isSuccessful) { "HTTP ${response.code}" }
          val body = response.body
          val totalBytes =
            body.contentLength().takeIf { it > 0 }?.plus(resumeFrom) ?: 0L

          var downloaded = resumeFrom
          var windowBytes = 0L
          var windowStart = System.currentTimeMillis()
          var lastDbWrite = 0L

          body.byteStream().use { input ->
            FileOutputStream(partFile, resumeFrom > 0).use { output ->
              val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
              while (true) {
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
                    dao.findById(id)?.let {
                      dao.update(it.copy(progress = progress, totalBytes = totalBytes))
                    }
                  }
                }
              }
            }
          }

          finalizeOwned(entity, partFile, finalFile)
          totalBytes.takeIf { it > 0 } ?: finalFile.length()
        }
      }

    result
      .onSuccess { total ->
        if (id in cancelledIds) {
          runCatching { finalFile.delete() }
          dao.findById(id)?.let { dao.update(it.copy(status = AppDownloadStatus.CANCELLED.name)) }
        } else {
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
        }
      }.onFailure { error ->
        when {
          error is CancelledDownloadException || id in cancelledIds -> {
            runCatching { deleteJobArtifacts(entity) }
            dao.findById(id)?.let { dao.update(it.copy(status = AppDownloadStatus.CANCELLED.name)) }
          }
          else -> {
            Log.e(TAG, "Download failed for ${entity.url}", error)
            // Keep the job-owned partial so retry resumes from where it stopped.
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

  private fun finalizeOwned(
    entity: DownloadItemEntity,
    partFile: File,
    finalFile: File,
  ) {
    if (entity.id in cancelledIds) throw CancelledDownloadException()
    finalizeWithoutReplacing(partFile, finalFile) { context.getString(R.string.downloads_name_taken, finalFile.name) }
    if (entity.id in cancelledIds) {
      runCatching { finalFile.delete() }
      throw CancelledDownloadException()
    }
  }

  private fun deleteJobArtifacts(entity: DownloadItemEntity) {
    val directory = File(entity.dirPath)
    runCatching { jobPartialFile(entity).delete() }
    runCatching { File(directory, jobPartialFile(entity).name + RESUME_SUFFIX).delete() }
  }

  /** A torrent row: its own short-lived engine, never the playback one, and no resume (the swarm is asked again). */
  private suspend fun downloadTorrent(
    entity: DownloadItemEntity,
    partFile: File,
    finalFile: File,
    onUpdate: (ActiveSnapshot) -> Unit,
  ): Long {
    val fileIndex = torrentFileIndex(entity.sourceUrl) ?: error("Invalid torrent download")
    val engine = com.quantummpv.app.domain.torrent.TorrentStreamingEngine(context)
    try {
      val total =
        engine.downloadFile(entity.url, fileIndex, partFile, isCancelled = { entity.id in cancelledIds }) { done, size, speed ->
          if (entity.id in cancelledIds) throw CancelledDownloadException()
          val progress = if (size > 0) ((done * 100) / size).toInt().coerceIn(0, 100) else 0
          val snapshot = ActiveSnapshot(entity.id, entity.title.ifBlank { entity.fileName }, progress, done, size, speed)
          _activeSnapshot.value = snapshot
          onUpdate(snapshot)
          dao.findById(entity.id)?.let { dao.update(it.copy(progress = progress, totalBytes = size)) }
        }
      if (entity.id in cancelledIds) throw CancelledDownloadException()
      finalizeOwned(entity, partFile, finalFile)
      return total
    } catch (error: Throwable) {
      // A torrent download restarts rather than resumes, so a partial copy is only wasted space.
      partFile.delete()
      throw error
    } finally {
      engine.shutdown()
    }
  }

  /**
   * Fetches external subtitle tracks as sidecar files named `<videoBaseName>.<label>.<ext>`.
   * Failures are logged and skipped: subtitles must never block a video download.
   */
  fun enqueueSubtitleSidecars(
    directory: File,
    videoFileName: String,
    tracks: List<PlaybackSubtitleTrack>,
  ) {
    if (tracks.isEmpty()) return
    val key = sidecarKey(directory, videoFileName)
    cancelledSidecarKeys.remove(key)
    sidecarJobs.remove(key)?.cancel()
    val baseName = videoFileName.substringBeforeLast('.')
    val job =
      scope.launch {
        try {
          tracks.forEachIndexed { index, track ->
            if (!currentCoroutineContext().isActive || key in cancelledSidecarKeys) return@launch
            runCatching {
              val extension = subtitleExtension(track.url)
              val label =
                DownloadLocations
                  .sanitizeName(track.languageCode ?: track.label.ifBlank { "sub${index + 1}" })
                  .replace(' ', '_')
                  .take(24)
              val target = File(directory, "$baseName.$label.$extension")
              if (target.exists()) return@forEachIndexed
              val request = Request.Builder().url(track.url).get().build()
              httpClient.newCall(request).awaitResponse().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}" }
                val body = response.body.bytes()
                check(body.isNotEmpty()) { "Empty subtitle body" }
                if (!directory.exists()) directory.mkdirs()
                if (key in cancelledSidecarKeys || !currentCoroutineContext().isActive) return@launch
                val temp = File(directory, ".quantummpv-sidecar-${System.nanoTime()}-$index.part")
                try {
                  if (!temp.createNewFile()) error("Could not reserve subtitle temp file")
                  temp.writeBytes(body)
                  if (key in cancelledSidecarKeys || !currentCoroutineContext().isActive) return@launch
                  finalizeWithoutReplacing(temp, target) { "Subtitle sidecar already exists" }
                  recordOwnedSidecar(directory, videoFileName, target.name)
                } finally {
                  if (temp.exists() && temp != target) runCatching { temp.delete() }
                }
              }
              Log.d(TAG, "Saved subtitle sidecar: ${target.name}")
            }.onFailure { error ->
              if (error is kotlinx.coroutines.CancellationException) throw error
              Log.w(TAG, "Subtitle sidecar failed for ${redactUrl(track.url)}: ${error.message}")
            }
          }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
          throw cancelled
        }
      }
    sidecarJobs[key] = job
    job.invokeOnCompletion { sidecarJobs.remove(key, job) }
  }

  private fun cancelSidecarWork(
    directory: File,
    videoFileName: String,
  ) {
    val key = sidecarKey(directory, videoFileName)
    cancelledSidecarKeys.add(key)
    sidecarJobs.remove(key)?.cancel()
  }

  private fun sidecarKey(
    directory: File,
    videoFileName: String,
  ): String {
    val canonical = runCatching { directory.canonicalPath }.getOrDefault(directory.absolutePath)
    return "$canonical\u0000$videoFileName"
  }

  @Synchronized
  private fun recordOwnedSidecar(
    directory: File,
    videoFileName: String,
    sidecarName: String,
  ) {
    val manifest = sidecarManifestFile(directory, videoFileName)
    val existing =
      if (manifest.isFile) manifest.readLines() else emptyList()
    if (sidecarName in existing) return
    manifest.appendText(sidecarName + "\n")
  }

  private fun ownedSidecarFiles(download: AppDownload): List<File> {
    val directory = download.file.parentFile ?: return emptyList()
    val manifest = sidecarManifestFile(directory, download.entity.fileName)
    if (!manifest.isFile) return emptyList()
    val baseName = download.entity.fileName.substringBeforeLast('.')
    val directoryPath = runCatching { directory.canonicalPath }.getOrDefault(directory.absolutePath)
    return manifest.readLines().mapNotNull { name ->
      val file = File(directory, name)
      val parent = file.parentFile?.let { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
      file.takeIf {
        it.isFile &&
          parent == directoryPath &&
          isSidecarName(it.name, baseName)
      }
    }
  }

  /** Sidecar subtitle files saved next to a completed download. */
  fun sidecarSubtitles(download: AppDownload): List<File> {
    val baseName = download.entity.fileName.substringBeforeLast('.')
    return download.file.parentFile
      ?.listFiles()
      ?.filter { file ->
        file.isFile &&
          !file.name.startsWith(".") &&
          file.name != download.entity.fileName &&
          isSidecarName(file.name, baseName)
      }.orEmpty()
  }

  private fun isSidecarName(
    name: String,
    baseName: String,
  ): Boolean = name.startsWith("$baseName.") && name.substringAfterLast('.', "").lowercase() in SUBTITLE_EXTENSIONS

  fun cancel(id: Long) {
    // Flag first: if the worker claims the row before the update below, it still sees the cancel.
    cancelledIds.add(id)
    scope.launch {
      // A queued row is cancelled here in one statement; a running one is stopped by the worker through the flag.
      if (dao.transition(id, AppDownloadStatus.QUEUED.name, AppDownloadStatus.CANCELLED.name) == 1) cancelledIds.remove(id)
    }
  }

  fun retry(id: Long) {
    scope.launch {
      val entity = dao.findById(id) ?: return@launch
      if (entity.status == AppDownloadStatus.RUNNING.name) return@launch
      // A Cancel of a row that had already ended leaves its flag; the new attempt must not inherit it.
      cancelledIds.remove(id)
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
      val directory = File(entity.dirPath)
      cancelSidecarWork(directory, entity.fileName)
      if (download.isActive) cancelledIds.add(entity.id)
      runCatching { deleteJobArtifacts(entity) }
      if (deleteFile) {
        ownedSidecarFiles(download).forEach { runCatching { it.delete() } }
        runCatching { download.file.delete() }
      }
      runCatching { sidecarManifestFile(directory, entity.fileName).delete() }
      dao.delete(entity.id)
    }
  }

  /** Completed, still-on-disk download for a Jellyfin item, if any. */
  fun playableForJellyfinItem(itemId: String): AppDownload? =
    downloads.value.firstOrNull { it.entity.jellyfinItemId == itemId && it.isPlayable }

  /** Any live or completed entry for a Jellyfin item, used to avoid duplicates. */
  fun entryForJellyfinItem(itemId: String): AppDownload? =
    downloads.value.firstOrNull {
      it.entity.jellyfinItemId == itemId && (it.isActive || it.isPlayable)
    }

  private class CancelledDownloadException : IOException("Cancelled")

  companion object {
    private const val TAG = "AppDownloadManager"
    private const val PART_SUFFIX = ".part"
    private const val RESUME_SUFFIX = ".resume"
    private const val JOB_PREFIX = ".quantummpv-download-"
    private const val SIDECAR_MANIFEST_PREFIX = ".quantummpv-sidecars-"
    private const val PROGRESS_INTERVAL_MS = 750L
    private const val DB_WRITE_INTERVAL_MS = 1_500L

    internal fun jobPartialFile(entity: DownloadItemEntity): File =
      File(File(entity.dirPath), "$JOB_PREFIX${entity.id}-${entity.timeQueued}$PART_SUFFIX")

    internal fun sidecarManifestFile(
      directory: File,
      videoFileName: String,
    ): File {
      val baseName = videoFileName.substringBeforeLast('.')
      val digest =
        MessageDigest
          .getInstance("SHA-256")
          .digest(baseName.toByteArray(Charsets.UTF_8))
          .joinToString("") { "%02x".format(it) }
          .take(16)
      return File(directory, "$SIDECAR_MANIFEST_PREFIX$digest.txt")
    }

    internal fun redactUrl(url: String): String = com.quantummpv.app.utils.CredentialRedaction.redactUrl(url)

    val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub", "sup", "idx", "txt")

    fun subtitleExtension(url: String): String {
      val path = url.substringBefore('?').substringBefore('#')
      val ext = path.substringAfterLast('.', "").lowercase()
      return if (ext in SUBTITLE_EXTENSIONS) ext else "srt"
    }

    /**
     * Moves a finished `.part` file to [finalFile] without ever replacing another file. `renameTo` replaces silently,
     * so the name is first reserved with an exclusive create; an empty file of that name is taken as our own reservation
     * left by a killed process (replacing an empty file loses nothing).
     */
    internal fun finalizeWithoutReplacing(
      partFile: File,
      finalFile: File,
      nameTaken: () -> String,
    ) {
      val reserved = finalFile.createNewFile() || (finalFile.isFile && finalFile.length() == 0L)
      check(reserved, nameTaken)
      if (!partFile.renameTo(finalFile)) {
        finalFile.delete()
        error("Could not finalize file in download folder")
      }
    }

    /** `torrent:<info hash>:<file index>`, the identity of one torrent file in the registry; null for a non-torrent source. */
    fun torrentDownloadKey(
      source: String,
      fileIndex: Int,
    ): String? =
      com.quantummpv.app.domain.torrent
        .canonicalInfoHash(source)
        ?.takeIf { fileIndex >= 0 }
        ?.let { "torrent:${it.lowercase()}:$fileIndex" }

    /**
     * Where one torrent file goes: a folder per torrent (title and the first 8 hash digits), the file's own folders inside
     * it, each name sanitised. [taken] says a candidate is in use; then " (2)", " (3)"... is tried before the extension.
     */
    internal fun torrentDestination(
      root: File,
      title: String,
      key: String,
      filePath: String,
      taken: (File) -> Boolean,
    ): Pair<File, String> {
      val hash = key.removePrefix("torrent:").substringBefore(':').take(8)
      val segments = filePath.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }.map(DownloadLocations::sanitizeName)
      var directory = File(File(root, "Torrents"), DownloadLocations.sanitizeName("${title.take(80)} [$hash]"))
      segments.dropLast(1).forEach { directory = File(directory, it) }
      val name = segments.lastOrNull() ?: "download"
      val base = name.substringBeforeLast('.', name)
      val extension = name.substringAfterLast('.', "").let { if (it.isEmpty() || it == name) "" else ".$it" }
      val chosen = (1..999).asSequence().map { if (it == 1) name else "$base ($it)$extension" }.firstOrNull { !taken(File(directory, it)) } ?: error("No free file name")
      return directory to chosen
    }

    fun torrentFileIndex(key: String?): Int? =
      key
        ?.takeIf { it.startsWith("torrent:") }
        ?.substringAfterLast(':')
        ?.toIntOrNull()
        ?.takeIf { it >= 0 }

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
