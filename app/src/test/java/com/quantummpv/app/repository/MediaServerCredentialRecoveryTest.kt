package com.quantummpv.app.repository

import com.quantummpv.app.data.jellyfin.JellyfinClient
import com.quantummpv.app.data.navidrome.NavidromeClient
import com.quantummpv.app.data.network.credentials.NetworkCredentialCipher
import com.quantummpv.app.database.dao.JellyfinPendingOpDao
import com.quantummpv.app.database.dao.JellyfinServerDao
import com.quantummpv.app.database.dao.NavidromeServerDao
import com.quantummpv.app.database.entities.JellyfinPendingOpEntity
import com.quantummpv.app.database.entities.JellyfinServerEntity
import com.quantummpv.app.database.entities.NavidromeServerEntity
import com.quantummpv.app.domain.jellyfin.JellyfinItem
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOperation
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOps
import com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity
import com.quantummpv.app.domain.jellyfin.JellyfinServer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import javax.crypto.KeyGenerator

/**
 * JellyfinViewModel and NavidromeViewModel collect allServers without a catch, so a credential
 * that can no longer be decrypted (backup restored on another device) used to crash the app the
 * moment the Jellyfin tab or Media servers screen opened. It must read as "signed out" instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MediaServerCredentialRecoveryTest {
  private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

  private val oldDeviceCipher = newKey().let { key -> NetworkCredentialCipher { key } }
  private val currentKey = newKey()
  private val currentCipher = NetworkCredentialCipher { currentKey }

  @Test
  fun jellyfinServerWithUnreadableTokenStaysListedAsSignedOut() {
    val entity =
      JellyfinServerEntity(1, "Home", "https://jf.example", "u", "me", oldDeviceCipher.encrypt("secret"))
    val dao = mockk<JellyfinServerDao>(relaxed = true)
    every { dao.getAllServers() } returns flowOf(listOf(entity))

    val servers = runBlocking { JellyfinRepository(dao, mockk<JellyfinClient>(), currentCipher).allServers.first() }

    assertEquals(1, servers.size)
    assertEquals("", servers.single().accessToken)
  }

  @Test
  fun jellyfinLegacyTokenMigratesWithTokenOnlyCompareAndSet() {
    val entity = JellyfinServerEntity(2, "Home", "https://jf.example", "u", "me", "plain")
    val dao = mockk<JellyfinServerDao>(relaxed = true)
    every { dao.getAllServers() } returns flowOf(listOf(entity))

    val servers = runBlocking { JellyfinRepository(dao, mockk<JellyfinClient>(), currentCipher).allServers.first() }

    assertEquals("plain", servers.single().accessToken)
    coVerify(exactly = 1) { dao.replaceAccessToken(2, "plain", match { currentCipher.isEncrypted(it) }) }
    coVerify(exactly = 0) { dao.update(any()) }
  }

  @Test
  fun jellyfinCredentialIsResolvedOnlyForTheBoundServerAccount() {
    val entity =
      JellyfinServerEntity(5, "Home", "https://jf.example", "acct", "me", currentCipher.encrypt("secret"))
    val dao = mockk<JellyfinServerDao>(relaxed = true)
    coEvery { dao.getServerById(5) } returns entity
    val repository = JellyfinRepository(dao, mockk<JellyfinClient>(relaxed = true), currentCipher)

    val resolved = runBlocking { repository.resolveCredential(JellyfinResourceIdentity(5, "acct", "item")) }
    assertNotNull(resolved)
    assertEquals("secret", resolved!!.token)
    assertTrue("wrong account must not receive the credential", runBlocking { repository.resolveCredential(JellyfinResourceIdentity(5, "other", "item")) } == null)
    assertNull(runBlocking { repository.resolveCredential(JellyfinResourceIdentity(99, "acct", "item")) })
  }

  @Test
  fun jellyfinOfflineProgressIsQueuedForTheBoundAccountOnly() {
    val entity =
      JellyfinServerEntity(5, "Home", "https://jf.example", "acct", "me", currentCipher.encrypt("secret"))
    val dao = mockk<JellyfinServerDao>(relaxed = true)
    coEvery { dao.getServerById(5) } returns entity
    val client = mockk<JellyfinClient>(relaxed = true)
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } returns Result.failure(IOException("network down"))
    val pendingDao = mockk<JellyfinPendingOpDao>(relaxed = true)
    val repository = JellyfinRepository(dao, client, currentCipher, pendingDao)

    val identity = JellyfinResourceIdentity(5, "acct", "item", "ed1")
    runBlocking { repository.reportPlaybackProgress(identity, positionTicks = 1234L, isPaused = true) }

    coVerify(exactly = 1) {
      pendingDao.upsert(
        match {
          it.serverId == 5L &&
            it.accountId == "acct" &&
            it.itemId == "item" &&
            it.editionId == "ed1" &&
            it.operation == JellyfinPendingOperation.PROGRESS &&
            it.positionTicks == 1234L &&
            it.isPaused
        },
      )
    }
  }

  @Test
  fun jellyfinPendingReplayClearsCompletedOperationsForTheAccount() {
    val entity =
      JellyfinServerEntity(5, "Home", "https://jf.example", "acct", "me", currentCipher.encrypt("secret"))
    val dao = mockk<JellyfinServerDao>(relaxed = true)
    coEvery { dao.getServerById(5) } returns entity
    val client = mockk<JellyfinClient>(relaxed = true)
    coEvery { client.getItem(any(), any(), any(), any()) } returns
      Result.success(JellyfinItem(id = "item", name = "Item", type = "Movie"))
    coEvery { client.markPlayed(any(), any(), any(), any()) } returns Result.success(Unit)
    val pendingDao = mockk<JellyfinPendingOpDao>(relaxed = true)
    val op =
      JellyfinPendingOps.pendingOp(
        JellyfinResourceIdentity(5, "acct", "item"),
        JellyfinPendingOperation.PLAYED,
        updatedAt = 42L,
      )
    coEvery { pendingDao.getDueForAccount(5, "acct", any()) } returns listOf(op)
    coEvery { pendingDao.getByKey(op.opKey) } returns op
    val repository = JellyfinRepository(dao, client, currentCipher, pendingDao)

    val synced = runBlocking { repository.syncPending(JellyfinServer(5, "Home", "https://jf.example", "acct", "me", "secret", 0L)) }

    assertEquals(1, synced)
    coVerify(exactly = 1) { pendingDao.deleteIfUnchanged(op.opKey, 42L) }
  }

  @Test
  fun jellyfinPendingReplayDropsProgressSupersededByNewerServerUpdate() {
    val entity =
      JellyfinServerEntity(5, "Home", "https://jf.example", "acct", "me", currentCipher.encrypt("secret"))
    val dao = mockk<JellyfinServerDao>(relaxed = true)
    coEvery { dao.getServerById(5) } returns entity
    val client = mockk<JellyfinClient>(relaxed = true)
    coEvery { client.getItem(any(), any(), any(), any()) } returns
      Result.success(
        JellyfinItem(
          id = "item",
          name = "Item",
          type = "Movie",
          lastPlayedDate = "1970-01-01T00:00:02Z",
        ),
      )
    val pendingDao = mockk<JellyfinPendingOpDao>(relaxed = true)
    val op =
      JellyfinPendingOps.pendingOp(
        JellyfinResourceIdentity(5, "acct", "item"),
        JellyfinPendingOperation.PROGRESS,
        positionTicks = 9_000L,
        updatedAt = 1_000L,
      )
    coEvery { pendingDao.getDueForAccount(5, "acct", any()) } returns listOf(op)
    coEvery { pendingDao.getByKey(op.opKey) } returns op
    val repository = JellyfinRepository(dao, client, currentCipher, pendingDao)

    val synced =
      runBlocking {
        repository.syncPending(JellyfinServer(5, "Home", "https://jf.example", "acct", "me", "secret", 0L))
      }

    assertEquals(1, synced)
    coVerify(exactly = 0) { client.reportPlaybackProgress(any(), any(), any(), any(), any()) }
    coVerify(exactly = 1) { pendingDao.deleteIfUnchanged(op.opKey, 1_000L) }
  }

  @Test
  fun newerProgressWaitsForTheOlderReportAndEndsAsTheQueuedValue() {
    val entity =
      JellyfinServerEntity(5, "Home", "https://jf.example", "acct", "me", currentCipher.encrypt("secret"))
    val dao = mockk<JellyfinServerDao>(relaxed = true)
    coEvery { dao.getServerById(5) } returns entity
    val client = mockk<JellyfinClient>(relaxed = true)
    val olderStarted = CompletableDeferred<Unit>()
    val releaseOlder = CompletableDeferred<Unit>()
    val sent = java.util.concurrent.CopyOnWriteArrayList<Long>()
    coEvery { client.reportPlaybackProgress(any(), any(), any(), any(), any()) } coAnswers
      {
        val ticks = arg<Long>(3)
        sent += ticks
        if (ticks == 100L) {
          olderStarted.complete(Unit)
          releaseOlder.await()
        }
        Result.failure(IOException("offline"))
      }
    val pendingDao = mockk<JellyfinPendingOpDao>(relaxed = true)
    var stored: JellyfinPendingOpEntity? = null
    coEvery { pendingDao.getByKey(any()) } coAnswers { stored }
    coEvery { pendingDao.upsert(any()) } coAnswers { stored = firstArg() }
    val repository = JellyfinRepository(dao, client, currentCipher, pendingDao)
    val identity = JellyfinResourceIdentity(5, "acct", "item")

    runBlocking {
      val older = launch(Dispatchers.Default) { repository.reportPlaybackProgress(identity, 100L) }
      olderStarted.await()
      val newer = launch(Dispatchers.Default) { repository.reportPlaybackProgress(identity, 200L) }
      kotlinx.coroutines.delay(150)
      assertEquals("the newer report must not start while the older one is in flight", listOf(100L), sent.toList())
      releaseOlder.complete(Unit)
      older.join()
      newer.join()
      assertEquals(listOf(100L, 200L), sent.toList())
      assertEquals(200L, stored?.positionTicks)
    }
  }

  @Test
  fun navidromeServerWithUnreadableCredentialsStaysListedAsSignedOut() {
    val entity =
      NavidromeServerEntity(
        id = 3,
        name = "Music",
        serverUrl = "https://nd.example",
        username = "me",
        password = oldDeviceCipher.encrypt("pw"),
        token = oldDeviceCipher.encrypt("tok"),
      )
    val dao = mockk<NavidromeServerDao>(relaxed = true)
    every { dao.getAllServers() } returns flowOf(listOf(entity))

    val servers = runBlocking { NavidromeRepository(dao, mockk<NavidromeClient>(), currentCipher).allServers.first() }

    assertEquals(1, servers.size)
    assertEquals("", servers.single().password)
    assertEquals("", servers.single().token)
  }

  @Test
  fun navidromeLegacyMigrationDoesNotOverwriteUnreadableEncryptedCredential() {
    val unreadableToken = oldDeviceCipher.encrypt("token")
    val entity =
      NavidromeServerEntity(
        id = 4,
        name = "Music",
        serverUrl = "https://nd.example",
        username = "me",
        password = "plain-password",
        token = unreadableToken,
      )
    val dao = mockk<NavidromeServerDao>(relaxed = true)
    every { dao.getAllServers() } returns flowOf(listOf(entity))

    val server =
      runBlocking {
        NavidromeRepository(dao, mockk<NavidromeClient>(), currentCipher).allServers.first().single()
      }

    assertEquals("plain-password", server.password)
    assertEquals("", server.token)
    coVerify(exactly = 0) { dao.replaceCredentials(any(), any(), any(), any(), any()) }
  }
}
