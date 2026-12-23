package com.quantummpv.app.ui.browser.jellyfin

import android.os.Looper
import com.quantummpv.app.domain.download.AppDownloadManager
import com.quantummpv.app.domain.jellyfin.JellyfinItem
import com.quantummpv.app.domain.jellyfin.JellyfinServer
import com.quantummpv.app.domain.playbackstate.repository.PlaybackStateRepository
import com.quantummpv.app.preferences.AudioPreferences
import com.quantummpv.app.preferences.BrowserPreferences
import com.quantummpv.app.preferences.SubtitlesPreferences
import com.quantummpv.app.preferences.preference.Preference
import com.quantummpv.app.repository.JellyfinRepository
import com.quantummpv.app.ui.browser.music.MusicSortField
import com.quantummpv.app.ui.browser.music.MusicSortOrder
import com.quantummpv.app.ui.browser.music.MusicViewMode
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** Replay worker wake-ups and account-bound detail refreshes of the Jellyfin screen. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class JellyfinViewModelReplayTest {
  private val accountA = JellyfinServer(5, "Home", "https://jf.example", "acct-a", "a", "secret", 0L)
  private val accountB = JellyfinServer(6, "Home", "https://jf.example", "acct-b", "b", "secret", 0L)
  private val repository = mockk<JellyfinRepository>(relaxed = true)

  @Before
  fun setUp() {
    runCatching { stopKoin() }
    fun <T : Any> pref(value: T) = mockk<Preference<T>> { every { get() } returns value }
    val browser =
      mockk<BrowserPreferences>(relaxed = true) {
        every { jellyfinMusicViewMode } returns pref(MusicViewMode.GRID)
        every { jellyfinMusicSortField } returns pref(MusicSortField.TITLE)
        every { jellyfinMusicSortOrder } returns pref(MusicSortOrder.ASCENDING)
      }
    startKoin {
      modules(
        module {
          single { repository }
          single { browser }
          single { mockk<PlaybackStateRepository>(relaxed = true) }
          single { mockk<SubtitlesPreferences>(relaxed = true) }
          single { mockk<AudioPreferences>(relaxed = true) }
          single { mockk<AppDownloadManager>(relaxed = true) }
        },
      )
    }
    every { repository.observeRejectedPending(any()) } returns flowOf(0)
    every { repository.observeWaitingPending(any()) } returns flowOf(0)
    coEvery { repository.nextPendingAttemptAt(any()) } returns null
  }

  @After
  fun tearDown() {
    stopKoin()
  }

  private fun await(what: String, condition: () -> Boolean) {
    val deadline = System.nanoTime() + 10_000_000_000L
    while (!condition()) {
      shadowOf(Looper.getMainLooper()).idle()
      check(System.nanoTime() < deadline) { "timed out waiting for $what" }
      Thread.sleep(10)
    }
  }

  private fun viewModel() = JellyfinViewModel(RuntimeEnvironment.getApplication())

  @Test
  fun editQueuedWhileTheWorkerIsFinishingStillGetsReplayed() {
    val waiting = MutableStateFlow(0)
    every { repository.allServers } returns flowOf(listOf(accountA))
    every { repository.observeWaitingPending(accountA) } returns waiting
    val syncs = AtomicInteger()
    val firstPassRunning = CompletableDeferred<Unit>()
    val releaseFirstPass = CompletableDeferred<Unit>()
    coEvery { repository.syncPending(any()) } coAnswers {
      if (syncs.incrementAndGet() == 1) {
        firstPassRunning.complete(Unit)
        releaseFirstPass.await()
      }
      0
    }

    val viewModel = viewModel()
    await("first replay pass") { firstPassRunning.isCompleted }
    // The edit lands while the worker is mid-pass and about to see an empty queue.
    waiting.value = 1
    shadowOf(Looper.getMainLooper()).idle()
    releaseFirstPass.complete(Unit)

    await("second replay pass") { syncs.get() >= 2 }
    assertTrue(viewModel.uiState.value.activeServer == accountA)
  }

  @Test
  fun detailRequestedForOneAccountIsNotShownAfterSwitchingAccounts() {
    every { repository.allServers } returns flowOf(listOf(accountA, accountB))
    val detailRequested = CompletableDeferred<Unit>()
    val releaseDetail = CompletableDeferred<Unit>()
    coEvery { repository.getItem(accountA, "x") } coAnswers {
      detailRequested.complete(Unit)
      releaseDetail.await()
      Result.success(JellyfinItem(id = "x", name = "A's item", type = "Movie", isFavorite = true))
    }
    coEvery { repository.getSimilarItems(any(), any(), any()) } returns Result.success(emptyList())

    val viewModel = viewModel()
    await("account A active") { viewModel.uiState.value.activeServer == accountA }
    viewModel.openDetail(JellyfinItem(id = "x", name = "X", type = "Movie"))
    await("detail request in flight") { detailRequested.isCompleted }

    viewModel.selectServer(accountB)
    releaseDetail.complete(Unit)
    repeat(20) {
      shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(10)
    }

    assertEquals(accountB, viewModel.uiState.value.activeServer)
    assertNull("account A's detail must not open under account B", viewModel.uiState.value.detailItem)
  }

  @Test
  fun refreshedDetailIsPublishedOnlyForTheActiveServerAccountAndItem() {
    fun item(id: String, favorite: Boolean) = JellyfinItem(id = id, name = id, type = "Movie", isFavorite = favorite)
    val sameAccountRenamedToken = accountA.copy(accessToken = "rotated")
    val otherServer = accountA.copy(id = 9)
    val state = JellyfinUiState(activeServer = accountA, detailItem = item("x", false))
    val fresh = item("x", true)

    assertTrue(state.withRefreshedDetail(accountA, "x", fresh).detailItem!!.isFavorite)
    assertTrue("a rotated token is still the same account", state.withRefreshedDetail(sameAccountRenamedToken, "x", fresh).detailItem!!.isFavorite)

    fun assertRejected(reason: String, current: JellyfinUiState, requested: JellyfinServer = accountA, itemId: String = "x", response: JellyfinItem = fresh) =
      assertSame(reason, current, current.withRefreshedDetail(requested, itemId, response))

    assertRejected("another account became active", state.copy(activeServer = accountB))
    assertRejected("another server became active", state.copy(activeServer = otherServer))
    assertRejected("no server is active", state.copy(activeServer = null))
    assertRejected("a different item is open", state.copy(detailItem = item("y", false)))
    assertRejected("the response is for another item", state, response = item("y", true))
    assertRejected("no detail is open", state.copy(detailItem = null))
  }
}
