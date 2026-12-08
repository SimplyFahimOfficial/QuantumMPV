package com.quantummpv.app.ui.imageviewer

import com.quantummpv.app.domain.media.LocalImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class ImageViewerTest {
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun largePicturesAreDecodedAtAboutTheScreenSize() {
    assertEquals(1, sampleSize(1000, 800, 2000))
    assertEquals(2, sampleSize(4000, 3000, 2000))
    assertEquals(4, sampleSize(8000, 6000, 2000))
    assertEquals(1, sampleSize(3999, 100, 2000))
  }

  @Test
  fun exifRotationsAndMirrorsGetATransformAndNormalGetsNone() {
    assertEquals(null, exifMatrix(android.media.ExifInterface.ORIENTATION_NORMAL))
    assertEquals(null, exifMatrix(android.media.ExifInterface.ORIENTATION_UNDEFINED))
    val points = floatArrayOf(1f, 0f)
    requireNotNull(exifMatrix(android.media.ExifInterface.ORIENTATION_ROTATE_90)).mapPoints(points)
    assertEquals(0f, points[0], 1e-4f)
    assertEquals(1f, points[1], 1e-4f)
    val mirrored = floatArrayOf(1f, 0f)
    requireNotNull(exifMatrix(android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL)).mapPoints(mirrored)
    assertEquals(-1f, mirrored[0], 1e-4f)
  }

  @Test
  fun onlyPicturesInTheFolderItselfAreListedAsImages() {
    File(folder.root, "a.JPG").writeText("x")
    File(folder.root, "b.png").writeText("x")
    File(folder.root, "clip.mp4").writeText("x")
    File(folder.root, ".hidden.png").writeText("x")
    File(folder.root, "sub").mkdir()
    File(folder.root, "sub/c.png").writeText("x")
    val images = LocalImages.inFolder(folder.root)
    assertEquals(setOf("a.JPG", "b.png"), images.map { it.displayName }.toSet())
    assertTrue(images.all(LocalImages::isImage))
  }
}

class FoldersHoldingTest {
  @get:org.junit.Rule val folder = TemporaryFolder()

  @Test
  fun foldersWithPicturesUpToTheDepthLimitAreFoundAndOthersAreNot() {
    File(folder.root, "photos").mkdirs()
    File(folder.root, "photos/a.jpg").writeText("x")
    File(folder.root, "deep/one/two").mkdirs()
    File(folder.root, "deep/one/two/b.png").writeText("x")
    File(folder.root, "deeper/1/2/3").mkdirs()
    File(folder.root, "deeper/1/2/3/c.png").writeText("x")
    File(folder.root, "docs").mkdirs()
    File(folder.root, "docs/x.txt").writeText("x")
    File(folder.root, ".hidden").mkdirs()
    File(folder.root, ".hidden/d.jpg").writeText("x")
    val found = com.quantummpv.app.domain.media.foldersHolding(folder.root, LocalImages::isImageFile).map { it.name }.toSet()
    assertEquals(setOf("photos", "deep"), found)
  }
}
