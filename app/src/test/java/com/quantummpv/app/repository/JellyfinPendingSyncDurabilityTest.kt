package com.quantummpv.app.repository

import android.content.Context
import androidx.room.Room
import com.quantummpv.app.data.jellyfin.JellyfinClient
import com.quantummpv.app.data.network.credentials.NetworkCredentialCipher
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.database.entities.JellyfinServerEntity
import com.quantummpv.app.di.DATABASE_MIGRATIONS
import com.quantummpv.app.domain.jellyfin.JellyfinItem
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOperation
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOps
import com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity
import com.quantummpv.app.domain.jellyfin.JellyfinServer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import javax.crypto.KeyGenerator

/** Accepted offline edits must survive outages, restarts and repeated failures; only the user may drop them. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class JellyfinPendingSyncDurabilityTest {
  private val cipher = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().let { key -> NetworkCredentialCipher { key } }
  private val dbName = "pending-sync-durability.db"
  private lateinit var context: Context
  private lateinit var db: MpvRxDatabase
  private val client = mockk<JellyfinClient>(relaxed = true)
  private val server = JellyfinServer(5, "Home", "https://jf.example", "acct", "me", "secret", 0L)
  private val identity = JellyfinResourceIdentity(5, "acct", "item")

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    context.deleteDatabase(dbName)
    db = openDb()
    runBlocking {
      db.jellyfinServerDao().insert(JellyfinServerEntity(5, "Home", "https://jf.example", "acct", "me", cipher.encrypt("secret")))
    }
  }

  @After
  fun tearDown() {
    db.close()
    context.deleteDatabase(dbName)
  }

  private fun openDb() =
    Room
      .databaseBuilder(context, MpvRxDatabase::class.java, dbName)
      .addMigrations(*DATABASE_MIGRATIONS)
      .allowMainThreadQueries()
      .build()

  private fun repository() = JellyfinRepository(db.jellyfinServerDao(), client, cipher, db.jellyfinPendingOpDao())

  private fun queueFavorite() = runBlocking {
    val op = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.FAVORITE, updatedAt = 100L)
    db.jellyfinPendingOpDao().upsert(op)
    op
  }

  private fun stored(key: String) = runBlocking { db.jellyfinPendingOpDao().getByKey(key) }

  private fun skipBackoff(key: String) = runBlocking {
    db.jellyfinPendingOpDao().upsert(stored(key)!!.copy(nextAttemptAt = 0L))
  }

  @Test
  fun sixOfflineAttemptsRestartAndReconnectStillReplayTheEditExactlyOnce() {
    val op = queueFavorite()
    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } returns Result.failure(IOException("Unable to resolve host"))

    repeat(6) {
      assertEquals(0, runBlocking { repository().syncPending(server) })
      val failed = stored(op.opKey)
      assertNotNull("attempt ${it + 1} must keep the accepted edit", failed)
      assertFalse(failed!!.rejected)
      assertTrue("backoff must delay the next replay", failed.nextAttemptAt > System.currentTimeMillis())
      skipBackoff(op.opKey)
    }
    assertEquals(6, stored(op.opKey)!!.attempts)

    // Process restart: a new database connection and repository see the same durable intent.
    db.close()
    db = openDb()
    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } returns Result.success(Unit)

    assertEquals(1, runBlocking { repository().syncPending(server) })
    assertNull(stored(op.opKey))
    assertEquals(0, runBlocking { repository().syncPending(server) })
    // 6 failed attempts + 1 successful replay; the second sync after success sent nothing.
    coVerify(exactly = 7) { client.toggleFavorite("https://jf.example", "acct", "item", true, "secret") }
  }

  @Test
  fun failedOperationWaitsForBackoffBeforeTheNextReplay() {
    val op = queueFavorite()
    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } returns Result.failure(IOException("timeout"))

    runBlocking { repository().syncPending(server) }
    runBlocking { repository().syncPending(server) }

    coVerify(exactly = 1) { client.toggleFavorite(any(), any(), any(), any(), any()) }
    assertEquals(1, stored(op.opKey)!!.attempts)
  }

  @Test
  fun authAndServerErrorsStayQueuedWhileDefinitiveRejectionIsKeptForRecovery() {
    val op = queueFavorite()
    for (message in listOf("Failed to toggle favorite: HTTP 401", "Failed to toggle favorite: HTTP 503", "Failed to toggle favorite: HTTP 429")) {
      coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } returns Result.failure(IOException(message))
      runBlocking { repository().syncPending(server) }
      assertFalse(message, stored(op.opKey)!!.rejected)
      skipBackoff(op.opKey)
    }

    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } returns Result.failure(IOException("Failed to toggle favorite: HTTP 404"))
    runBlocking { repository().syncPending(server) }

    val rejected = stored(op.opKey)!!
    assertTrue(rejected.rejected)
    assertEquals(1, runBlocking { repository().observeRejectedPending(server).first() })
  }

  @Test
  fun rejectedOperationIsNotReplayedOrOverlaidUntilTheUserRetriesIt() {
    val op = queueFavorite()
    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } returns Result.failure(IOException("Failed to toggle favorite: HTTP 404"))
    runBlocking { repository().syncPending(server) }
    skipBackoff(op.opKey)
    runBlocking { repository().syncPending(server) }
    coVerify(exactly = 1) { client.toggleFavorite(any(), any(), any(), any(), any()) }

    val item = JellyfinItem(id = "item", name = "Item", type = "Movie", isFavorite = false)
    assertFalse(runBlocking { repository().overlayLocalItem(server, item) }!!.isFavorite)

    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } returns Result.success(Unit)
    assertEquals(1, runBlocking { repository().retryRejectedPending(server) })
    assertEquals(1, runBlocking { repository().syncPending(server) })
    assertNull(stored(op.opKey))
  }

  @Test
  fun playedReplayDoesNotMakeTheSameItemsQueuedProgressLookSuperseded() {
    val played = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PLAYED, updatedAt = 100L)
    val progress = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks = 9_000L, updatedAt = 200L)
    runBlocking {
      db.jellyfinPendingOpDao().upsert(played)
      db.jellyfinPendingOpDao().upsert(progress)
    }
    var playedWritten = false
    // Once PLAYED is replayed the server stamps "now", which is newer than the queued progress.
    coEvery { client.getItem(any(), any(), any(), any()) } answers {
      Result.success(JellyfinItem(id = "item", name = "Item", type = "Movie", lastPlayedDate = if (playedWritten) "2999-01-01T00:00:00Z" else null))
    }
    coEvery { client.markPlayed(any(), any(), any(), any()) } answers {
      playedWritten = true
      Result.success(Unit)
    }
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.success(Unit)

    assertEquals(2, runBlocking { repository().syncPending(server) })

    coVerify(exactly = 1) { client.reportPlaybackProgress(any(), any(), "item", 9_000L, any()) }
  }

  @Test
  fun discardingRejectedChangesRemovesOnlyThisAccountsRejectedOperations() {
    val mine = queueFavorite()
    val other = JellyfinPendingOps.pendingOp(JellyfinResourceIdentity(5, "other", "item"), JellyfinPendingOperation.FAVORITE, updatedAt = 100L)
    runBlocking { db.jellyfinPendingOpDao().upsert(other.copy(rejected = true)) }
    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } returns Result.failure(IOException("Failed to toggle favorite: HTTP 404"))
    runBlocking { repository().syncPending(server) }

    assertEquals(1, runBlocking { repository().discardRejectedPending(server) })

    assertNull(stored(mine.opKey))
    assertNotNull("another account's queue is never touched", stored(other.opKey))
    coVerify(exactly = 1) { client.toggleFavorite(any(), "acct", any(), any(), any()) }
    coVerify(exactly = 0) { client.toggleFavorite(any(), "other", any(), any(), any()) }
  }

  @Test
  fun directEditWaitsForAnInFlightReplayOfTheSameItemAndLandsLast() {
    queueFavorite()
    val replayStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
    val releaseReplay = kotlinx.coroutines.CompletableDeferred<Unit>()
    val sent = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } coAnswers {
      val favorite = arg<Boolean>(3)
      sent += favorite
      if (favorite) {
        replayStarted.complete(Unit)
        releaseReplay.await()
      }
      Result.success(Unit)
    }
    val repository = repository()

    runBlocking {
      val replay = async(kotlinx.coroutines.Dispatchers.Default) { repository.syncPending(server) }
      replayStarted.await()
      val direct = async(kotlinx.coroutines.Dispatchers.Default) { repository.toggleFavorite(server, "item", false) }
      kotlinx.coroutines.delay(150)
      assertEquals("the direct edit must not overtake the in-flight replay", listOf(true), sent.toList())
      releaseReplay.complete(Unit)
      replay.await()
      direct.await()
    }

    assertEquals(listOf(true, false), sent.toList())
  }

  @Test
  fun replayAfterAReplacementSendsTheNewerPayloadNotTheStaleSnapshot() {
    val other = JellyfinResourceIdentity(5, "acct", "other")
    queueFavorite()
    runBlocking {
      db.jellyfinPendingOpDao().upsert(JellyfinPendingOps.pendingOp(other, JellyfinPendingOperation.FAVORITE, updatedAt = 200L))
    }
    val firstStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
    val releaseFirst = kotlinx.coroutines.CompletableDeferred<Unit>()
    val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Boolean>>()
    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } coAnswers {
      val itemId = arg<String>(2)
      sent += itemId to arg<Boolean>(3)
      if (itemId == "item") {
        firstStarted.complete(Unit)
        releaseFirst.await()
      }
      Result.success(Unit)
    }

    runBlocking {
      val replay = async(kotlinx.coroutines.Dispatchers.Default) { repository().syncPending(server) }
      firstStarted.await()
      // The user un-favorites the second item while the pass is still busy with the first.
      db.jellyfinPendingOpDao().upsert(JellyfinPendingOps.pendingOp(other, JellyfinPendingOperation.UNFAVORITE, updatedAt = 300L))
      releaseFirst.complete(Unit)
      replay.await()
    }

    assertEquals(listOf("item" to true, "other" to false), sent.toList())
    assertNull(stored(JellyfinPendingOps.operationKey(other, JellyfinPendingOperation.UNFAVORITE)))
  }

  @Test
  fun directPlayedEditDropsAnOlderQueuedPositionInsteadOfLettingItReplayOverIt() {
    val progress = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks = 9_000L, updatedAt = 100L)
    runBlocking { db.jellyfinPendingOpDao().upsert(progress) }
    coEvery { client.markPlayed(any(), any(), any(), any()) } returns Result.success(Unit)

    runBlocking { repository().markPlayed(server, JellyfinItem(id = "item", name = "Item", type = "Movie")) }

    assertNull(stored(progress.opKey))
  }

  @Test
  fun progressThatFailedAfterAReplayedPlayedIsNotDroppedByTheNextPass() {
    val played = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PLAYED, updatedAt = 100L)
    val progress = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks = 9_000L, updatedAt = 200L)
    runBlocking {
      db.jellyfinPendingOpDao().upsert(played)
      db.jellyfinPendingOpDao().upsert(progress)
    }
    var playedWritten = false
    coEvery { client.getItem(any(), any(), any(), any()) } answers {
      Result.success(JellyfinItem(id = "item", name = "Item", type = "Movie", lastPlayedDate = if (playedWritten) "2999-01-01T00:00:00Z" else null))
    }
    coEvery { client.markPlayed(any(), any(), any(), any()) } answers {
      playedWritten = true
      Result.success(Unit)
    }
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.failure(IOException("offline"))

    assertEquals(1, runBlocking { repository().syncPending(server) })
    assertNotNull("the failed progress stays queued", stored(progress.opKey))
    skipBackoff(progress.opKey)

    // Second pass, even after a restart: the server stamp is our own PLAYED write, not a foreign edit.
    db.close()
    db = openDb()
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.success(Unit)
    assertEquals(1, runBlocking { repository().syncPending(server) })

    // one failed send, then one accepted send; the second pass must not drop it as superseded
    coVerify(exactly = 2) { client.reportPlaybackProgress(any(), any(), "item", 9_000L, any()) }
    assertNull(stored(progress.opKey))
  }

  private fun itemRead(date: String?) = Result.success(JellyfinItem(id = "item", name = "Item", type = "Movie", lastPlayedDate = date))

  private fun queuePlayedThenProgress(): Pair<String, String> {
    val played = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PLAYED, updatedAt = 100L)
    val progress = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks = 9_000L, updatedAt = 200L)
    runBlocking {
      db.jellyfinPendingOpDao().upsert(played)
      db.jellyfinPendingOpDao().upsert(progress)
    }
    return played.opKey to progress.opKey
  }

  private fun iso(epochMillis: Long) = java.time.Instant.ofEpochMilli(epochMillis).toString()

  /** PLAYED replays, its baseline read and the following PROGRESS send fail: the PROGRESS op is left with an unknown baseline. */
  private fun leaveProgressWithUnknownBaseline(): String {
    val (_, progressKey) = queuePlayedThenProgress()
    var reads = 0
    // Only the snapshot read before the PLAYED write succeeds; the baseline read and the retry read fail.
    coEvery { client.getItem(any(), any(), any(), any()) } answers { if (++reads == 1) itemRead(null) else Result.failure(IOException("offline")) }
    coEvery { client.markPlayed(any(), any(), any(), any()) } returns Result.success(Unit)
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.failure(IOException("offline"))
    assertEquals(1, runBlocking { repository().syncPending(server) })
    skipBackoff(progressKey)
    return progressKey
  }

  @Test
  fun unreadableBaselineIsRecordedAsWhenOurReplayLandedNotAsASentinelTimestamp() {
    val before = System.currentTimeMillis()
    val unknown = stored(leaveProgressWithUnknownBaseline())!!

    assertTrue(unknown.baselineUnknown)
    assertNull(unknown.serverBaseline)
    assertTrue(unknown.unknownBaselineSince!! >= before)
  }

  @Test
  fun anotherDeviceUpdatingProgressWithinSixtySecondsOfOurReplayIsNotOverwritten() {
    val progressKey = leaveProgressWithUnknownBaseline()
    val since = stored(progressKey)!!.unknownBaselineSince!!
    // Ownership is ambiguous: 30 s after our replay could be our own stamp or the other device's progress.
    coEvery { client.getItem(any(), any(), any(), any()) } returns itemRead(iso(since + 30_000L))

    assertEquals(1, runBlocking { repository().syncPending(server) })

    assertNull("the local position is dropped, not replayed over the remote one", stored(progressKey))
    coVerify(exactly = 0) { client.reportPlaybackProgress(any(), any(), "item", 9_000L, any()) }
  }

  @Test
  fun newerRemoteProgressIsNotOverwrittenWhenTheBaselineWasUnknown() {
    val progressKey = leaveProgressWithUnknownBaseline()
    // Another device played the item long after our replay.
    coEvery { client.getItem(any(), any(), any(), any()) } returns itemRead(iso(System.currentTimeMillis() + 3_600_000L))

    assertEquals(1, runBlocking { repository().syncPending(server) })

    assertNull("the stale local position is dropped, not replayed", stored(progressKey))
    coVerify(exactly = 0) { client.reportPlaybackProgress(any(), any(), "item", 9_000L, any()) }
  }

  @Test
  fun unknownBaselineStillSendsWhenTheServerShowsNothingNewerThanTheQueuedPosition() {
    val progressKey = leaveProgressWithUnknownBaseline()
    coEvery { client.getItem(any(), any(), any(), any()) } returns itemRead(null)
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.success(Unit)

    assertEquals(1, runBlocking { repository().syncPending(server) })

    assertNull(stored(progressKey))
    coVerify(exactly = 1) { client.reportPlaybackProgress(any(), any(), "item", 9_000L, any()) }
  }

  @Test
  fun listReadDropsAPositionThatMayBeSupersededButNeverClearsAnUnknownBaseline() {
    val since = System.currentTimeMillis()
    val progress = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks = 9_000L, updatedAt = 200L)
    fun item(date: Long?) = JellyfinItem(id = "item", name = "Item", type = "Movie", lastPlayedDate = date?.let(::iso))
    fun queueUnknown() = runBlocking {
      db.jellyfinPendingOpDao().upsert(progress)
      db.jellyfinPendingOpDao().markBaselineUnknown(progress.opKey, progress.updatedAt, since)
    }

    // No server date at all: the local position still shows, and a list response records no baseline.
    queueUnknown()
    assertEquals(9_000L, runBlocking { repository().overlayLocalItem(server, item(null)) }!!.playbackPositionTicks)
    assertTrue(stored(progress.opKey)!!.baselineUnknown)

    // A date 5 s after our replay is ambiguous, so the possibly remote value wins.
    assertNull(runBlocking { repository().overlayLocalItem(server, item(since + 5_000L)) }!!.playbackPositionTicks)
    assertNull(stored(progress.opKey))
  }

  @Test
  fun supersededByTreatsEveryNewerServerDateAsRemoteWhileTheBaselineIsUnknown() {
    val op = JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, updatedAt = 100L)
    assertTrue(JellyfinPendingOps.supersededBy(op, 200L))
    val unknown = op.copy(unknownBaselineSince = 1_000_000L)
    assertTrue("at our replay", JellyfinPendingOps.supersededBy(unknown, 1_000_000L))
    assertTrue("30 s after our replay", JellyfinPendingOps.supersededBy(unknown, 1_030_000L))
    assertTrue("well after our replay", JellyfinPendingOps.supersededBy(unknown, 2_000_000L))
    assertFalse("not newer than the op itself", JellyfinPendingOps.supersededBy(unknown, 100L))
    assertFalse("no server date", JellyfinPendingOps.supersededBy(unknown, null))
  }

  @Test
  fun newerQueuedEditWaitsForAnOlderOneInBackoffAndThenReplaysAfterIt() {
    val (playedKey, progressKey) = queuePlayedThenProgress()
    coEvery { client.getItem(any(), any(), any(), any()) } returns itemRead(null)
    coEvery { client.markPlayed(any(), any(), any(), any()) } returns Result.failure(IOException("offline"))
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.success(Unit)

    assertEquals(0, runBlocking { repository().syncPending(server) })
    coVerify(exactly = 0) { client.reportPlaybackProgress(any(), any(), any(), any(), any()) }
    assertEquals("waiting is not a failed attempt", 0, stored(progressKey)!!.attempts)
    // The blocked position is due in the table but must not set the wake time: the worker sleeps until the PLAYED retry.
    assertTrue(stored(progressKey)!!.nextAttemptAt <= System.currentTimeMillis())
    assertEquals(stored(playedKey)!!.nextAttemptAt, runBlocking { repository().nextPendingAttemptAt(server) })

    skipBackoff(playedKey)
    coEvery { client.markPlayed(any(), any(), any(), any()) } returns Result.success(Unit)
    assertEquals(2, runBlocking { repository().syncPending(server) })
    io.mockk.coVerifyOrder {
      client.markPlayed(any(), any(), "item", any())
      client.reportPlaybackProgress(any(), any(), "item", 9_000L, any())
    }
  }

  @Test
  fun offlinePlayedReplacesAnUnplayedAndRetiresOlderProgressWhileAnotherItemReplays() {
    val other = JellyfinResourceIdentity(5, "acct", "other")
    runBlocking {
      val dao = db.jellyfinPendingOpDao()
      dao.upsert(JellyfinPendingOps.pendingOp(other, JellyfinPendingOperation.FAVORITE, updatedAt = 50L))
      dao.upsert(JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.UNPLAYED, updatedAt = 100L))
      dao.upsert(JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks = 9_000L, updatedAt = 200L))
    }
    val otherStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
    val releaseOther = kotlinx.coroutines.CompletableDeferred<Unit>()
    coEvery { client.toggleFavorite(any(), any(), any(), any(), any()) } coAnswers {
      otherStarted.complete(Unit)
      releaseOther.await()
      Result.success(Unit)
    }
    coEvery { client.getItem(any(), any(), any(), any()) } returns itemRead(null)
    var playedCalls = 0
    coEvery { client.markPlayed(any(), any(), any(), any()) } answers { if (++playedCalls == 1) Result.failure(IOException("offline")) else Result.success(Unit) }
    coEvery { client.markUnplayed(any(), any(), any(), any()) } returns Result.success(Unit)
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.success(Unit)

    runBlocking {
      val replay = async(kotlinx.coroutines.Dispatchers.Default) { repository().syncPending(server) }
      otherStarted.await()
      // The direct PLAYED fails offline and replaces the queued UNPLAYED while this pass still holds the old list.
      repository().markPlayed(server, JellyfinItem(id = "item", name = "Item", type = "Movie"))
      releaseOther.complete(Unit)
      replay.await()
    }

    // The position from before the newer PLAYED never replays over it, and the stale UNPLAYED is never sent.
    coVerify(exactly = 0) { client.reportPlaybackProgress(any(), any(), any(), any(), any()) }
    coVerify(exactly = 0) { client.markUnplayed(any(), any(), any(), any()) }
    coVerify(exactly = 2) { client.markPlayed(any(), any(), "item", any()) }
    assertTrue(runBlocking { db.jellyfinPendingOpDao().getForAccount(5, "acct") }.isEmpty())
  }

  @Test
  fun positionReportedAfterAnOfflinePlayedStillReplaysAfterIt() {
    runBlocking {
      db.jellyfinPendingOpDao().upsert(JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks = 1_000L, updatedAt = 100L))
    }
    coEvery { client.getItem(any(), any(), any(), any()) } returns itemRead(null)
    coEvery { client.markPlayed(any(), any(), any(), any()) } returns Result.failure(IOException("offline"))
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.failure(IOException("offline"))
    val repository = repository()

    runBlocking { repository.markPlayed(server, JellyfinItem(id = "item", name = "Item", type = "Movie")) }
    assertNull("older position is retired", stored(JellyfinPendingOps.operationKey(identity, JellyfinPendingOperation.PROGRESS)))
    runBlocking { repository.reportPlaybackProgress(identity, 7_000L) }
    assertNotNull(stored(JellyfinPendingOps.operationKey(identity, JellyfinPendingOperation.PROGRESS)))

    coEvery { client.markPlayed(any(), any(), any(), any()) } returns Result.success(Unit)
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.success(Unit)
    assertEquals(2, runBlocking { repository.syncPending(server) })
    io.mockk.coVerifyOrder {
      client.markPlayed(any(), any(), "item", any())
      client.reportPlaybackProgress(any(), any(), "item", 7_000L, any())
    }
  }
}
