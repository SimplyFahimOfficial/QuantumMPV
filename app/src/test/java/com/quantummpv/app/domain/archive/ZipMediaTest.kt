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
  fun historyRebuildsAnEntryWhileItsZipExists() {
    val archive = zip("b/movie.mkv")
    val uri = ZipMedia.playbackUri(archive, "b/movie.mkv")
    assertEquals(uri, ZipMedia.historyVideo(uri)?.path)
    assertNull(ZipMedia.historyVideo(ZipMedia.playbackUri(archive, "../x.mkv")))
    assertNull(ZipMedia.historyVideo("archive://nope"))
    archive.delete()
    assertNull(ZipMedia.historyVideo(uri))
  }

  @Test
  fun anUnreadableArchiveListsNothing() {
    val broken = File(folder.root, "broken.zip").apply { writeText("not a zip") }
    assertEquals(emptyList<Any>(), ZipMedia.entries(broken, includeAudio = true))
    assertNull(ZipMedia.safeEntryName("/abs.mp4"))
    assertNull(ZipMedia.safeEntryName("a//b.mp4"))
  }

  @Test
  fun duplicateNamesAreListedOnce() {
    val archive = File(folder.root, "dup.zip")
    // ZipOutputStream refuses duplicates, so the second copy is appended by hand: two local entries, two
    // central entries with one name, as a repaired archive has.
    ZipOutputStream(archive.outputStream()).use { out ->
      out.putNextEntry(ZipEntry("a.mp4")); out.write(1); out.closeEntry()
      out.putNextEntry(ZipEntry("b.mp4")); out.write(1); out.closeEntry()
    }
    val bytes = archive.readBytes()
    // Rename every "b.mp4" to "a.mp4" in place (same length), so both entries now share a name.
    val patched = String(bytes, Charsets.ISO_8859_1).replace("b.mp4", "a.mp4").toByteArray(Charsets.ISO_8859_1)
    archive.writeBytes(patched)
    assertEquals(listOf("a.mp4"), ZipMedia.entries(archive, includeAudio = false).map { it.displayName })
  }

  @Test
  fun anArchiveDeclaringAHugeCentralDirectoryIsRefusedBeforeOpening() {
    val archive = zip("a.mp4")
    assertTrue(ZipMedia.centralDirectoryWithinBounds(archive))
    val bytes = archive.readBytes()
    val eocd = (bytes.size - 22 downTo 0).first { bytes[it] == 0x50.toByte() && bytes[it + 1] == 0x4b.toByte() && bytes[it + 2] == 5.toByte() && bytes[it + 3] == 6.toByte() }
    // Declare 60,000 entries in 60 MB.
    bytes[eocd + 10] = 0x60.toByte(); bytes[eocd + 11] = 0xEA.toByte()
    bytes[eocd + 12] = 0; bytes[eocd + 13] = 0; bytes[eocd + 14] = 0x93.toByte(); bytes[eocd + 15] = 0x03
    archive.writeBytes(bytes)
    assertTrue(!ZipMedia.centralDirectoryWithinBounds(archive))
    assertEquals(emptyList<Any>(), ZipMedia.entries(archive, includeAudio = true))
  }

  @Test
  fun truncatedAndEmptyFilesAreRefused() {
    val archive = zip("a.mp4")
    val truncated = File(folder.root, "cut.zip").apply { writeBytes(archive.readBytes().copyOf(30)) }
    assertTrue(!ZipMedia.centralDirectoryWithinBounds(truncated))
    assertTrue(!ZipMedia.centralDirectoryWithinBounds(File(folder.root, "empty.zip").apply { writeBytes(ByteArray(0)) }))
  }

  @Test
  fun aSignatureInsideTheCommentIsNotTakenForTheRecord() {
    val archive = File(folder.root, "comment.zip")
    ZipOutputStream(archive.outputStream()).use { out ->
      // A fake end record in the comment that declares a huge directory.
      out.setComment("PK\u0005\u0006\u0000\u0000\u0000\u0000\u00ff\u00ff\u00ff\u00ff\u00ff\u00ff\u00ff\u00ff")
      out.putNextEntry(ZipEntry("a.mp4")); out.write(1); out.closeEntry()
    }
    assertTrue(ZipMedia.centralDirectoryWithinBounds(archive))
    assertEquals(listOf("a.mp4"), ZipMedia.entries(archive, includeAudio = false).map { it.displayName })
  }

  @Test
  fun aStoredEntryIsLocatedInPlaceAndACompressedOneIsNot() {
    val stored = "stored video bytes".toByteArray()
    val archive = folder.newFile("range.zip")
    ZipOutputStream(archive.outputStream()).use { out ->
      out.putNextEntry(ZipEntry("dir/clip.mp4").apply { setExtra(ByteArray(4)) })
      out.write("compressed".toByteArray())
      out.closeEntry()
      val crc = java.util.zip.CRC32().apply { update(stored) }
      out.putNextEntry(
        ZipEntry("dir/raw.mp4").apply {
          method = ZipEntry.STORED
          size = stored.size.toLong()
          compressedSize = stored.size.toLong()
          this.crc = crc.value
        },
      )
      out.write(stored)
      out.closeEntry()
    }
    val range = ZipMedia.storedEntryRange(archive, "dir/raw.mp4")!!
    val bytes = archive.readBytes().copyOfRange(range.first.toInt(), range.last.toInt() + 1)
    assertEquals(String(stored), String(bytes))
    assertNull(ZipMedia.storedEntryRange(archive, "dir/clip.mp4"))
    assertNull(ZipMedia.storedEntryRange(archive, "missing.mp4"))
    assertEquals(archive to "dir/raw.mp4", ZipMedia.parsePlaybackUri(ZipMedia.playbackUri(archive, "dir/raw.mp4")))
  }
}
