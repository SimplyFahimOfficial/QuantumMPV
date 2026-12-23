package com.quantummpv.app.domain.download

import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.database.entities.DownloadItemEntity
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DownloadOwnershipTest {
  @get:Rule val tmp = TemporaryFolder()

  private fun <T> withDb(block: suspend (AppDownloadManager, com.quantummpv.app.database.dao.DownloadItemDao) -> T) =
    runBlocking {
      val db =
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MpvRxDatabase::class.java).allowMainThreadQueries().build()
      try {
        val dao = db.downloadItemDao()
        block(AppDownloadManager(RuntimeEnvironment.getApplication(), dao, mockk(relaxed = true)), dao)
      } finally {
        db.close()
      }
    }

  @Test
  fun reservationsAvoidExistingFinalSidecarsLegacyPartsAndZeroByteFiles() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("downloads")
      File(dir, "Film.mkv").apply { writeText("existing") }
      File(dir, "Film2.mkv").apply { writeText("other film") }
      File(dir, "Empty.mkv").createNewFile()
      File(dir, "Empty.mkv.part").createNewFile()
      val reservations = DownloadOutputReservations(dao)

      val film = reservations.reserve(dir, "Film.mkv")
      assertEquals("Film (2).mkv", film.fileName)
      val empty = reservations.reserve(dir, "Empty.mkv")
      assertEquals("Empty (2).mkv", empty.fileName)
      reservations.release(film)
      reservations.release(empty)

      // A legacy `.name.part` belongs to an unknown old owner and must not be reused or removed.
      File(dir, "Film.mkv.part").writeText("legacy partial")
      val stale = reservations.reserve(dir, "Film.mkv")
      assertNotEquals("Film.mkv.part", stale.fileName)
      assertEquals("legacy partial", File(dir, "Film.mkv.part").readText())

      // A different title that merely shares a prefix is not a collision.
      val film2 = reservations.reserve(dir, "Film2.mkv")
      assertTrue(film2.fileName.startsWith("Film2"))
      reservations.release(film2)

      // Existing sidecar subtitles also block the base name.
      File(dir, "Sub.mkv.srt").writeText("sub")
      val sub = reservations.reserve(dir, "Sub.mkv")
      assertEquals("Sub (2).mkv", sub.fileName)
      reservations.release(sub)
    }

  @Test
  fun heldReservationsAndLanguageSidecarsBlockTheVideoBasename() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("basename-collision")
      File(dir, "Show.en.srt").writeText("subtitle")
      val reservations = DownloadOutputReservations(dao)

      val sidecarBlocked = reservations.reserve(dir, "Show.mkv")
      assertEquals("Show (2).mkv", sidecarBlocked.fileName)
      val held = reservations.reserve(dir, "Film.mkv")
      val differentExtension = reservations.reserve(dir, "Film.mp4")
      assertEquals("Film.mkv", held.fileName)
      assertEquals("Film (2).mp4", differentExtension.fileName)
      reservations.release(sidecarBlocked)
      reservations.release(held)
      reservations.release(differentExtension)
    }

  @Test
  fun reservationsAreUniqueAcrossConcurrentRequestsAndRegistryRows() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("concurrent")
      // Registry rows reserve their name even before the final file exists.
      dao.insert(DownloadItemEntity(url = "u", dirPath = dir.absolutePath, fileName = "Clip.mp4", status = "QUEUED"))
      val reservations = DownloadOutputReservations(dao)
      val names =
        coroutineScope {
          (1..8)
            .map { async { reservations.reserve(dir, "Clip.mp4") } }
            .awaitAll()
            .map { it.fileName }
        }
      assertEquals(names.size, names.toSet().size)
      assertTrue("Clip.mp4" !in names)
      names.forEach { assertTrue(it.startsWith("Clip (") && it.endsWith(").mp4")) }
    }

  @Test
  fun reserveAndPublishSerializesAllocationAndInsertionUnderTheSameLock() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("atomic-reserve")
      val reservations = DownloadOutputReservations(dao)
      val first =
        reservations.reserveAndPublish(dir, "Film.mkv") { reservation ->
          dao.insert(
            DownloadItemEntity(
              url = "u",
              dirPath = dir.absolutePath,
              fileName = reservation.fileName,
              status = "QUEUED",
            ),
          )
          reservation.fileName
        }
      val second = reservations.reserve(dir, "Film.mkv")
      assertEquals("Film.mkv", first)
      assertEquals("Film (2).mkv", second.fileName)
      reservations.release(second)
    }

  @Test
  fun removeFailedDownloadPreservesUnownedFinalFile() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("unowned-final")
      val unrelatedFinal = File(dir, "Film.mkv").apply { writeText("other writer") }
      val entity =
        DownloadItemEntity(
          url = "u",
          dirPath = dir.absolutePath,
          fileName = "Film.mkv",
          status = AppDownloadStatus.FAILED.name,
        )
      val id = dao.insert(entity)
      manager.remove(AppDownload(dao.findById(id)!!), deleteFile = true)
      withTimeout(5_000) { while (dao.findById(id) != null) kotlinx.coroutines.delay(10) }
      assertTrue("failed row must not delete a destination it did not publish", unrelatedFinal.exists())
      assertEquals("other writer", unrelatedFinal.readText())
    }

  @Test
  fun jobPartialIsPrivateAndDistinctFromLegacyPart() {
    val dir = tmp.newFolder("partial")
    val entity = DownloadItemEntity(id = 7, url = "u", dirPath = dir.absolutePath, fileName = "Film.mkv")
    val partial = AppDownloadManager.jobPartialFile(entity)
    assertTrue(partial.name.startsWith(".quantummpv-download-7-"))
    assertTrue(partial.name.endsWith(".part"))
    assertNotEquals(File(dir, "Film.mkv.part"), partial)
  }

  @Test
  fun removeDeletesOnlyJobOwnedFilesAndPreservesLegacyAndUnrelatedSidecars() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("owned")
      val video = File(dir, "Film.mkv").apply { writeText("video") }
      val ownedSidecar = File(dir, "Film.en.srt").apply { writeText("english") }
      val otherSidecar = File(dir, "Film.es.srt").apply { writeText("unowned") }
      val otherFilm = File(dir, "Film2.srt").apply { writeText("film 2") }
      val legacyPart = File(dir, "Film.mkv.part").apply { writeText("legacy") }
      val unrelated = File(dir, "notes.txt").apply { writeText("notes") }

      val entity =
        DownloadItemEntity(
          url = "u",
          dirPath = dir.absolutePath,
          fileName = "Film.mkv",
          status = AppDownloadStatus.SUCCESS.name,
        )
      val id = dao.insert(entity)
      val stored = dao.findById(id)!!
      val jobPartial = AppDownloadManager.jobPartialFile(stored).apply { writeText("partial") }
      AppDownloadManager.sidecarManifestFile(dir, "Film.mkv").apply { writeText("Film.en.srt\n") }

      manager.remove(AppDownload(stored), deleteFile = true)
      withTimeout(5_000) { while (dao.findById(id) != null) kotlinx.coroutines.delay(10) }

      assertFalse(video.exists())
      assertFalse(ownedSidecar.exists())
      assertFalse(jobPartial.exists())
      assertFalse(AppDownloadManager.sidecarManifestFile(dir, "Film.mkv").exists())
      assertTrue(otherSidecar.exists())
      assertTrue(otherFilm.exists())
      assertTrue(legacyPart.exists())
      assertEquals("legacy", legacyPart.readText())
      assertTrue(unrelated.exists())
    }

  @Test
  fun removeWithoutDeletingFileKeepsVideoButClearsOwnedArtifacts() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("keep")
      val video = File(dir, "Film.mkv").apply { writeText("video") }
      val sidecar = File(dir, "Film.srt").apply { writeText("sub") }
      val entity =
        DownloadItemEntity(
          url = "u",
          dirPath = dir.absolutePath,
          fileName = "Film.mkv",
          status = AppDownloadStatus.SUCCESS.name,
        )
      val id = dao.insert(entity)
      val stored = dao.findById(id)!!
      val jobPartial = AppDownloadManager.jobPartialFile(stored).apply { writeText("partial") }
      val manifest = AppDownloadManager.sidecarManifestFile(dir, "Film.mkv").apply { writeText("Film.srt\n") }

      manager.remove(AppDownload(stored), deleteFile = false)
      withTimeout(5_000) { while (dao.findById(id) != null) kotlinx.coroutines.delay(10) }

      assertTrue(video.exists())
      assertTrue(sidecar.exists())
      assertFalse(jobPartial.exists())
      assertFalse(manifest.exists())
    }

  @Test
  fun sidecarSubtitlesDoNotMatchLongerBaseNamesOrHiddenFiles() =
    withDb { manager, _ ->
      val dir = tmp.newFolder("subtitles")
      File(dir, "Film.mkv").writeText("video")
      File(dir, "Film.en.srt").writeText("en")
      File(dir, "Film2.en.srt").writeText("film2")
      File(dir, ".quantummpv-sidecars-abc.txt").writeText("hidden")
      val entity =
        DownloadItemEntity(
          url = "u",
          dirPath = dir.absolutePath,
          fileName = "Film.mkv",
          status = AppDownloadStatus.SUCCESS.name,
        )
      val found = manager.sidecarSubtitles(AppDownload(entity)).map { it.name }.toSet()
      assertEquals(setOf("Film.en.srt"), found)
    }

  @Test
  fun downloadSavedBeforeEditionsWereRecordedStaysPlayableButExactEditionWins() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("jf")
      File(dir, "legacy.mkv").writeText("legacy")
      File(dir, "exact.mkv").writeText("exact")

      fun row(name: String, edition: String?, item: String = "item") =
        DownloadItemEntity(
          url = "https://jf.example/$name",
          dirPath = dir.absolutePath,
          fileName = name,
          status = AppDownloadStatus.SUCCESS.name,
          source = DownloadSources.JELLYFIN,
          jellyfinServerId = "5",
          jellyfinAccountId = "acct",
          jellyfinItemId = item,
          jellyfinEditionId = edition,
        )
      dao.insert(row("legacy.mkv", null))
      withTimeout(5_000) { while (manager.downloads.value.isEmpty()) kotlinx.coroutines.delay(10) }
      val identity = com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity(5, "acct", "item", "ed1")

      assertEquals("legacy.mkv", manager.playableForJellyfinItem(identity)?.entity?.fileName)
      // The duplicate guard sees the legacy copy too, so a current edition id does not queue a second file.
      assertEquals("legacy.mkv", manager.entryForJellyfinItem(identity)?.entity?.fileName)
      assertEquals(null, manager.entryForJellyfinItem(identity.copy(itemId = "other")))
      assertEquals(null, manager.playableForJellyfinItem(identity.copy(itemId = "other")))
      assertEquals(null, manager.playableForJellyfinItem(identity.copy(accountId = "someone")))

      dao.insert(row("exact.mkv", "ed1"))
      withTimeout(5_000) { while (manager.downloads.value.size < 2) kotlinx.coroutines.delay(10) }
      assertEquals("exact.mkv", manager.playableForJellyfinItem(identity)?.entity?.fileName)
    }
}
