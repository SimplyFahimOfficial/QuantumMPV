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
import android.util.Log
import com.quantummpv.app.database.dao.YtdlpDownloadJobDao
import com.quantummpv.app.database.entities.YtdlpDownloadJobEntity
import com.quantummpv.app.network.AndroidCookieJar
import com.quantummpv.app.preferences.YtdlPreferences
import com.quantummpv.app.ui.player.ytdlp.YtdlpManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloads HLS / extractor-backed links (YouTube, m3u8, ...) with the bundled yt-dlp
 * runtime, which handles playlist resolution, segment downloading and AES-128 decryption.
 * Jobs run one at a time inside [YtdlpDownloadService] so they survive backgrounding.
 */
class YtdlpDownloadEngine(
  private val context: Context,
  private val preferences: YtdlPreferences,
  private val jobDao: YtdlpDownloadJobDao,
  // Seams so the claim/timeout/retry races can be driven without the bundled Python runtime.
  private val runtimeInstalled: suspend () -> Boolean = { YtdlpManager.ensureRuntimeInstalled(context) },
  private val processStarter: ((List<String>) -> Process)? = null,
) {
  enum class JobState { QUEUED, RUNNING, SUCCESS, FAILED, CANCELLED }

  data class Job(
    val id: Int,
    val url: String,
    val title: String,
    val directory: String,
    val formatSelector: String = "bestvideo*+bestaudio/best",
    val state: JobState = JobState.QUEUED,
    val progressPercent: Float = 0f,
    val detail: String = "",
    val error: String? = null,
    val outputFile: String? = null,
  ) {
    val isActive: Boolean get() = state == JobState.QUEUED || state == JobState.RUNNING
  }

  private val nextId = AtomicInteger(1)
  private val _jobs = MutableStateFlow<List<Job>>(emptyList())
  val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()
  private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

  // Strict FIFO: a plain launch per write can interleave at DAO suspension points, so a claim could
  // run before the enqueue/retry/cancel write it depends on.
  private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
  private val ready = CompletableDeferred<Unit>()
  private val deleteAfterExit: MutableSet<Int> = java.util.Collections.synchronizedSet(mutableSetOf())

  init {
    persistenceScope.launch {
      for (write in writes) {
        try {
          write()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Failed to persist yt-dlp download state", e)
        }
      }
    }
    writes.trySend {
      runCatching {
        jobDao.requeueInterrupted()
        val restored = jobDao.getAll().map(::fromEntity)
        val current = _jobs.value
        _jobs.value = (restored + current).distinctBy { it.id }
        _jobs.value.maxOfOrNull { it.id }?.let { nextId.set(it + 1) }
      }.onFailure { error -> Log.e(TAG, "Failed to restore yt-dlp download queue", error) }
      ready.complete(Unit)
    }
  }

  private fun persist(id: Int) {
    currentJob(id)?.let { job -> writes.trySend { jobDao.upsert(toEntity(job)) } }
  }

  /** Suspends until every write queued so far has reached the DAO. */
  private suspend fun flushWrites() {
    val done = CompletableDeferred<Unit>()
    writes.send { done.complete(Unit) }
    done.await()
  }

  @Volatile
  private var activeProcess: Process? = null

  @Volatile
  private var activeJobId: Int = -1

  @Volatile
  private var cancelRequested = false

  @Volatile
  private var timedOutJobId: Int = -1

  private val attemptSeq = AtomicLong()

  @Volatile
  private var activeAttempt = 0L
  private val jobAttempts = java.util.concurrent.ConcurrentHashMap<Int, Long>()

  fun enqueue(
    url: String,
    title: String,
    directory: File,
    formatSelector: String = "bestvideo*+bestaudio/best",
  ): Int {
    val id = nextId.getAndIncrement()
    if (!directory.exists()) directory.mkdirs()
    val job = Job(
      id = id,
      url = url,
      title = title,
      directory = directory.absolutePath,
      formatSelector = formatSelector,
    )
    _jobs.update { current -> current + job }
    writes.trySend { jobDao.upsert(toEntity(job)) }
    YtdlpDownloadService.start(context)
    return id
  }

  /** Foreground-service timeout: cancel only the active job and leave it recoverable via retry. */
  fun onTimeout() {
    val id = activeJobId
    if (id < 0) return
    timedOutJobId = id
    activeProcess?.destroyForcibly()
    updateJob(id) { job ->
      if (job.state == JobState.RUNNING) job.copy(state = JobState.FAILED, error = "Download timed out") else job
    }
  }

  fun cancel(id: Int) {
    _jobs.update { current ->
      current.map { job ->
        if (job.id == id && job.state == JobState.QUEUED) job.copy(state = JobState.CANCELLED) else job
      }
    }
    persist(id)
    if (activeJobId == id) {
      cancelRequested = true
      activeProcess?.destroyForcibly()
    }
  }

  fun retry(id: Int) {
    _jobs.update { current ->
      current.map { job ->
        if (job.id == id && (job.state == JobState.FAILED || job.state == JobState.CANCELLED)) {
          job.copy(state = JobState.QUEUED, progressPercent = 0f, error = null, detail = "")
        } else {
          job
        }
      }
    }
    persist(id)
    YtdlpDownloadService.start(context)
  }

  fun remove(id: Int, deleteFiles: Boolean = true) {
    val job = _jobs.value.firstOrNull { it.id == id } ?: return
    if (job.state == JobState.RUNNING) {
      if (deleteFiles) deleteAfterExit.add(id)
      cancel(id)
    } else if (deleteFiles) {
      cleanupFiles(job)
    }
    _jobs.update { current -> current.filterNot { it.id == id } }
    writes.trySend { jobDao.delete(id) }
  }

  fun hasQueuedWork(): Boolean = _jobs.value.any { it.state == JobState.QUEUED }

  /** Runs queued jobs sequentially until the queue drains. Called from the service. */
  suspend fun drainQueue(onJobUpdate: (Job) -> Unit) {
    ready.await()
    while (true) {
      val id = _jobs.value.firstOrNull { it.state == JobState.QUEUED }?.id ?: return
      // Publish ownership before the first suspension so cancel() and onTimeout() can reach this job.
      val attempt = attemptSeq.incrementAndGet()
      cancelRequested = false
      activeAttempt = attempt
      activeJobId = id
      jobAttempts[id] = attempt
      var stop = false
      try {
        // Claim in memory first: a cancel that already landed wins over a stale DAO row.
        if (!claimInMemory(id)) continue
        val claimed =
          try {
            flushWrites()
            jobDao.claimQueued(id)
          } catch (e: CancellationException) {
            updateJob(id) { if (it.state == JobState.RUNNING) it.copy(state = JobState.QUEUED) else it }
            throw e
          }
        when {
          timedOutJobId == id -> {
            updateJob(id) { it.copy(state = JobState.FAILED, error = "Download timed out", detail = "") }
            currentJob(id)?.let(onJobUpdate)
            stop = true
          }
          claimed == 0 -> {
            // Writes are flushed, so the row is truly gone or no longer queued, not merely unwritten.
            if (currentJob(id) != null) {
              updateJob(id) { it.copy(state = JobState.CANCELLED, detail = "") }
              currentJob(id)?.let(onJobUpdate)
            }
          }
          cancelRequested -> {
            updateJob(id) { it.copy(state = JobState.CANCELLED, detail = "") }
            currentJob(id)?.let(onJobUpdate)
          }
          else -> {
            currentJob(id)?.let(onJobUpdate)
            runJob(id, attempt, onJobUpdate)
          }
        }
      } finally {
        // Runs on every exit, including a cancelled drain, so a stale timeout or active id cannot leak into a retry.
        if (activeAttempt == attempt) {
          activeProcess = null
          activeJobId = -1
          cancelRequested = false
          if (timedOutJobId == id) timedOutJobId = -1
        }
        jobAttempts.remove(id, attempt)
      }
      if (stop) return
    }
  }

  private fun claimInMemory(id: Int): Boolean {
    while (true) {
      val current = _jobs.value
      if (current.none { it.id == id && it.state == JobState.QUEUED }) return false
      val next = current.map { if (it.id == id) it.copy(state = JobState.RUNNING) else it }
      if (_jobs.compareAndSet(current, next)) return true
    }
  }

  private suspend fun runJob(
    id: Int,
    attempt: Long,
    onJobUpdate: (Job) -> Unit,
  ) {
    val job = currentJob(id) ?: return

    val ready = runtimeInstalled()
    if (!ready) {
      finishRunning(id, attempt) { it.copy(state = JobState.FAILED, error = "yt-dlp runtime is not installed") }
      currentJob(id)?.let(onJobUpdate)
      if (deleteAfterExit.remove(id)) cleanupFiles(currentJob(id) ?: job)
      return
    }

    // Legacy title-only temporary files are intentionally not reused here: they cannot be
    // associated safely with this job. Current and restored jobs always keep their persistent
    // job-specific identity, so yt-dlp can resume only files that belong unambiguously to them.
    val outputTemplate = outputTemplate(job)

    val command = buildCommand(job.url, outputTemplate, job.formatSelector)

    val result =
      withContext(Dispatchers.IO) {
        runCatching {
          val process = processStarter?.invoke(command) ?: startProcess(command)
          if (activeAttempt == attempt) activeProcess = process
          if (timedOutJobId == id || cancelRequested) process.destroyForcibly()
          var destination: String? = null
          BufferedReader(InputStreamReader(process.inputStream)).useLines { lines ->
            lines.forEach { line ->
              parseDestination(line)?.let { destination = it }
              val progress = parseProgressLine(line)
              if (progress != null) {
                finishRunning(id, attempt) { it.copy(progressPercent = progress.first, detail = progress.second) }
                currentJob(id)?.let(onJobUpdate)
              }
            }
          }
          val exitCode = runInterruptible { process.waitFor() }
          Pair(exitCode, destination)
        }
      }

    if (deleteAfterExit.remove(id)) {
      cleanupFiles(job)
    }

    val timedOut = timedOutJobId == id && activeAttempt == attempt
    result
      .onSuccess { (exitCode, destination) ->
        when {
          timedOut ->
            finishRunning(id, attempt) {
              it.copy(state = JobState.FAILED, error = "Download timed out", detail = "")
            }
          cancelRequested -> finishRunning(id, attempt) { it.copy(state = JobState.CANCELLED, detail = "") }
          exitCode == 0 -> {
            val resolved = destination ?: findNewestOutput(job)
            finishRunning(id, attempt) {
              it.copy(state = JobState.SUCCESS, progressPercent = 100f, detail = "", outputFile = resolved)
            }
          }
          else ->
            finishRunning(id, attempt) {
              it.copy(state = JobState.FAILED, error = "yt-dlp exited with code $exitCode")
            }
        }
      }.onFailure { error ->
        if (error is CancellationException) throw error
        Log.e(TAG, "yt-dlp download failed", error)
        val message = if (timedOut) "Download timed out" else error.message ?: "Unknown error"
        finishRunning(id, attempt) { it.copy(state = JobState.FAILED, error = message) }
      }
    currentJob(id)?.let(onJobUpdate)
    if (deleteAfterExit.remove(id)) cleanupFiles(currentJob(id) ?: job)
  }

  private fun buildCommand(
    url: String,
    outputTemplate: String,
    formatSelector: String,
  ): List<String> =
    buildList {
      add(YtdlpManager.getExecutablePath(context))
      add(File(YtdlpManager.getYtdlDir(context), "yt-dlp").absolutePath)
      add("--ignore-config")
      add("--no-playlist")
      add("--newline")
      add("--no-warnings")
      add("--no-overwrites")
      add("-f")
      add(formatSelector)
      add("--retries")
      add("5")
      add("--fragment-retries")
      add("5")
      add("--concurrent-fragments")
      add("4")
      add("-o")
      add(outputTemplate)

      preferences.customUserAgent.get().takeIf(String::isNotBlank)?.let { userAgent ->
        add("--user-agent")
        add(userAgent)
      }
      preferences.referer.get().takeIf(String::isNotBlank)?.let { referer ->
        add("--referer")
        add(referer)
      }
      preferences.proxy.get().takeIf(String::isNotBlank)?.let { proxy ->
        add("--proxy")
        add(proxy)
      }
      preferences.extractorArgs.get().takeIf(String::isNotBlank)?.let { extractorArgs ->
        add("--extractor-args")
        add(extractorArgs)
      }
      if (preferences.geoBypass.get()) add("--geo-bypass")

      val cookiesFile =
        preferences.cookiesFile.get().takeIf(String::isNotBlank)
          ?.let(::File)
          ?.takeIf(File::isFile)
          ?: com.quantummpv.app.ui.player.ytdlp.YtdlpCookies.imported(context)
          ?: AndroidCookieJar.playbackCookieFile(context).takeIf(File::isFile)
      cookiesFile?.let { file ->
        add("--cookies")
        add(file.absolutePath)
      }

      File(context.applicationInfo.nativeLibraryDir, "libqjs.so")
        .takeIf(File::isFile)
        ?.let { quickJs ->
          add("--js-runtimes")
          add("quickjs:${quickJs.absolutePath}")
        }
      add("--")
      add(url)
    }

  private fun startProcess(command: List<String>): Process {
    val processBuilder =
      ProcessBuilder(command)
        .directory(YtdlpManager.getYtdlDir(context))
        .redirectErrorStream(true)
    val env = processBuilder.environment()
    val ytdlDir = YtdlpManager.getYtdlDir(context).absolutePath
    val nativeLibDir = context.applicationInfo.nativeLibraryDir
    env.remove("YTDL_SCRIPT")
    env["YTDL_PYTHON"] = File(nativeLibDir, "libpython.so").absolutePath
    env["PYTHONHOME"] = ytdlDir
    env["PYTHONPATH"] = "$ytdlDir/python313.zip"
    env["SSL_CERT_FILE"] = File(context.filesDir, "cacert.pem").absolutePath
    env["LD_LIBRARY_PATH"] = nativeLibDir
    return processBuilder.start()
  }

  private fun findNewestOutput(job: Job): String? {
    if (job.outputFile != null) {
      val persisted = File(job.outputFile)
      if (persisted.exists() && persisted.parentFile?.canonicalPath == File(job.directory).canonicalPath && isJobFile(job, persisted.name)) {
        return persisted.absolutePath
      }
    }

    return findNewestOutput(job, File(job.directory).listFiles()?.toList().orEmpty())?.absolutePath
  }

  private fun cleanupFiles(job: Job) {
    filesToCleanup(job, File(job.directory).listFiles()?.toList().orEmpty()).forEach(File::delete)
  }

  /**
   * Applies a result of the run that is still owning the job. A timeout, cancel or retry that already
   * moved the job on must not be overwritten by the late exit of the process that was stopped.
   */
  private fun finishRunning(
    id: Int,
    attempt: Long,
    transform: (Job) -> Job,
  ) = updateJob(id) { if (it.state == JobState.RUNNING && jobAttempts[id] == attempt) transform(it) else it }

  private fun currentJob(id: Int): Job? = _jobs.value.firstOrNull { it.id == id }

  private fun updateJob(
    id: Int,
    transform: (Job) -> Job,
  ) {
    _jobs.update { current -> current.map { if (it.id == id) transform(it) else it } }
    persist(id)
  }

  private fun toEntity(job: Job): YtdlpDownloadJobEntity =
    YtdlpDownloadJobEntity(
      id = job.id,
      url = job.url,
      title = job.title,
      directory = job.directory,
      formatSelector = job.formatSelector,
      state = job.state.name,
      progressPercent = job.progressPercent,
      detail = job.detail,
      error = job.error,
      outputFile = job.outputFile,
    )

  private fun fromEntity(entity: YtdlpDownloadJobEntity): Job =
    Job(
      id = entity.id,
      url = entity.url,
      title = entity.title,
      directory = entity.directory,
      formatSelector = entity.formatSelector,
      state = runCatching { JobState.valueOf(entity.state) }.getOrDefault(JobState.FAILED),
      progressPercent = entity.progressPercent,
      detail = entity.detail,
      error = entity.error,
      outputFile = entity.outputFile,
    )

  companion object {
    private const val TAG = "YtdlpDownloadEngine"

    // Example: "[download]  42.3% of ~ 123.45MiB at 2.34MiB/s ETA 01:23"
    private val PROGRESS_REGEX = Regex("""\[download]\s+([0-9.]+)%(.*)""")
    private val DESTINATION_REGEX = Regex("""\[download] Destination: (.+)""")
    private val ALREADY_DOWNLOADED_REGEX = Regex("""\[download] (.+) has already been downloaded""")

    /** Stable prefix shared by every output and temporary file owned by [job]. */
    fun jobFilePrefix(job: Job): String {
      val sanitizedTitle = DownloadLocations.sanitizeName(job.title).takeIf { it.isNotBlank() } ?: "download"
      return "$sanitizedTitle-${job.id}-"
    }

    fun outputTemplate(job: Job): String =
      "${job.directory}/${jobFilePrefix(job)}%(extractor)s-%(id)s.%(ext)s"

    fun isJobFile(job: Job, fileName: String): Boolean = fileName.startsWith(jobFilePrefix(job))

    fun findNewestOutput(job: Job, files: List<File>): File? =
      files
        .filter { file ->
          file.isFile &&
            !file.name.endsWith(".part") &&
            !file.name.endsWith(".ytdl") &&
            isJobFile(job, file.name)
        }
        .maxByOrNull { it.lastModified() }

    fun filesToCleanup(job: Job, files: List<File>): List<File> =
      files.filter { it.isFile && isJobFile(job, it.name) }

    fun parseProgressLine(line: String): Pair<Float, String>? {
      val match = PROGRESS_REGEX.find(line.trim()) ?: return null
      val percent = match.groupValues[1].toFloatOrNull() ?: return null
      return percent.coerceIn(0f, 100f) to match.groupValues[2].trim()
    }

    fun parseDestination(line: String): String? =
      DESTINATION_REGEX.find(line.trim())?.groupValues?.get(1)?.trim()
        ?: ALREADY_DOWNLOADED_REGEX.find(line.trim())?.groupValues?.get(1)?.trim()
  }
}
