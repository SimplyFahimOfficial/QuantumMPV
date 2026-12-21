/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.torrent

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.quantummpv.app.utils.media.MediaInfoParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.libtorrent4j.AlertListener
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.swig.settings_pack
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class TorrentStreamingEngine(
  context: Context,
) {
  companion object {
    private const val TAG = "TorrentStreamingEngine"
    private const val METADATA_TIMEOUT_MS = 90_000L
    private const val MAX_METADATA_BYTES = 16L * 1024L * 1024L
    private const val MAX_TORRENT_FILES = 100_000
    private const val STATUS_INTERVAL_MS = 1_000L
    private const val DOWNLOAD_IDLE_TIMEOUT_MS = 120_000L
    private const val PRIVATE_STAGING_DIR = "torrent_staging"
    private const val STAGING_DATA_NAME = "data"
    private const val STAGING_MANIFEST_NAME = "manifest.txt"
    private const val STAGING_RECHECK_TIMEOUT_MS = 120_000L

    private val playableMimeTypes =
      mapOf(
        "3g2" to "video/3gpp2",
        "3gp" to "video/3gpp",
        "asf" to "video/x-ms-asf",
        "avi" to "video/x-msvideo",
        "divx" to "video/*",
        "f4v" to "video/mp4",
        "flv" to "video/x-flv",
        "m2ts" to "video/mp2t",
        "m2v" to "video/mpeg",
        "m4s" to "video/iso.segment",
        "m4v" to "video/mp4",
        "mkv" to "video/x-matroska",
        "mov" to "video/quicktime",
        "mp4" to "video/mp4",
        "mpeg" to "video/mpeg",
        "mpg" to "video/mpeg",
        "mts" to "video/mp2t",
        "ogm" to "video/ogg",
        "ogv" to "video/ogg",
        "rm" to "video/*",
        "rmvb" to "video/*",
        "ts" to "video/mp2t",
        "vob" to "video/mpeg",
        "webm" to "video/webm",
        "wmv" to "video/x-ms-wmv",
        "xvid" to "video/*",
        "aac" to "audio/aac",
        "ac3" to "audio/ac3",
        "aif" to "audio/aiff",
        "aiff" to "audio/aiff",
        "alac" to "audio/mp4",
        "ape" to "audio/*",
        "dff" to "audio/*",
        "dsf" to "audio/*",
        "dts" to "audio/vnd.dts",
        "eac3" to "audio/eac3",
        "flac" to "audio/flac",
        "m4a" to "audio/mp4",
        "mka" to "audio/x-matroska",
        "mp1" to "audio/mpeg",
        "mp2" to "audio/mpeg",
        "mp3" to "audio/mpeg",
        "oga" to "audio/ogg",
        "ogg" to "audio/ogg",
        "opus" to "audio/opus",
        "ra" to "audio/*",
        "tak" to "audio/*",
        "tta" to "audio/*",
        "wav" to "audio/wav",
        "wave" to "audio/wav",
        "weba" to "audio/webm",
        "wma" to "audio/x-ms-wma",
      )
  }

  private data class ActiveStream(
    val session: SessionManager,
    val handle: TorrentHandle,
    val proxy: TorrentProxyServer,
    val cacheDir: File,
    val statsJob: Job,
  )

  private data class PreparedTorrent(
    val handle: TorrentHandle,
    val info: TorrentInfo,
    val requestedFileIndex: Int?,
    val durableSource: String,
    val infoHash: String,
  )

  private data class PreparedSession(
    val id: String,
    val session: SessionManager,
    val handle: TorrentHandle,
    val info: TorrentInfo,
    val cacheDir: File,
    val requestedFileIndex: Int?,
    val durableSource: String,
    val infoHash: String,
    val torrentName: String,
    val playableFiles: List<TorrentFileItem>,
  ) {
    fun catalog() =
      TorrentCatalog(
        preparationId = id,
        source = durableSource,
        infoHash = infoHash,
        torrentName = torrentName,
        playableFiles = playableFiles,
      )
  }

  private val appContext = context.applicationContext
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val lifecycleMutex = Mutex()
  private val generation = AtomicLong(0L)
  private val httpClient =
    OkHttpClient
      .Builder()
      .connectTimeout(20L, TimeUnit.SECONDS)
      .readTimeout(30L, TimeUnit.SECONDS)
      .callTimeout(45L, TimeUnit.SECONDS)
      .build()

  private val _state = MutableStateFlow<TorrentStreamingState>(TorrentStreamingState.Idle)
  val state: StateFlow<TorrentStreamingState> = _state.asStateFlow()

  @Volatile
  private var active: ActiveStream? = null

  @Volatile
  private var prepared: PreparedSession? = null

  @Volatile
  private var closed = false
  private val retainedMetadata = RetainedTorrentMetadata(File(appContext.cacheDir, "torrent_metadata"))

  /**
   * Resolves and validates torrent metadata without downloading a media file.
   *
   * The returned opaque token keeps the prepared native session alive so the selected file can
   * start immediately in [startStream] without fetching magnet metadata a second time.
   */
  suspend fun prepareTorrent(source: String): TorrentCatalog =
    withContext(Dispatchers.IO) {
      val startGeneration = generation.incrementAndGet()
      lifecycleMutex.withLock {
        check(!closed) { "Torrent streaming engine is shut down" }
        cleanupActive()
        cleanupPrepared()
        ensureCurrent(startGeneration)

        val preparedSession = createPreparedSession(source, null, startGeneration)
        prepared = preparedSession
        _state.value = TorrentStreamingState.Idle
        preparedSession.catalog()
      }
    }

  suspend fun startStream(request: TorrentStreamRequest): TorrentStreamResult =
    withContext(Dispatchers.IO) {
      val startGeneration = generation.incrementAndGet()
      lifecycleMutex.withLock {
        check(!closed) { "Torrent streaming engine is shut down" }
        cleanupActive()
        ensureCurrent(startGeneration)

        var sessionToClean: PreparedSession? = null
        var proxy: TorrentProxyServer? = null
        try {
          val reusable =
            request.preparationId
              ?.let { token -> prepared?.takeIf { it.id == token } }
          val preparedSession =
            if (reusable != null) {
              prepared = null
              reusable
            } else {
              cleanupPrepared()
              createPreparedSession(request.source, request.fileIndex, startGeneration)
            }
          sessionToClean = preparedSession
          ensureCurrent(startGeneration)

          val selectedIndex = request.fileIndex ?: preparedSession.requestedFileIndex
          val selected =
            when {
              selectedIndex != null ->
                preparedSession.playableFiles.firstOrNull { it.index == selectedIndex }
                  ?: throw streamError("The selected torrent file is not playable.")
              preparedSession.playableFiles.size == 1 -> preparedSession.playableFiles.single()
              else -> throw streamError("Choose an episode or movie before starting this torrent.")
            }

          configureStreaming(preparedSession.handle, preparedSession.info, selected)
          ensureCurrent(startGeneration)

          val storage = preparedSession.info.files()
          val fileOffset = storage.fileOffset(selected.index)
          val pieceLength = preparedSession.info.pieceLength()
          val firstPiece = (fileOffset / pieceLength).toInt()
          val lastPiece = ((fileOffset + selected.size - 1L) / pieceLength).toInt()
          val selectedPath = safeCacheFile(preparedSession.cacheDir, selected.path)

          val startedProxy =
            TorrentProxyServer(
              target =
                TorrentProxyServer.Target(
                  handle = preparedSession.handle,
                  file = selectedPath,
                  fileOffset = fileOffset,
                  fileSize = selected.size,
                  pieceLength = pieceLength,
                  firstPiece = firstPiece,
                  lastPiece = lastPiece,
                  mimeType = selected.mimeType,
                ),
            ).also { it.start() }
          proxy = startedProxy

          val result =
            TorrentStreamResult(
              localUrl = startedProxy.serverUrl,
              selectedFile = selected,
              source = preparedSession.durableSource,
              infoHash = preparedSession.infoHash,
              torrentName = preparedSession.torrentName,
              playableFiles = preparedSession.playableFiles,
            )
          val statsJob = startStatsMonitoring(startGeneration, preparedSession.handle, result)
          active =
            ActiveStream(
              preparedSession.session,
              preparedSession.handle,
              startedProxy,
              preparedSession.cacheDir,
              statsJob,
            )
          sessionToClean = null
          proxy = null

          _state.value = result.toStreamingState()
          result
        } catch (cancellation: CancellationException) {
          proxy?.close()
          sessionToClean?.let(::cleanupPreparedSession)
          if (generation.get() == startGeneration) _state.value = TorrentStreamingState.Idle
          throw cancellation
        } catch (error: Throwable) {
          proxy?.close()
          sessionToClean?.let(::cleanupPreparedSession)
          val safe = (error as? TorrentStreamException) ?: streamError("Couldn't start torrent streaming.", error)
          if (error is LinkageError) {
            Log.e(TAG, "Torrent native runtime is unavailable", error)
          } else {
            Log.e(TAG, "Torrent start failed (${error::class.java.simpleName})")
          }
          if (generation.get() == startGeneration) _state.value = TorrentStreamingState.Error(safe.message.orEmpty())
          throw safe
        }
      }
    }

  /**
   * Downloads one file of the torrent into [destination] (mpvRx ef78e6a5). Meant for an engine of its own, owned by the
   * download worker, never the playback engine. The whole file is fetched in rarest-first order, checked piece by
   * piece, then copied out once the native session has stopped writing. Two minutes without new data fail the
   * download. [onProgress] gets bytes done, file size and download speed once a second, and may throw to stop.
   */
  suspend fun downloadFile(
    source: String,
    fileIndex: Int,
    destination: File,
    isCancelled: () -> Boolean = { false },
    onProgress: suspend (Long, Long, Long) -> Unit,
  ): Long =
    withContext(Dispatchers.IO) {
      val hash = parseMagnet(source)?.infoHash ?: throw streamError("Invalid torrent download source.")
      if (isCancelled()) throw streamError("Download cancelled.")
      // shortcut: a Cancel during the metadata exchange is seen once it ends (at most 90 s); interrupt it if users wait.
      val prepared = createPreparedSession(source, fileIndex, generation.get())
      var stagedData: File? = null
      var partialCache: File? = null
      var published = false
      try {
        if (isCancelled()) throw streamError("Download cancelled.")
        if (!prepared.infoHash.equals(hash, ignoreCase = true)) throw streamError("Torrent metadata changed.")
        val selected =
          prepared.playableFiles.firstOrNull { it.index == fileIndex && it.size > 0 }
            ?: throw streamError("The selected torrent file is not playable.")
        val file = safeCacheFile(prepared.cacheDir, selected.path)
        partialCache = file
        val handle = prepared.handle
        val storageInfo = prepared.info.files()
        val pieceLengthInfo = prepared.info.pieceLength().toLong()
        val fileOffsetInfo = storageInfo.fileOffset(selected.index)
        val firstPieceInfo = (fileOffsetInfo / pieceLengthInfo).toInt()
        val lastPieceInfo = ((fileOffsetInfo + selected.size - 1L) / pieceLengthInfo).toInt()
        stagedData =
          prepareTorrentStaging(
            prepared = prepared,
            selected = selected,
            offset = fileOffsetInfo,
            pieceLength = pieceLengthInfo,
            firstPiece = firstPieceInfo,
            lastPiece = lastPieceInfo,
            cacheFile = file,
          )
        monitorTorrentErrors(prepared.session) { failure ->
          val storage = prepared.info.files()
          val pieceLength = prepared.info.pieceLength().toLong()
          val offset = storage.fileOffset(selected.index)
          val pieces = (offset / pieceLength).toInt()..((offset + selected.size - 1L) / pieceLength).toInt()
          val priorities = Array(storage.numFiles()) { Priority.IGNORE }
          priorities[selected.index] = Priority.TOP_PRIORITY
          handle.prioritizeFiles(priorities)
          handle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
          handle.unsetFlags(TorrentFlags.UPLOAD_MODE)
          handle.resume()

          var lastBytes = -1L
          var lastProgressAt = SystemClock.elapsedRealtime()
          while (true) {
            currentCoroutineContext().ensureActive()
            failure.get()?.let { throw it }
            if (!handle.isValid) throw streamError("The torrent session stopped before the download finished.")
            val bytes = handle.fileProgress().getOrNull(selected.index)?.coerceIn(0L, selected.size) ?: 0L
            val now = SystemClock.elapsedRealtime()
            if (bytes > lastBytes) {
              lastBytes = bytes
              lastProgressAt = now
            } else if (now - lastProgressAt >= DOWNLOAD_IDLE_TIMEOUT_MS) {
              throw streamError("No torrent data received for two minutes. Check that peers are available and try again.")
            }
            onProgress(bytes, selected.size, handle.status().downloadPayloadRate().toLong())
            if (bytes == selected.size && pieces.all(handle::havePiece)) break
            delay(STATUS_INTERVAL_MS)
          }
        }
        // Native writes finish before the verified payload is copied out.
        prepared.session.stop()
        if (!file.isFile || file.length() != selected.size) throw streamError("The downloaded file is incomplete.")
        val staged = stagedData ?: throw streamError("Private torrent staging is unavailable.")
        val stagedTemp = File(staged.parentFile, "$STAGING_DATA_NAME.tmp")
        file.inputStream().use { input ->
          java.io.FileOutputStream(stagedTemp).use { output ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
              currentCoroutineContext().ensureActive()
              // The copy of a large file takes long enough that a Cancel must stop it too.
              if (isCancelled()) throw streamError("Download cancelled.")
              val read = input.read(buffer)
              if (read < 0) break
              output.write(buffer, 0, read)
            }
          }
        }
        if (!stagedTemp.renameTo(staged)) {
          stagedTemp.delete()
          throw streamError("Couldn't save the downloaded torrent file.")
        }
        when (TorrentStagingPolicy.publish(staged, destination, ownedBySameDownload = true)) {
          PublishOutcome.PUBLISHED -> {
            published = true
            TorrentStagingPolicy.discardStaging(
              File(appContext.filesDir, PRIVATE_STAGING_DIR),
              TorrentStagingKey(prepared.infoHash.lowercase(Locale.US), selected.index),
            )
          }
          PublishOutcome.CONFLICT_UNRELATED_FILE -> throw streamError("A file with this name already exists.")
          PublishOutcome.FAILED -> throw streamError("Couldn't move the downloaded file into place.")
        }
        selected.size
      } finally {
        val staged = stagedData
        val cache = partialCache
        if (!published && staged != null && cache != null) {
          runCatching { savePartialStaging(cache, staged) }
        }
        cleanupPreparedSession(prepared)
      }
    }

  private suspend fun createPreparedSession(
    sourceValue: String,
    requestedFileIndex: Int?,
    startGeneration: Long,
  ): PreparedSession {
    val source = sourceValue.trim()
    if (source.isEmpty()) throw streamError("Torrent source is empty.")
    if (hasV2OnlyMagnet(source)) {
      throw streamError("BitTorrent v2-only torrents are not supported yet.")
    }
    val normalized = normalizeTorrentSource(source)
      ?: if (isMetadataUri(source)) source else throw streamError("Unsupported torrent source.")

    val cacheDir = File(appContext.cacheDir, "torrent_streaming/${UUID.randomUUID()}")
    if (!cacheDir.mkdirs() && !cacheDir.isDirectory) {
      throw streamError("Couldn't create the torrent streaming cache.")
    }

    var session: SessionManager? = null
    var handle: TorrentHandle? = null
    try {
      _state.value = TorrentStreamingState.Connecting("Starting Torrent Engine...")
      val startedSession = SessionManager()
      session = startedSession
      val settings =
        SettingsPack().apply {
          setMaxMetadataSize(MAX_METADATA_BYTES.toInt())
          setEnableDht(true)
          setEnableLsd(true)
          // Streaming only needs outgoing connections. Never ask the router to open an inbound
          // port on the user's behalf.
          setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), false)
          setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false)
        }
      startedSession.start(SessionParams(settings))
      ensureCurrent(startGeneration)

      val magnet = normalized.startsWith("magnet:?", ignoreCase = true)
      val retained = if (magnet) retainedPayload(normalized) else null
      val torrent =
        when {
          retained != null ->
            prepareMetadata(startedSession, cacheDir, normalized, requestedFileIndex ?: parseMagnet(normalized)?.fileIdx, startGeneration, retained)
          magnet -> prepareMagnet(startedSession, cacheDir, normalized, requestedFileIndex, startGeneration)
          else -> prepareMetadata(startedSession, cacheDir, normalized, requestedFileIndex, startGeneration)
        }
      handle = torrent.handle

      val files = validateAndEnumerateFiles(torrent.info, cacheDir)
      val playableFiles =
        files
          .filter { it.mimeType.isNotEmpty() }
          .sortedWith { f1, f2 ->
            MediaInfoParser.compareMediaFiles(f1.name, f1.index, f2.name, f2.index)
          }
      if (playableFiles.isEmpty()) throw streamError("Torrent contains no playable audio or video files.")
      val torrentName = safeDisplayName(torrent.info.name(), playableFiles.first().name)

      return PreparedSession(
        id = UUID.randomUUID().toString(),
        session = startedSession,
        handle = torrent.handle,
        info = torrent.info,
        cacheDir = cacheDir,
        requestedFileIndex = torrent.requestedFileIndex,
        durableSource = torrent.durableSource,
        infoHash = torrent.infoHash,
        torrentName = torrentName,
        playableFiles = playableFiles,
      )
    } catch (cancellation: CancellationException) {
      cleanupAfterPreparationFailure(session, handle, cacheDir)
      if (generation.get() == startGeneration) _state.value = TorrentStreamingState.Idle
      throw cancellation
    } catch (error: Throwable) {
      cleanupAfterPreparationFailure(session, handle, cacheDir)
      val safe = (error as? TorrentStreamException) ?: streamError("Couldn't read torrent metadata.", error)
      if (error is LinkageError) {
        Log.e(TAG, "Torrent native runtime is unavailable", error)
      } else {
        Log.e(TAG, "Torrent preparation failed (${error::class.java.simpleName})")
      }
      if (generation.get() == startGeneration) _state.value = TorrentStreamingState.Error(safe.message.orEmpty())
      throw safe
    }
  }

  /** Lifecycle-safe and non-blocking. Native shutdown and cache deletion run on the engine IO scope. */
  fun stopStream() {
    val stopGeneration = generation.incrementAndGet()
    active?.statsJob?.cancel()
    _state.value = TorrentStreamingState.Idle
    scope.launch {
      lifecycleMutex.withLock {
        if (generation.get() == stopGeneration) {
          cleanupActive()
          cleanupPrepared()
          _state.value = TorrentStreamingState.Idle
        }
      }
    }
  }

  /** Releases a picker preparation unless it has already been consumed by playback. */
  fun discardPreparation(preparationId: String) {
    if (preparationId.isBlank()) return
    scope.launch {
      lifecycleMutex.withLock {
        if (prepared?.id == preparationId) {
          cleanupPrepared()
          _state.value = TorrentStreamingState.Idle
        }
      }
    }
  }

  fun shutdown() {
    if (closed) return
    closed = true
    val stopGeneration = generation.incrementAndGet()
    active?.statsJob?.cancel()
    _state.value = TorrentStreamingState.Idle
    scope.launch {
      lifecycleMutex.withLock {
        if (generation.get() == stopGeneration) {
          cleanupActive()
          cleanupPrepared()
        }
      }
      scope.cancel()
    }
  }

  private suspend fun prepareMagnet(
    session: SessionManager,
    cacheDir: File,
    source: String,
    explicitFileIndex: Int?,
    startGeneration: Long,
  ): PreparedTorrent {
    val parsed = parseMagnet(source) ?: throw streamError("Magnet link does not contain a supported v1 info hash.")
    val hash = runCatching { Sha1Hash.parseHex(parsed.infoHash) }.getOrNull()
      ?: throw streamError("Magnet link contains an invalid v1 info hash.")

    _state.value = TorrentStreamingState.Connecting("Connecting to peers and fetching torrent metadata...")
    return monitorTorrentErrors(session) { failure ->
      // Upload mode still permits metadata exchange but prevents unselected payload files from
      // racing onto disk before their paths and priorities have been validated.
      session.download(parsed.cleanMagnetUri, cacheDir, TorrentFlags.UPLOAD_MODE)
      val handle = waitForHandle(session, hash, startGeneration, failure)
      // Preserve explicit/private tracker policy. Public fallbacks are only appropriate when the
      // source supplied no tracker at all.
      if (parsed.trackers.isEmpty()) {
        DEFAULT_TORRENT_TRACKERS.forEach { tracker -> handle.addTracker(AnnounceEntry(tracker)) }
        handle.forceReannounce()
      }
      val info = waitForMetadata(handle, startGeneration, failure)
      if (!info.hasV1()) throw streamError("BitTorrent v2-only torrents are not supported yet.")
      if (!info.infoHash().toHex().equals(parsed.infoHash, ignoreCase = true)) {
        throw streamError("Torrent metadata did not match the requested info hash.")
      }
      PreparedTorrent(
        handle = handle,
        info = info,
        requestedFileIndex = explicitFileIndex ?: parsed.fileIdx,
        durableSource = magnetWithoutFileSelection(parsed.cleanMagnetUri),
        infoHash = parsed.infoHash.lowercase(),
      )
    }
  }

  private suspend fun prepareMetadata(
    session: SessionManager,
    cacheDir: File,
    source: String,
    requestedFileIndex: Int?,
    startGeneration: Long,
    retained: ByteArray? = null,
  ): PreparedTorrent {
    _state.value = TorrentStreamingState.Connecting("Reading torrent metadata...")
    val payload = retained ?: readMetadata(source)
    val endpoints = runCatching { extractTorrentMetadataEndpoints(payload) }.getOrElse {
      throw streamError("The selected file contains invalid torrent metadata.")
    }
    val info = runCatching { TorrentInfo(payload) }.getOrElse {
      throw streamError("The selected file is not valid torrent metadata.")
    }
    if (!info.isValid) throw streamError("The selected file is not valid torrent metadata.")
    if (!info.hasV1()) throw streamError("BitTorrent v2-only torrents are not supported yet.")
    validateAndEnumerateFiles(info, cacheDir)
    val hashHex = info.infoHash().toHex().lowercase()
    val priorities = Array(info.files().numFiles()) { Priority.IGNORE }

    return monitorTorrentErrors(session) { failure ->
      session.download(info, cacheDir, null, priorities, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
      val handle = waitForHandle(session, info.infoHash(), startGeneration, failure)
      endpoints.trackers.forEach { tracker -> handle.addTracker(AnnounceEntry(tracker)) }
      endpoints.webSeeds.forEach(handle::addUrlSeed)
      if (endpoints.trackers.isNotEmpty()) handle.forceReannounce()
      if (info.isPrivate && endpoints.trackers.isEmpty()) {
        throw streamError("Private torrent metadata does not contain a supported tracker.")
      }
      val durableSource =
        buildMagnetUri(
          infoHash = hashHex,
          trackers = endpoints.trackers,
          displayName = safeDisplayName(info.name(), hashHex),
          webSeeds = endpoints.webSeeds,
        )
      if (retained == null) {
        runCatching { retainedMetadata.remember(durableSource, payload) }
          .onFailure { Log.w(TAG, "Torrent metadata could not be kept for reopening (${it::class.java.simpleName})") }
      }
      PreparedTorrent(handle, info, requestedFileIndex, durableSource, hashHex)
    }
  }

  /** Metadata kept when this magnet's .torrent was opened, used only while it still hashes to the magnet's info hash. */
  private fun retainedPayload(magnet: String): ByteArray? {
    val hash = parseMagnet(magnet)?.infoHash ?: return null
    val payload = retainedMetadata.read(magnetWithoutFileSelection(magnet)) ?: return null
    val matches = runCatching { TorrentInfo(payload).let { it.isValid && it.infoHash().toHex().equals(hash, ignoreCase = true) } }.getOrDefault(false)
    return payload.takeIf { matches }
  }

  private suspend fun <T> monitorTorrentErrors(
    session: SessionManager,
    block: suspend (AtomicReference<TorrentStreamException?>) -> T,
  ): T {
    val failure = AtomicReference<TorrentStreamException?>()
    val listener =
      object : AlertListener {
        override fun types(): IntArray =
          intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.TORRENT_ERROR.swig(),
          )

        override fun alert(alert: Alert<*>) {
          val errorCode =
            when (alert) {
              is AddTorrentAlert -> alert.error().takeIf { it.isError }
              is TorrentErrorAlert -> alert.error().takeIf { it.isError }
              else -> null
            } ?: return
          Log.w(TAG, "Native torrent operation failed (code ${errorCode.value})")
          failure.compareAndSet(null, streamError("The torrent engine couldn't add this torrent."))
        }
      }
    session.addListener(listener)
    return try {
      block(failure)
    } finally {
      session.removeListener(listener)
    }
  }

  private suspend fun waitForHandle(
    session: SessionManager,
    hash: Sha1Hash,
    startGeneration: Long,
    failure: AtomicReference<TorrentStreamException?>,
  ): TorrentHandle {
    val deadline = System.currentTimeMillis() + METADATA_TIMEOUT_MS
    while (System.currentTimeMillis() < deadline) {
      ensureCurrent(startGeneration)
      failure.get()?.let { throw it }
      session.find(hash)?.takeIf { it.isValid }?.let { return it }
      delay(100L)
    }
    throw streamError("Timed out while adding the torrent.")
  }

  private suspend fun waitForMetadata(
    handle: TorrentHandle,
    startGeneration: Long,
    failure: AtomicReference<TorrentStreamException?>,
  ): TorrentInfo {
    val deadline = System.currentTimeMillis() + METADATA_TIMEOUT_MS
    while (System.currentTimeMillis() < deadline) {
      ensureCurrent(startGeneration)
      failure.get()?.let { throw it }
      if (!handle.isValid) throw streamError("Torrent session stopped before metadata was received.")
      handle.torrentFile()?.takeIf { it.isValid }?.let { return it }
      runCatching {
        val status = handle.status()
        _state.value =
          TorrentStreamingState.Connecting(
            phase = if (status.numPeers() > 0) "Downloading torrent metadata..." else "Searching for torrent peers...",
            downloadSpeed = status.downloadPayloadRate().toLong(),
            uploadSpeed = status.uploadPayloadRate().toLong(),
            peers = status.numPeers(),
            seeds = status.numSeeds(),
          )
      }
      delay(250L)
    }
    throw streamError("Timed out while fetching torrent metadata. Check that the torrent has active peers.")
  }

  private fun validateAndEnumerateFiles(
    info: TorrentInfo,
    cacheDir: File,
  ): List<TorrentFileItem> {
    val storage = info.files()
    val count = storage.numFiles()
    if (count <= 0) throw streamError("Torrent contains no files.")
    if (count > MAX_TORRENT_FILES) throw streamError("Torrent contains too many files.")
    if (info.pieceLength() <= 0) throw streamError("Torrent metadata has an invalid piece size.")

    return buildList(count) {
      for (index in 0 until count) {
        val path = storage.filePath(index)
        validateMetadataPath(path, storage.fileAbsolutePath(index), cacheDir)
        val size = storage.fileSize(index)
        val offset = storage.fileOffset(index)
        if (size < 0L || offset < 0L || (size > 0L && offset > Long.MAX_VALUE - size)) {
          throw streamError("Torrent metadata contains an invalid file size.")
        }
        val mimeType =
          if (storage.padFileAt(index) || size <= 0L) {
            ""
          } else {
            playableMimeTypes[path.substringAfterLast('.', "").lowercase()].orEmpty()
          }
        add(
          TorrentFileItem(
            index = index,
            path = path,
            name = path.substringAfterLast('/').substringAfterLast('\\'),
            size = size,
            mimeType = mimeType,
          ),
        )
      }
    }
  }

  private fun configureStreaming(
    handle: TorrentHandle,
    info: TorrentInfo,
    selected: TorrentFileItem,
  ) {
    handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
    val storage = info.files()
    val priorities = Array(storage.numFiles()) { Priority.IGNORE }
    priorities[selected.index] = Priority.TOP_PRIORITY
    handle.prioritizeFiles(priorities)

    val pieceLength = info.pieceLength().toLong()
    val fileOffset = storage.fileOffset(selected.index)
    val firstPiece = (fileOffset / pieceLength).toInt()
    val lastPiece = ((fileOffset + selected.size - 1L) / pieceLength).toInt()
    handle.setSequentialRange(firstPiece, lastPiece)

    val headEnd = (firstPiece + 15).coerceAtMost(lastPiece)
    for (piece in firstPiece..headEnd) {
      handle.piecePriority(piece, Priority.TOP_PRIORITY)
      handle.setPieceDeadline(piece, (piece - firstPiece) * 100)
    }
    val tailStart = (lastPiece - 7).coerceAtLeast(firstPiece)
    for (piece in tailStart..lastPiece) handle.piecePriority(piece, Priority.TOP_PRIORITY)
    handle.unsetFlags(TorrentFlags.UPLOAD_MODE)
    handle.resume()
  }

  private fun startStatsMonitoring(
    startGeneration: Long,
    handle: TorrentHandle,
    result: TorrentStreamResult,
  ): Job =
    scope.launch {
      while (isActive && generation.get() == startGeneration && handle.isValid) {
        try {
          val status = handle.status()
          val downloaded = handle.fileProgress().getOrNull(result.selectedFile.index)?.coerceAtLeast(0L) ?: 0L
          val bufferProgress =
            if (result.selectedFile.size > 0L) {
              (downloaded.toDouble() / result.selectedFile.size.toDouble()).coerceIn(0.0, 1.0).toFloat()
            } else {
              0f
            }
          _state.value =
            TorrentStreamingState.Streaming(
              localUrl = result.localUrl,
              selectedFileIndex = result.selectedFile.index,
              fileName = result.selectedFile.name,
              fileSize = result.selectedFile.size,
              downloadSpeed = status.downloadPayloadRate().toLong(),
              uploadSpeed = status.uploadPayloadRate().toLong(),
              peers = status.numPeers(),
              seeds = status.numSeeds(),
              bufferProgress = bufferProgress,
              totalProgress = status.progress().coerceIn(0f, 1f),
              downloadedBytes = downloaded,
            )
        } catch (error: Exception) {
          Log.w(TAG, "Unable to read torrent status (${error::class.java.simpleName})")
        }
        delay(STATUS_INTERVAL_MS)
      }
    }

  private fun readMetadata(source: String): ByteArray {
    val uri = Uri.parse(source)
    val input =
      when (uri.scheme?.lowercase()) {
        "content" -> appContext.contentResolver.openInputStream(uri)
          ?: throw streamError("Couldn't open the selected torrent metadata.")
        "file" -> {
          val path = uri.path ?: throw streamError("Torrent metadata path is invalid.")
          FileInputStream(File(path))
        }
        "http", "https" -> return readRemoteMetadata(source)
        else -> throw streamError("Only magnet links and content, file, HTTP or HTTPS torrent metadata are supported.")
      }
    return input.use { readBounded(it) }
  }

  private fun readRemoteMetadata(source: String): ByteArray {
    val request = runCatching { Request.Builder().url(source).get().build() }.getOrElse {
      throw streamError("Torrent metadata URL is invalid.")
    }
    return try {
      httpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw streamError("Couldn't download torrent metadata (HTTP ${response.code}).")
        val body = response.body
        if (body.contentLength() > MAX_METADATA_BYTES) throw streamError("Torrent metadata is too large.")
        body.byteStream().use { readBounded(it) }
      }
    } catch (error: TorrentStreamException) {
      throw error
    } catch (error: IOException) {
      throw streamError("Couldn't download torrent metadata.", error)
    }
  }

  private fun readBounded(input: InputStream): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
      val read = input.read(buffer)
      if (read < 0) break
      total += read
      if (total > MAX_METADATA_BYTES) throw streamError("Torrent metadata is too large.")
      output.write(buffer, 0, read)
    }
    if (total == 0L) throw streamError("Torrent metadata is empty.")
    return output.toByteArray()
  }

  private fun validateMetadataPath(
    path: String,
    absolute: Boolean,
    cacheDir: File,
  ) {
    if (
      path.isBlank() || path.length > 4096 || absolute || File(path).isAbsolute ||
      path.any { it == '\u0000' || it.isISOControl() } ||
      path.replace('\\', '/').split('/').any { it.isEmpty() || it == "." || it == ".." }
    ) {
      throw streamError("Torrent metadata contains an unsafe file path.")
    }
    safeCacheFile(cacheDir, path)
  }

  private fun readStagingManifest(file: File): TorrentStagingManifest? {
    if (!file.isFile) return null
    val lines = runCatching { file.readLines() }.getOrNull() ?: return null
    val index = lines.getOrNull(1)?.toIntOrNull() ?: return null
    val length = lines.getOrNull(2)?.toLongOrNull() ?: return null
    return TorrentStagingManifest(
      infoHash = lines.getOrNull(0).orEmpty(),
      fileIndex = index,
      totalLength = length,
      mimeType = lines.getOrNull(3)?.takeIf { it.isNotBlank() },
    )
  }

  private fun writeStagingManifest(
    dir: File,
    manifest: TorrentStagingManifest,
  ) {
    dir.mkdirs()
    val text =
      listOf(
        manifest.infoHash,
        manifest.fileIndex.toString(),
        manifest.totalLength.toString(),
        manifest.mimeType.orEmpty().replace('\n', ' '),
      ).joinToString("\n")
    File(dir, STAGING_MANIFEST_NAME).writeText(text)
  }

  /**
   * Prepares the private, identity-keyed staging folder for one torrent file. Verified pieces already saved from
   * an earlier attempt are copied into the fresh cache file so libtorrent's recheck keeps them and only fetches
   * the missing or mismatched pieces.
   */
  private fun prepareTorrentStaging(
    prepared: PreparedSession,
    selected: TorrentFileItem,
    offset: Long,
    pieceLength: Long,
    firstPiece: Int,
    lastPiece: Int,
    cacheFile: File,
  ): File {
    val root = File(appContext.filesDir, PRIVATE_STAGING_DIR)
    val key = TorrentStagingKey(prepared.infoHash.lowercase(Locale.US), selected.index)
    val dir = File(root, key.directoryName)
    val dataFile = File(dir, STAGING_DATA_NAME)
    val manifest =
      TorrentStagingManifest(
        key.infoHash,
        key.fileIndex,
        selected.size,
        selected.mimeType.takeIf { it.isNotBlank() },
      )
    if (readStagingManifest(File(dir, STAGING_MANIFEST_NAME)) != manifest) {
      TorrentStagingPolicy.discardStaging(root, key)
      writeStagingManifest(dir, manifest)
      return dataFile
    }
    if (!dataFile.isFile || dataFile.length() <= 0L || pieceLength <= 0L) return dataFile

    val info = prepared.info
    val fileEnd = offset + selected.size
    val verified = mutableListOf<Pair<Long, ByteArray>>()
    var mismatch = false
    RandomAccessFile(dataFile, "r").use { input ->
      for (piece in firstPiece..lastPiece) {
        val pieceStart = piece * pieceLength
        val pieceSize = info.pieceSize(piece)
        if (pieceSize <= 0 || pieceStart < offset || pieceStart + pieceSize > fileEnd) continue
        val localOffset = pieceStart - offset
        if (localOffset + pieceSize > dataFile.length()) continue
        val spec = TorrentPieceSpec(piece, localOffset, pieceSize, info.hashForPiece(piece).toHex())
        val slice = ByteArray(pieceSize)
        input.seek(localOffset)
        input.readFully(slice)
        when (TorrentStagingPolicy.verifyPiece(slice, slice.size, spec)) {
          PieceStatus.VERIFIED -> verified += pieceStart to slice
          PieceStatus.MISMATCH -> {
            mismatch = true
            break
          }
          PieceStatus.MISSING -> Unit
        }
      }
    }
    if (mismatch) {
      TorrentStagingPolicy.discardStaging(root, key)
      writeStagingManifest(dir, manifest)
      return dataFile
    }
    if (verified.isEmpty()) return dataFile

    val parent = cacheFile.parentFile
    if (parent != null && !parent.exists() && !parent.mkdirs()) {
      throw streamError("Couldn't prepare the torrent cache.")
    }
    RandomAccessFile(cacheFile, "rw").use { output ->
      output.setLength(selected.size)
      verified.forEach { (globalOffset, slice) ->
        output.seek(globalOffset)
        output.write(slice)
      }
    }
    val handle = prepared.handle
    handle.forceRecheck()
    val deadline = SystemClock.elapsedRealtime() + STAGING_RECHECK_TIMEOUT_MS
    while (handle.isValid && SystemClock.elapsedRealtime() < deadline) {
      val state = handle.status().state()
      if (state != TorrentStatus.State.CHECKING_FILES && state != TorrentStatus.State.CHECKING_RESUME_DATA) break
      Thread.sleep(50)
    }
    return dataFile
  }

  /** Persists partial cache bytes into private staging so a later attempt can recheck and resume them. */
  private fun savePartialStaging(
    cacheFile: File,
    stagedData: File,
  ) {
    if (!cacheFile.isFile || cacheFile.length() <= 0L) return
    val parent = stagedData.parentFile ?: return
    if (!parent.isDirectory && !parent.mkdirs()) return
    val temp = File(parent, "$STAGING_DATA_NAME.partial")
    cacheFile.inputStream().use { input ->
      FileOutputStream(temp).use { output ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
          val read = input.read(buffer)
          if (read < 0) break
          output.write(buffer, 0, read)
        }
      }
    }
    if (!temp.renameTo(stagedData)) temp.delete()
  }

  private fun safeCacheFile(
    cacheDir: File,
    path: String,
  ): File {
    val root = cacheDir.canonicalFile
    val candidate = File(root, path).canonicalFile
    val prefix = root.path + File.separator
    if (!candidate.path.startsWith(prefix)) throw streamError("Torrent metadata contains an unsafe file path.")
    return candidate
  }

  private fun cleanupActive() {
    val stream = active ?: return
    active = null
    stream.statsJob.cancel()
    stream.proxy.close()
    cleanup(stream.session, stream.handle, stream.cacheDir)
  }

  private fun cleanupPrepared() {
    val preparation = prepared ?: return
    prepared = null
    cleanupPreparedSession(preparation)
  }

  private fun cleanupPreparedSession(preparation: PreparedSession) {
    cleanup(preparation.session, preparation.handle, preparation.cacheDir)
  }

  private fun cleanup(
    session: SessionManager,
    handle: TorrentHandle?,
    cacheDir: File,
  ) {
    if (handle?.isValid == true) {
      runCatching { session.remove(handle, SessionHandle.DELETE_FILES) }
    }
    runCatching { session.stop() }
    if (cacheDir.exists() && !cacheDir.deleteRecursively()) {
      Log.w(TAG, "Torrent cache cleanup did not remove every file")
    }
    cacheDir.parentFile?.takeIf { it.isDirectory && it.list().isNullOrEmpty() }?.delete()
  }

  private fun cleanupAfterPreparationFailure(
    session: SessionManager?,
    handle: TorrentHandle?,
    cacheDir: File,
  ) {
    if (session != null) {
      cleanup(session, handle, cacheDir)
      return
    }
    if (cacheDir.exists() && !cacheDir.deleteRecursively()) {
      Log.w(TAG, "Torrent cache cleanup did not remove every file")
    }
  }

  private fun ensureCurrent(expected: Long) {
    if (closed || generation.get() != expected) throw CancellationException("Torrent stream request superseded")
  }

  private fun TorrentStreamResult.toStreamingState() =
    TorrentStreamingState.Streaming(
      localUrl = localUrl,
      selectedFileIndex = selectedFile.index,
      fileName = selectedFile.name,
      fileSize = selectedFile.size,
      downloadSpeed = 0L,
      uploadSpeed = 0L,
      peers = 0,
      seeds = 0,
      bufferProgress = 0f,
      totalProgress = 0f,
      downloadedBytes = 0L,
    )

  private fun safeDisplayName(
    value: String?,
    fallback: String,
  ): String =
    value
      ?.trim()
      ?.filterNot { it.isISOControl() }
      ?.take(240)
      ?.takeIf(String::isNotBlank)
      ?: fallback

  private fun isMetadataUri(source: String): Boolean =
    Uri.parse(source).scheme?.lowercase() in setOf("content", "file", "http", "https")

  private fun streamError(
    message: String,
    cause: Throwable? = null,
  ) = TorrentStreamException(message, cause)
}
