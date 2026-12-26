package com.quantummpv.app.ui.player

import com.quantummpv.app.database.dao.PlaybackBookmarkDao
import com.quantummpv.app.database.entities.PlaybackBookmarkEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackBookmarkRepositoryTest {
  private class FakeBookmarkDao : PlaybackBookmarkDao {
    val rows = MutableStateFlow<List<PlaybackBookmarkEntity>>(emptyList())
    private var nextId = 1L

    override fun observe(mediaId: String): Flow<List<PlaybackBookmarkEntity>> =
      rows.map { list -> list.filter { it.mediaId == mediaId }.sortedWith(compareBy({ it.positionMs }, { it.createdAt })) }

    override suspend fun add(bookmark: PlaybackBookmarkEntity): Long {
      val id = nextId++
      rows.value = rows.value + bookmark.copy(id = id)
      return id
    }

    override suspend fun rename(id: Long, title: String) {
      rows.value = rows.value.map { if (it.id == id) it.copy(title = title) else it }
    }

    override suspend fun delete(id: Long) {
      rows.value = rows.value.filterNot { it.id == id }
    }
  }

  @Test
  fun addTrimsTitleAndUsesPositionWhenTitleBlank() = runBlocking {
    val dao = FakeBookmarkDao()
    val repo = PlaybackBookmarkRepository(dao, clock = { 1000L })
    val first = repo.add("local:a", positionMs = 65_000L, title = "  Intro  ")
    val second = repo.add("local:a", positionMs = 3_723_000L, title = "   ")
    val stored = dao.rows.value
    assertEquals("Intro", stored.first { it.id == first }.title)
    assertEquals(1000L, stored.first { it.id == first }.createdAt)
    assertEquals("1:02:03", stored.first { it.id == second }.title)
  }

  @Test
  fun addRejectsInvalidInputs() = runBlocking {
    val repo = PlaybackBookmarkRepository(FakeBookmarkDao())
    assertNull(repo.add(" ", 1000L, "x"))
    assertNull(repo.add("local:a", -1L, "x"))
    assertNull(repo.add("local:a", 10_000L, "x", durationMs = 10_000L))
    assertNull(repo.add("local:a", 11_000L, "x", durationMs = 10_000L))
    assertTrue(repo.add("local:a", 9_999L, "x", durationMs = 10_000L) != null)
  }

  @Test
  fun renameAndDeleteValidateIdsAndTitles() = runBlocking {
    val dao = FakeBookmarkDao()
    val repo = PlaybackBookmarkRepository(dao)
    val id = repo.add("local:a", 1_000L, "Scene")!!
    assertFalse(repo.rename(id, "   "))
    assertFalse(repo.rename(0L, "ok"))
    assertEquals("Scene", dao.rows.value.single().title)
    assertTrue(repo.rename(id, "  Scene 2 "))
    assertEquals("Scene 2", dao.rows.value.single().title)
    assertFalse(repo.delete(0L))
    assertTrue(repo.delete(id))
    assertTrue(dao.rows.value.isEmpty())
  }

  @Test
  fun observeIsScopedToMediaIdAndOrdered() = runBlocking {
    val repo = PlaybackBookmarkRepository(FakeBookmarkDao())
    repo.add("local:a", 5_000L, "B")
    repo.add("local:a", 1_000L, "A")
    repo.add("local:b", 2_000L, "Other")
    val list = repo.observe("local:a").first()
    assertEquals(listOf("A", "B"), list.map { it.title })
  }

  @Test
  fun seekTargetRejectsPastEndAndClampsNegative() {
    val entity = PlaybackBookmarkEntity(mediaId = "m", positionMs = 5_000L, title = "t")
    assertEquals(5_000L, PlaybackBookmarkRepository.seekTarget(entity, durationMs = 60_000L))
    assertNull(PlaybackBookmarkRepository.seekTarget(entity.copy(positionMs = 60_000L), durationMs = 60_000L))
    assertEquals(5_000L, PlaybackBookmarkRepository.seekTarget(entity, durationMs = 0L))
    assertNull(PlaybackBookmarkRepository.seekTarget(entity.copy(positionMs = -5L), durationMs = 60_000L))
  }
}
