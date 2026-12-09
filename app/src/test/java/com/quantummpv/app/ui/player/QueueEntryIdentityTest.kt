package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class QueueEntryIdentityTest {
  @Test
  fun entriesKeepTheirIdentityThroughMovesAndCopiesEvenForTheSameMedia() {
    val a = PlaybackItem(stableId = "a", originalUri = "file:///a.mkv")
    val sameMedia = PlaybackItem(stableId = "a", originalUri = "file:///a.mkv")
    val b = PlaybackItem(stableId = "b", originalUri = "file:///b.mkv")
    assertNotEquals(a.queueEntryId, sameMedia.queueEntryId)
    assertEquals(a.queueEntryId, a.copy(title = "x").queueEntryId)
    val moved = PlaybackQueueReducer.move(PlaybackQueueState(items = listOf(a, sameMedia, b), currentIndex = 0), 0, 2)!!
    assertEquals(listOf(sameMedia, b, a).map { it.queueEntryId }, moved.items.map { it.queueEntryId })
  }
}
