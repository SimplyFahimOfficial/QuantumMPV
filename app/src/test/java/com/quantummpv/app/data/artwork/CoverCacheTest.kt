package com.quantummpv.app.data.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoverCacheTest {
  @get:Rule val folder = TemporaryFolder()

  private var clock = 1_000_000_000_000L
  private val day = 24L * 60 * 60 * 1000

  private fun cache(
    directory: File = File(folder.root, "covers"),
    maxFiles: Int = 200,
  ) = CoverCache(directory, maxFiles, ttlMs = 7 * day, now = { clock })

  @Test
  fun aHitAndAMissAreReadBackUntilTheyExpire() {
    val cache = cache()
    val hit = requireNotNull(cache.store("a", byteArrayOf(1, 2)))
    assertNull(cache.store("b", null))
    assertEquals(CoverCache.Entry.Hit(hit), cache.read("a"))
    assertEquals(CoverCache.Entry.Miss, cache.read("b"))

    clock += 7 * day
    assertEquals(CoverCache.Entry.Absent, cache.read("a"))
    assertEquals(CoverCache.Entry.Absent, cache.read("b"))
    assertTrue("expired entries are deleted", File(folder.root, "covers").listFiles().orEmpty().isEmpty())
  }

  @Test
  fun hitsAndMissesTogetherStayWithinTheLimitOldestFirst() {
    val cache = cache(maxFiles = 3)
    listOf("a", "b", "c", "d", "e").forEachIndexed { index, name ->
      clock += 1000
      cache.store(name, if (index % 2 == 0) byteArrayOf(1) else null)
    }
    val names = File(folder.root, "covers").listFiles().orEmpty().map { it.name }.sorted()
    assertEquals(listOf("c.jpg", "d.miss", "e.jpg"), names)
  }

  @Test
  fun anExpiredEntryIsDroppedBeforeAFreshOneIsEvicted() {
    val cache = cache(maxFiles = 2)
    cache.store("old", null)
    clock += 6 * day
    cache.store("fresh", byteArrayOf(1))
    clock += 2 * day
    cache.store("new", byteArrayOf(1))
    val names = File(folder.root, "covers").listFiles().orEmpty().map { it.name }.sorted()
    assertEquals(listOf("fresh.jpg", "new.jpg"), names)
  }

  @Test
  fun anotherWritersPartialSurvivesButAnAbandonedOneIsCleared() {
    val directory = File(folder.root, "covers").apply { mkdirs() }
    val writing = File(directory, "x.1.part").apply { writeBytes(byteArrayOf(1)) }
    writing.setLastModified(clock)
    val abandoned = File(directory, "y.2.part").apply { writeBytes(byteArrayOf(1)) }
    abandoned.setLastModified(clock - 10 * 60_000)
    cache().store("a", byteArrayOf(1))
    assertTrue(writing.exists())
    assertTrue(!abandoned.exists())
    assertEquals(listOf("a.jpg", "x.1.part"), directory.listFiles().orEmpty().map { it.name }.sorted())
  }

  @Test
  fun anUnwritableCacheIsAMissNotACrash() {
    // A file where the directory should be: mkdirs fails, as on a full or read-only volume.
    val blocked = folder.newFile("covers")
    val cache = cache(directory = blocked)
    assertNull(cache.store("a", byteArrayOf(1)))
    assertNull(cache.store("b", null))
    assertEquals(CoverCache.Entry.Absent, cache.read("a"))
  }
}
