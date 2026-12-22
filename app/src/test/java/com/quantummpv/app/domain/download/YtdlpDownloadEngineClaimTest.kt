package com.quantummpv.app.domain.download

import com.quantummpv.app.database.dao.YtdlpDownloadJobDao
import com.quantummpv.app.database.entities.YtdlpDownloadJobEntity
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
import java.util.concurrent.ConcurrentHashMap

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

    override suspend fun upsert(job: YtdlpDownloadJobEntity) {
      delay(writeDelayMs)
      rows[job.id] = job
    }

    override suspend fun update(job: YtdlpDownloadJobEntity) = upsert(job)

    override suspend fun delete(id: Int) {
      delay(writeDelayMs)
      rows.remove(id)
    }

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

  /** Waits out the artificially delayed DAO writes. */
  private fun settle() {
    Thread.sleep(dao.writeDelayMs * 4)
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
}
