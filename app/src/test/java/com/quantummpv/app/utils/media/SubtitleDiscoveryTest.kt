package com.quantummpv.app.utils.media

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

class SubtitleDiscoveryTest {
  @get:Rule
  val temp = TemporaryFolder()

  private fun touch(
    root: File,
    path: String,
  ) = File(root, path).apply {
    parentFile!!.mkdirs()
    writeText("")
  }

  private fun findLocal(
    root: File,
    video: String,
    excluded: Path? = null,
  ): List<String> =
    runBlocking {
      SubtitleDiscovery
        .find(root.path, video, File(root, video).path, isCurrent = { true }) { path, limit, shouldContinue ->
          SubtitleDiscovery.listLocalDirectory(path, limit, shouldContinue, excluded)
        }.map { File(it.path).relativeTo(root).invariantSeparatorsPath }
    }

  /** Synthetic tree: every directory holds [width] subdirectories plus one matching subtitle. */
  private fun findSynthetic(width: Int): Triple<List<String>, Int, List<SubtitleDiscovery.Entry>> {
    val listed = mutableListOf<String>()
    var served = 0
    val result =
      runBlocking {
        SubtitleDiscovery.find("/r", "v.mkv", isCurrent = { true }) { path, limit, _ ->
          listed += path
          val entries =
            (0 until width).map { SubtitleDiscovery.Entry("d$it", "$path/d$it", isDirectory = true) } +
              SubtitleDiscovery.Entry("v.srt", "$path/v.srt", isDirectory = false)
          val page = entries.take(limit)
          served += page.size
          SubtitleDiscovery.Listing(page, complete = entries.size <= limit)
        }
      }
    return Triple(listed, served, result)
  }

  private fun depth(path: String) = path.count { it == '/' } - 1

  @Test
  fun `finds matching and language tracks up to two folders below the video`() {
    val root = temp.newFolder("Movie")
    touch(root, "Movie.2020.mkv")
    touch(root, "Movie.2020.en.srt")
    touch(root, "Subs/Movie.2020.fr.srt")
    touch(root, "Subs/English.srt")
    touch(root, "a/b/Movie.2020.de.srt")
    touch(root, "a/b/c/Movie.2020.es.srt")

    assertEquals(
      listOf("a/b/Movie.2020.de.srt", "Movie.2020.en.srt", "Subs/Movie.2020.fr.srt", "Subs/English.srt"),
      findLocal(root, "Movie.2020.mkv"),
    )
  }

  @Test
  fun `numbered tracks beside the video still load unless they belong to a sequel there`() {
    val root = temp.newFolder("Film")
    touch(root, "Movie.mkv")
    touch(root, "Movie.1.srt")
    touch(root, "Movie 2.eng.srt")
    assertEquals(listOf("Movie 2.eng.srt", "Movie.1.srt"), findLocal(root, "Movie.mkv").sorted())

    touch(root, "Movie 2.mkv")
    assertEquals(listOf("Movie.1.srt"), findLocal(root, "Movie.mkv"))
  }

  @Test
  fun `ignores unrelated names, other episodes and ambiguous folders`() {
    val root = temp.newFolder("Show")
    touch(root, "Show.S01E02.mkv")
    touch(root, "Show.S01E02.en.srt")
    touch(root, "Show.S01E03.srt")
    touch(root, "Other.Movie.srt")
    touch(root, "readme.txt")
    touch(root, "Subs/notes.txt")
    touch(root, "Season 2/Show.S01E02.srt")
    touch(root, "Extras/Bonus.mkv")
    touch(root, "Extras/English.srt")

    assertEquals(listOf("Show.S01E02.en.srt"), findLocal(root, "Show.S01E02.mkv"))
  }

  @Test
  fun `depth limit is enforced`() {
    val (listed, _, result) = findSynthetic(width = 1)
    assertTrue(listed.all { depth(it) <= SubtitleDiscovery.MAX_DEPTH })
    assertEquals(SubtitleDiscovery.MAX_DEPTH + 1, result.size)
  }

  @Test
  fun `directory limit is enforced`() {
    val (listed, _, _) = findSynthetic(width = 10)
    assertEquals(SubtitleDiscovery.MAX_DIRECTORIES, listed.size)
  }

  @Test
  fun `entry limit is enforced`() {
    val (listed, served, _) = findSynthetic(width = 300)
    assertEquals(SubtitleDiscovery.MAX_ENTRIES, served)
    assertTrue(listed.size < SubtitleDiscovery.MAX_DIRECTORIES)
  }

  @Test
  fun `symlinks out of the video folder are not followed`() {
    val outside = temp.newFolder("outside")
    touch(outside, "Movie.en.srt")
    val target = touch(outside, "Movie.fr.srt")
    val root = temp.newFolder("Movie")
    touch(root, "Movie.mkv")
    val linked =
      runCatching {
        Files.createSymbolicLink(File(root, "Subs").toPath(), outside.toPath())
        Files.createSymbolicLink(File(root, "Movie.fr.srt").toPath(), target.toPath())
      }.isSuccess
    assumeTrue("symlinks unsupported here", linked)

    assertEquals(emptyList<String>(), findLocal(root, "Movie.mkv"))
  }

  @Test
  fun `excluded secure directory is never entered`() {
    val root = temp.newFolder("files")
    touch(root, "Movie.mkv")
    touch(root, "secure_media/Movie.en.srt")

    assertEquals(emptyList<String>(), findLocal(root, "Movie.mkv", File(root, "secure_media").toPath().toRealPath()))
    assertEquals(listOf("secure_media/Movie.en.srt"), findLocal(root, "Movie.mkv"))
  }
}
