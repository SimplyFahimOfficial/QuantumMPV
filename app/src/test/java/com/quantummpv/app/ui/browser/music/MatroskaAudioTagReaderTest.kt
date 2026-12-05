package com.quantummpv.app.ui.browser.music

import android.content.Context
import android.net.Uri
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Matroska tags that Android's MediaStore does not read (mpvRx 64e2333f). */
class MatroskaAudioTagReaderTest {
  private val context = mockk<Context>(relaxed = true)
  private val uri = mockk<Uri>(relaxed = true)

  private fun element(
    id: Long,
    vararg payload: ByteArray,
  ): ByteArray {
    val body = payload.fold(ByteArray(0)) { all, part -> all + part }
    val idBytes = generateSequence(id) { it ushr 8 }.takeWhile { it != 0L }.map { it.toByte() }.toList().reversed().toByteArray()
    // An eight-byte size, valid for any payload.
    val size = ByteArray(8) { index -> if (index == 0) 0x01 else (body.size.toLong() ushr (8 * (7 - index))).toByte() }
    return idBytes + size + body
  }

  private fun text(
    id: Long,
    value: String,
  ) = element(id, value.toByteArray())

  private fun simpleTag(
    name: String,
    value: String,
  ) = element(0x67C8, text(0x45A3, name), text(0x4487, value))

  private fun tag(
    targetType: Int,
    vararg simpleTags: ByteArray,
  ) = element(0x7373, element(0x63C0, element(0x68CA, byteArrayOf(targetType.toByte()))), *simpleTags)

  private fun matroska(vararg segmentChildren: ByteArray) =
    element(0x1A45DFA3, text(0x4282, "matroska")) + element(0x18538067, *segmentChildren)

  private fun read(
    bytes: ByteArray,
    name: String = "song.mka",
  ): MatroskaAudioTags? {
    val dir = Files.createTempDirectory("mka").toFile()
    try {
      val file = File(dir, name).apply { writeBytes(bytes) }
      return MatroskaAudioTagReader.read(context, uri, file.path)
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun readsTrackTagsAndPrefersThemOverAlbumLevelOnes() {
    val tags =
      read(
        matroska(
          element(0x1549A966, text(0x7BA9, "Segment title")),
          element(
            0x1254C367,
            tag(50, simpleTag("TITLE", "The Album"), simpleTag("ARTIST", "Album Artist"), simpleTag("DATE_RELEASED", "2019-04-01")),
            tag(30, simpleTag("title", "Track Nine"), simpleTag("ARTIST", "Track Artist"), simpleTag("PART_NUMBER", "9/12")),
            tag(50, simpleTag("ALBUM", "The Album")),
          ),
        ),
      )!!
    assertEquals("Track Nine", tags.title)
    assertEquals("Track Artist", tags.artist)
    assertEquals("The Album", tags.album)
    assertEquals(9, tags.trackNumber)
    assertEquals(2019, tags.year)
  }

  @Test
  fun fallsBackToTheSegmentTitleWhenThereAreNoTags() {
    assertEquals("Only a title", read(matroska(element(0x1549A966, text(0x7BA9, "Only a title"))))?.title)
  }

  @Test
  fun findsTagsStoredAfterTheAudioThroughTheSeekHead() {
    val info = element(0x1549A966, text(0x7BA9, "Seek"))
    val tagsElement = element(0x1254C367, tag(30, simpleTag("ARTIST", "Late Artist")))
    // A live-muxed cluster has no size, so walking the segment element by element stops here.
    val unsizedCluster = byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75, 0x01, -1, -1, -1, -1, -1, -1, -1) + ByteArray(64)

    fun seekHead(tagsPosition: Long) =
      element(
        0x114D9B74,
        element(
          0x4DBB,
          element(0x53AB, byteArrayOf(0x12, 0x54, 0xC3.toByte(), 0x67)),
          element(0x53AC, ByteArray(8) { (tagsPosition ushr (8 * (7 - it))).toByte() }),
        ),
      )
    // Seek positions count from the start of the segment's data; the SeekHead's own size is fixed.
    val tagsPosition = (seekHead(0).size + info.size + unsizedCluster.size).toLong()

    assertEquals("Late Artist", read(matroska(seekHead(tagsPosition), info, unsizedCluster, tagsElement))?.artist)
    // Without the SeekHead the same file only yields its title.
    val withoutSeekHead = read(matroska(info, unsizedCluster, tagsElement))
    assertEquals("Seek", withoutSeekHead?.title)
    assertNull(withoutSeekHead?.artist)
  }

  @Test
  fun rejectsFilesThatAreNotMatroska() {
    assertNull(read(ByteArray(64) { 0x41 }))
    assertNull(read(matroska(element(0x1549A966, text(0x7BA9, "x"))), name = "song.mp3"))
    assertNull(read(ByteArray(4)))
    // A truncated element must not throw.
    assertNull(read(matroska(element(0x1254C367, tag(30, simpleTag("ARTIST", "A")))).copyOf(40)))
  }

  @Test
  fun capsTheNumberOfSimpleTagsCollected() {
    val filler = Array(600) { simpleTag("COMMENT", "c$it") }
    val tags = read(matroska(element(0x1254C367, tag(30, simpleTag("TITLE", "First"), *filler, simpleTag("ARTIST", "Too late")))))
    assertEquals("First", tags?.title)
    assertNull(tags?.artist)
  }

  @Test
  fun stopsWhenTheElementBudgetRunsOut() {
    // Empty two-byte EBML Void elements (0xEC 0x80); a crafted file can repeat them to make the scan walk the whole file.
    fun voids(count: Int) = ByteArray(count * 2) { if (it % 2 == 0) 0xEC.toByte() else 0x80.toByte() }

    fun file(voidCount: Int) =
      matroska(
        element(0x1549A966, text(0x7BA9, "T")),
        element(0x1254C367, voids(voidCount), tag(30, simpleTag("ARTIST", "A"))),
      )
    assertEquals("A", read(file(10))?.artist)
    val exhausted = read(file(70_000))
    assertEquals("T", exhausted?.title)
    assertNull(exhausted?.artist)
  }

  @Test
  fun hugeDeclaredSizesOverASmallFileTerminate() {
    // Eight-byte sizes of 2^55 - 1, far past the end of the file (but not the "unknown" value).
    val hugeSize = byteArrayOf(0x01) + ByteArray(7) { -1 }.also { it[0] = 0x7F }
    val segment = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67) + hugeSize
    val tagsHeader = byteArrayOf(0x12, 0x54, 0xC3.toByte(), 0x67) + hugeSize
    val bytes = element(0x1A45DFA3, text(0x4282, "matroska")) + segment + tagsHeader + tag(30, simpleTag("ARTIST", "A"))
    assertEquals("A", read(bytes)?.artist)
  }

  @Test
  fun recognisesMatroskaByExtensionOrMimeType() {
    assertTrue(MatroskaAudioTagReader.isMatroska("/music/a.MKA"))
    assertTrue(MatroskaAudioTagReader.isMatroska("content://x/1", "audio/x-matroska"))
    assertFalse(MatroskaAudioTagReader.isMatroska("/music/a.flac"))
    assertFalse(MatroskaAudioTagReader.isMatroska(null))
  }
}
