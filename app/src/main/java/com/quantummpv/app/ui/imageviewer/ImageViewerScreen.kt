/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.imageviewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.presentation.Screen
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.utils.LocalBackStack
import com.quantummpv.app.ui.utils.popSafely
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

/** Local images from a file browser folder, swiped through and pinch-zoomed (mpvRx image viewer, local files only). */
@Serializable
data class ImageViewerScreen(
  val paths: List<String>,
  val startIndex: Int,
) : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, (paths.size - 1).coerceAtLeast(0))) { paths.size }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
      HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
        ZoomableImage(paths[page])
      }
      TopAppBar(
        title = { Text(paths.getOrNull(pager.currentPage)?.substringAfterLast('/').orEmpty(), maxLines = 1) },
        navigationIcon = {
          IconButton(onClick = { backStack.popSafely() }) {
            Icon(Icons.RoundedFilled.ArrowBack, contentDescription = stringResource(R.string.back))
          }
        },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Black.copy(alpha = 0.4f),
            titleContentColor = Color.White,
            navigationIconContentColor = Color.White,
          ),
      )
    }
  }
}

@Composable
private fun ZoomableImage(path: String) {
  val maxSide = with(LocalDensity.current) { (LocalConfiguration.current.screenHeightDp.dp.toPx() * 2).toInt() }
  // Null while decoding; a failed decode ends as a message, never an endless spinner.
  val result by produceState<Result<Bitmap>?>(null, path) {
    value = withContext(Dispatchers.IO) { decodeImage(File(path), maxSide) }?.let { Result.success(it) } ?: Result.failure(java.io.IOException())
  }
  var scale by remember { mutableFloatStateOf(1f) }
  var offset by remember { mutableStateOf(Offset.Zero) }
  // Panning only while zoomed in, so a plain swipe still moves to the next image.
  val transform =
    rememberTransformableState { zoom, pan, _ ->
      scale = (scale * zoom).coerceIn(1f, 8f)
      offset = if (scale > 1f) offset + pan else Offset.Zero
    }
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val image = result?.getOrNull()
    if (result == null) {
      CircularProgressIndicator()
    } else if (image == null) {
      Text(stringResource(R.string.image_viewer_unreadable), color = Color.White)
    } else {
      Image(
        bitmap = image.asImageBitmap(),
        contentDescription = path.substringAfterLast('/'),
        contentScale = ContentScale.Fit,
        modifier =
          Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
              detectTapGestures(onDoubleTap = {
                scale = if (scale > 1f) 1f else 2.5f
                offset = Offset.Zero
              })
            }.transformable(transform, canPan = { scale > 1f })
            .graphicsLayer {
              scaleX = scale
              scaleY = scale
              translationX = offset.x
              translationY = offset.y
            },
      )
    }
  }
}

/** Decodes [file] with power-of-two downsampling so its longer side is at most about [maxSide] pixels. */
internal fun decodeImage(
  file: File,
  maxSide: Int,
): Bitmap? =
  runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val bitmap =
      BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) })
        ?: return null
    // Camera photos record their rotation and mirroring in EXIF; BitmapFactory ignores it.
    val orientation =
      runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = exifMatrix(orientation) ?: return bitmap
    Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also { if (it !== bitmap) bitmap.recycle() }
  }.getOrNull()

/** The transform that shows an image the way its EXIF [orientation] says, or null when none is needed. */
internal fun exifMatrix(orientation: Int): Matrix? =
  Matrix().apply {
    when (orientation) {
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
      ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
      ExifInterface.ORIENTATION_TRANSPOSE -> {
        postRotate(90f)
        postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
      ExifInterface.ORIENTATION_TRANSVERSE -> {
        postRotate(270f)
        postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
      else -> return null
    }
  }

internal fun sampleSize(
  width: Int,
  height: Int,
  maxSide: Int,
): Int {
  var sample = 1
  while (maxOf(width, height) / (sample * 2) >= maxSide.coerceAtLeast(1)) sample *= 2
  return sample
}
