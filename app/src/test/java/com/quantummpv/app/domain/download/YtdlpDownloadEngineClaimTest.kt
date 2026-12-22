package com.quantummpv.app.domain.download

import com.quantummpv.app.database.dao.YtdlpDownloadJobDao
import com.quantummpv.app.database.entities.YtdlpDownloadJobEntity
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The queue is written asynchronously, so a claim can run before the row it depends on exists.
 * These tests delay every DAO write and race claims against cancel, retry and timeout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class YtdlpDownloadEngineClaimTest {
  private class SlowDao(
    var writeDelayMs: Long = 150,
  ) : YtdlpDownloadJobDao {
    val rows = ConcurrentHashMap<Int, YtdlpDownloadJobEntity>()
    var onClaim: (Int) -> Unit = {}

    override suspend fun getAll() = rows.values.sortedBy { it.id }

    /** Writes that started; with [inFlight] it lets a test tell "still writing" from "all writes landed". */
    val started = java.util.concurrent.atomic.AtomicInteger()
    val inFlight = java.util.concurrent.atomic.AtomicInteger()

    private suspend fun slowWrite(block: () -> Unit) {
      started.incrementAndGet()
      inFlight.incrementAndGet()
      try {
        delay(writeDelayMs)
        block()
      } finally {
        inFlight.decrementAndGet()
      }
    }

    override suspend fun upsert(job: YtdlpDownloadJobEntity) = slowWrite { rows[job.id] = job }

    override suspend fun update(job: YtdlpDownloadJobEntity) = upsert(job)

    override suspend fun delete(id: Int) = slowWrite { rows.remove(id) }

    override suspend fun claimQueued(
      id: Int,
      updatedAt: Long,
    ): Int {
      onClaim(id)
      val row = rows[id] ?: return 0
      if (row.state != "QUEUED") return 0
      rows[id] = row.copy(state = "RUNNING")
      return 1
    }

    override suspend fun requeueInterrupted(updatedAt: Long): Int = 0
  }

  private lateinit var dir: File
  private val dao = SlowDao()

  @Before
  fun setUp() {
    dir = File(RuntimeEnvironment.getApplication().cacheDir, "ytdlp-claim-test").also { it.mkdirs() }
  }

  @After
  fun tearDown() {
    dir.deleteRecursively()
  }

  private fun newEngine() = YtdlpDownloadEngine(RuntimeEnvironment.getApplication(), mockk(relaxed = true), dao)

  /** Drains the queue, recording each state callback and stopping when the first job would start running. */
  private fun drain(engine: YtdlpDownloadEngine): List<YtdlpDownloadEngine.Job> {
    val seen = mutableListOf<YtdlpDownloadEngine.Job>()
    runBlocking {
      withTimeout(10_000) {
        try {
          engine.drainQueue { job ->
            seen += job
            if (job.state == YtdlpDownloadEngine.JobState.RUNNING) throw CancellationException("stop before spawning yt-dlp")
          }
        } catch (_: CancellationException) {
          // expected: the callback stops the drain once the job is running
        }
      }
    }
    return seen
  }

  /** Waits until the delayed DAO writes have landed: no write running or starting for two write delays. */
  private fun settle() {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
    var quietSince = System.nanoTime()
    var seen = dao.started.get()
    while (System.nanoTime() - quietSince < TimeUnit.MILLISECONDS.toNanos(dao.writeDelayMs * 2)) {
      check(System.nanoTime() < deadline) { "DAO writes never settled" }
      Thread.sleep(10)
      if (dao.inFlight.get() > 0 || dao.started.get() != seen) {
        seen = dao.started.get()
        quietSince = System.nanoTime()
      }
    }
  }

  @Test
  fun enqueuedJobIsClaimedEvenWhenItsRowIsStillBeingWritten() {
    val engine = newEngine()
    val id = engine.enqueue("https://example.test/v", "Video", dir)

    val seen = drain(engine)

    assertEquals(YtdlpDownloadEngine.JobState.RUNNING, seen.single().state)
    assertEquals("RUNNING", dao.rows.getValue(id).state)
  }

  @Test
  fun retriedJobIsClaimedAfterItsQueuedWriteLands() {
    val engine = newEngine()
    val id = engine.enqueue("https://example.test/v", "Video", dir)
    engine.cancel(id)
    settle()
    assertEquals("CANCELLED", dao.rows.getValue(id).state)

    engine.retry(id)
    val seen = drain(engine)

    assertEquals(YtdlpDownloadEngine.JobState.RUNNING, seen.single().state)
    assertEquals("RUNNING", dao.rows.getValue(id).state)
  }

  @Test
  fun cancelRacingTheEnqueueWriteNeverStartsTheJob() {
    val engine = newEngine()
    val id = engine.enqueue("https://example.test/v", "Video", dir)
    engine.cancel(id)

    val seen = drain(engine)
    settle()

    assertTrue(seen.none { it.state == YtdlpDownloadEngine.JobState.RUNNING })
    assertEquals(YtdlpDownloadEngine.JobState.CANCELLED, engine.jobs.value.single().state)
    assertEquals("CANCELLED", dao.rows.getValue(id).state)
  }

  @Test
  fun cancelDuringTheClaimStopsTheJobBeforeItStarts() {
    val engine = newEngine()
    val id = engine.enqueue("https://example.test/v", "Video", dir)
    dao.onClaim = { engine.cancel(id) }

    val seen = drain(engine)
    settle()

    assertFalse(seen.any { it.state == YtdlpDownloadEngine.JobState.RUNNING })
    assertEquals(YtdlpDownloadEngine.JobState.CANCELLED, engine.jobs.value.single().state)
    assertEquals("CANCELLED", dao.rows.getValue(id).state)
  }

  @Test
  fun serviceTimeoutDuringTheClaimFailsTheJobRecoverablyInsteadOfStartingIt() {
    val engine = newEngine()
    val id = engine.enqueue("https://example.test/v", "Video", dir)
    dao.onClaim = { engine.onTimeout() }

    val seen = drain(engine)
    settle()

    assertFalse(seen.any { it.state == YtdlpDownloadEngine.JobState.RUNNING })
    val job = engine.jobs.value.single()
    assertEquals(YtdlpDownloadEngine.JobState.FAILED, job.state)
    assertEquals("Download timed out", job.error)
    assertEquals("FAILED", dao.rows.getValue(id).state)

    engine.retry(id)
    assertEquals(YtdlpDownloadEngine.JobState.QUEUED, engine.jobs.value.single().state)
  }

  @Test
  fun removedJobIsNotResurrectedWhenItsClaimFindsNoRow() {
    val engine = newEngine()
    val id = engine.enqueue("https://example.test/v", "Video", dir)
    dao.onClaim = { engine.remove(id, deleteFiles = false) }

    drain(engine)
    settle()

    assertTrue(engine.jobs.value.none { it.id == id })
    assertFalse(dao.rows.containsKey(id))
  }

  private fun commandPreferences(): com.quantummpv.app.preferences.YtdlPreferences {
    fun text() = mockk<com.quantummpv.app.preferences.preference.Preference<String>> { io.mockk.every { get() } returns "" }
    return mockk(relaxed = true) {
      io.mockk.every { customUserAgent } returns text()
      io.mockk.every { referer } returns text()
      io.mockk.every { proxy } returns text()
      io.mockk.every { extractorArgs } returns text()
      io.mockk.every { cookiesFile } returns text()
      io.mockk.every { geoBypass } returns
        mockk<com.quantummpv.app.preferences.preference.Preference<Boolean>> { io.mockk.every { get() } returns false }
    }
  }

  /** A yt-dlp stand-in that only exits when the test says so, like a real process that was just signalled. */
  private class FakeProcess : Process() {
    private val exited = CountDownLatch(1)
    private val pipeIn = PipedInputStream()
    private val pipeOut = PipedOutputStream(pipeIn)

    @Volatile var code = 0

    @Volatile var destroyed = false

    fun exit(exitCode: Int) {
      code = exitCode
      runCatching { pipeOut.close() }
      exited.countDown()
    }

    override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()

    override fun getInputStream(): InputStream = pipeIn

    override fun getErrorStream(): InputStream = InputStream.nullInputStream()

    override fun waitFor(): Int {
      exited.await()
      return code
    }

    override fun exitValue(): Int = if (exited.count == 0L) code else throw IllegalThreadStateException()

    override fun destroy() {
      destroyed = true
    }
  }

  @Test
  fun lateExitOfATimedOutRunCannotOverwriteAnImmediateRetry() {
    val processes = java.util.concurrent.CopyOnWriteArrayList<FakeProcess>()
    val started = java.util.concurrent.Semaphore(0)
    val engine =
      YtdlpDownloadEngine(
        RuntimeEnvironment.getApplication(),
        commandPreferences(),
        dao,
        runtimeInstalled = { true },
        processStarter = { FakeProcess().also { processes += it; started.release() } },
      )
    val id = engine.enqueue("https://example.test/v", "Video", dir)
    var failure: Throwable? = null
    val drain = CoroutineScope(Dispatchers.IO).launch { runCatching { engine.drainQueue {} }.onFailure { failure = it } }

    val firstStarted = started.tryAcquire(5, TimeUnit.SECONDS)
    assertTrue("drain failed: $failure jobs=${engine.jobs.value} active=${drain.isActive}", firstStarted)
    engine.onTimeout()
    assertEquals(YtdlpDownloadEngine.JobState.FAILED, engine.jobs.value.single().state)
    engine.retry(id)
    assertEquals(YtdlpDownloadEngine.JobState.QUEUED, engine.jobs.value.single().state)

    // The signalled process finally exits; its result belongs to the old attempt.
    // `started` is released before the engine registers the process, so wait for the worker to destroy it.
    val destroyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!processes[0].destroyed && System.nanoTime() < destroyDeadline) Thread.sleep(10)
    assertTrue(processes[0].destroyed)
    processes[0].exit(137)

    assertTrue("the retried job must start a second run", started.tryAcquire(5, TimeUnit.SECONDS))
    assertEquals(YtdlpDownloadEngine.JobState.RUNNING, engine.jobs.value.single().state)
    assertEquals(null, engine.jobs.value.single().error)

    processes[1].exit(0)
    runBlocking { withTimeout(5_000) { drain.join() } }
    assertEquals(YtdlpDownloadEngine.JobState.SUCCESS, engine.jobs.value.single().state)
  }

  @Test
  fun timeoutThatCancelsTheDrainDuringTheClaimDoesNotPoisonTheRetry() {
    val engine = newEngine()
    val id = engine.enqueue("https://example.test/v", "Video", dir)
    dao.onClaim = {
      engine.onTimeout()
      throw CancellationException("service stopped")
    }
    drain(engine)
    settle()
    assertEquals(YtdlpDownloadEngine.JobState.FAILED, engine.jobs.value.single().state)

    dao.onClaim = {}
    engine.retry(id)
    val seen = drain(engine)

    assertEquals(
      "a stale timeout flag must not fail the retried job before it starts",
      YtdlpDownloadEngine.JobState.RUNNING,
      seen.single().state,
    )
  }

  @Test
  fun recordedTimeoutIsReportedAsTimeoutEvenWhenTheClaimFindsNoRow() {
    val engine = newEngine()
    val id = engine.enqueue("https://example.test/v", "Video", dir)
    dao.onClaim = {
      engine.onTimeout()
      dao.rows.remove(id)
    }

    drain(engine)

    val job = engine.jobs.value.single()
    assertEquals(YtdlpDownloadEngine.JobState.FAILED, job.state)
    assertEquals("Download timed out", job.error)
  }
}
