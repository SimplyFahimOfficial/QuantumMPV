package com.quantummpv.app.domain.jellyfin

import android.app.Application
import com.quantummpv.app.database.dao.DownloadItemDao
import com.quantummpv.app.database.entities.DownloadItemEntity
import com.quantummpv.app.database.entities.PlaybackStateEntity
import com.quantummpv.app.domain.playbackstate.repository.PlaybackStateRepository
import com.quantummpv.app.repository.JellyfinRepository
import com.quantummpv.app.ui.player.PlaybackIdentity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Progress from before the upgrade may be older than the server's and must never be pushed. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class JellyfinProgressAdoptionTest {
  @Test
  fun a2xPositionMovesToTheFileKeyEvenWhileItsStorageIsAway() =
    runBlocking {
      val download =
        DownloadItemEntity(
          url = "https://server/x",
          dirPath = "/unmounted",
          fileName = "film.mkv",
          status = "SUCCESS",
          jellyfinServerId = "1",
          jellyfinAccountId = "me",
          jellyfinItemId = "film",
        )
      val dao = mockk<DownloadItemDao> { coEvery { getAll() } returns listOf(download) }
      val states = mockk<PlaybackStateRepository>(relaxed = true)
      coEvery { states.getVideoDataByTitle(any()) } returns null
      coEvery { states.moveState(any(), any()) } returns mockk<PlaybackStateEntity>()
      val server = mockk<JellyfinRepository>(relaxed = true) { every { allServers } returns flowOf(emptyList()) }

      JellyfinOfflineSyncManager(RuntimeEnvironment.getApplication(), dao, states, server).syncPending()

      coVerify {
        states.moveState(listOf(PlaybackIdentity.forJellyfin(1, "me", "film")), PlaybackIdentity.forLocalPath("/unmounted/film.mkv"))
      }
    }
}
