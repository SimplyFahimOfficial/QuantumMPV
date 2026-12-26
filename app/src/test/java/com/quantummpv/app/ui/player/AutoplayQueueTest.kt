package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A queue the user did not choose only feeds autoplay. */
class AutoplayQueueTest {
  private val items = (1..20).map { PlaybackItem(stableId = "$it", originalUri = "file:///$it.mkv") }

  private fun queue(
    explicit: Boolean,
    repeat: RepeatMode = RepeatMode.OFF,
  ) = PlaybackQueueReducer.replace(
    PlaybackQueueState(shuffleEnabled = true, repeatMode = repeat),
    items,
    0,
    isExplicitQueue = explicit,
    isM3u = false,
  )

  @Test
  fun aSavedShuffleSettingDoesNotReorderIt() {
    var state = queue(explicit = false)
    val played = mutableListOf(state.currentItem!!.stableId)
    while (PlaybackQueueReducer.hasNext(state)) {
      state = PlaybackQueueReducer.next(state)!!
      played += state.currentItem!!.stableId
    }
    assertEquals(items.map { it.stableId }, played)
  }

  @Test
  fun aChosenQueueStillShuffles() {
    assertTrue(queue(explicit = true).shuffles)
    assertFalse(queue(explicit = false).shuffles)
  }

  @Test
  fun repeatAllRepeatsTheFileOnlyWhenThereIsNoChosenPlaylist() {
    assertTrue(queue(explicit = false, repeat = RepeatMode.ALL).repeatsCurrentItem)
    assertFalse(queue(explicit = true, repeat = RepeatMode.ALL).repeatsCurrentItem)
    assertTrue(queue(explicit = true, repeat = RepeatMode.ONE).repeatsCurrentItem)
    assertFalse(queue(explicit = false).repeatsCurrentItem)
  }

  @Test
  fun queueingOntoItStartsTheUsersQueueFromTheCurrentFile() {
    val added = PlaybackItem(stableId = "added", originalUri = "file:///added.mkv")
    val state = PlaybackQueueReducer.append(queue(explicit = false), listOf(added))!!

    assertEquals(listOf("1", "added"), state.items.map { it.stableId })
    assertTrue(state.isExplicitQueue)
    assertEquals("added", PlaybackQueueReducer.next(state)!!.currentItem!!.stableId)
    assertEquals(items.size + 1, PlaybackQueueReducer.append(queue(explicit = true), listOf(added))!!.items.size)
  }

  @Test
  fun titlesStillComeFromTheQueueOnceItHoldsSeveralFiles() {
    assertTrue(queue(explicit = false).namesItsItems)
    assertFalse(PlaybackQueueState(items = items.take(1), currentIndex = 0).namesItsItems)
  }
}
