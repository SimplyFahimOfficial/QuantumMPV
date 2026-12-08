package com.quantummpv.app.domain.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class ZipMediaTest {
  @get:Rule val folder = TemporaryFolder()

  private fun zip(vararg names: String): File =
    File(folder.root, "my|clips%.zip").also { file ->
      ZipOutputStream(file.outputStream()).use { out ->
        names.forEach { name ->
          out.putNextEntry(ZipEntry(name))
          if (!name.endsWith("/")) out.write(byteArrayOf(1, 2, 3))
          out.closeEntry()
        }
      }
    }

  @Test
  fun onlyMediaWithSafeNamesIsListedAndNothingIsExtracted() {
    val archive = zip("b/movie.mkv", "a.mp4", "../escape.mp4", "x/../../up.mp4", "back\\slash.mp4", "song.mp3", "notes.txt", "dir/")
    val before = folder.root.list()!!.toSet()

    assertEquals(listOf("a.mp4", "b/movie.mkv"), ZipMedia.entries(archive, includeAudio = false).map { it.path.substringAfter("|/") })
    assertEquals(3, ZipMedia.entries(archive, includeAudio = true).size)
    assertEquals(before, folder.root.list()!!.toSet())
  }

  @Test
  fun thePlaybackUriEscapesTheArchivePathForMpv() {
    val archive = zip("a.mp4")
    val video = ZipMedia.entries(archive, includeAudio = false).single()
    assertEquals("archive://${folder.root.absolutePath}/my%7Cclips%25.zip|/a.mp4", video.path)
    assertTrue(ZipMedia.isPlaybackUri(video.path))
    assertEquals("my|clips%.zip", video.bucketDisplayName)
  }

  @Test
  fun anUnreadableArchiveListsNothing() {
    val broken = File(folder.root, "broken.zip").apply { writeText("not a zip") }
    assertEquals(emptyList<Any>(), ZipMedia.entries(broken, includeAudio = true))
    assertNull(ZipMedia.safeEntryName("/abs.mp4"))
    assertNull(ZipMedia.safeEntryName("a//b.mp4"))
  }
}
