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
}
