/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.artwork

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.quantummpv.app.data.lyrics.LyricsTrackMatcher
import com.quantummpv.app.data.lyrics.TrackRef
import com.quantummpv.app.network.SharedHttpClient
import com.quantummpv.app.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * A cover from Apple's public iTunes Search API for a track that has none of its own (mpvRx 3.3 artwork, the
 * keyless part). Opt-in: each lookup sends the title, artist and album to Apple. Covers and misses are cached on disk
 * so a track is asked about once a week. Spotify, Tidal and Apple Music's motion covers need scraped tokens or
 * private endpoints and are not ported.
 */
class OnlineCoverArt(
  context: Context,
) {
  private val directory = File(context.applicationContext.cacheDir, "online-cover-art")
  private val json = Json { ignoreUnknownKeys = true }
  private val http by lazy {
    SharedHttpClient.derive {
      cookieJar(CookieJar.NO_COOKIES)
      followRedirects(false)
      followSslRedirects(false)
      callTimeout(20, TimeUnit.SECONDS)
    }
  }

  /** The cover decoded to at most [maxDimension] px, or null when Apple has none for this track. */
  suspend fun cover(
    title: String,
    artist: String,
    album: String?,
    maxDimension: Int,
  ): Bitmap? =
    withContext(Dispatchers.IO) {
      if (title.isBlank() || artist.isBlank()) return@withContext null
      val name = digest("$artist|$title|${album.orEmpty()}")
      val file = File(directory, "$name.jpg")
      val miss = File(directory, "$name.miss")
      if (file.isFile && file.length() > 0) return@withContext decode(file, maxDimension)
      if (miss.isFile && System.currentTimeMillis() - miss.lastModified() < MISS_TTL_MS) return@withContext null
      val bytes =
        try {
          search(title, artist, album)?.let { download(it) }
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (_: Exception) {
          // Transient (offline, rate limit): ask again next time rather than recording a miss.
          return@withContext null
        }
      directory.mkdirs()
      // Misses count toward the bound too, so a library Apple knows nothing about cannot grow the cache.
      trim()
      if (bytes == null) {
        miss.writeBytes(ByteArray(0))
        return@withContext null
      }
      file.writeBytes(bytes)
      decode(file, maxDimension)
    }

  private suspend fun search(
    title: String,
    artist: String,
    album: String?,
  ): String? {
    val url =
      "https://itunes.apple.com/search".toHttpUrl().newBuilder()
        .addQueryParameter("term", listOfNotNull(artist, title, album?.takeIf { it.isNotBlank() }).joinToString(" "))
        .addQueryParameter("entity", "song")
        .addQueryParameter("limit", "10")
        .build()
    val body =
      http.newCall(Request.Builder().url(url).header("User-Agent", "QuantumMPV").build()).awaitResponse().use { response ->
        // An error is a failed request, not "no cover": cover() then asks again next time instead of caching a miss.
        if (!response.isSuccessful) throw java.io.IOException("iTunes Search HTTP ${response.code}")
        readCapped(response.body, MAX_JSON_BYTES)
      } ?: return null
    val results = json.decodeFromString<Search>(String(body)).results.orEmpty()
    val ref = TrackRef(title, artist)
    return results
      .firstOrNull { LyricsTrackMatcher.matches(ref, it.trackName, it.artistName) }
      ?.artworkUrl100
      ?.let(::itunesCoverUrl)
  }

  private suspend fun download(url: String): ByteArray? =
    http.newCall(Request.Builder().url(url).header("User-Agent", "QuantumMPV").build()).awaitResponse().use { response ->
      when {
        response.isSuccessful -> readCapped(response.body, MAX_IMAGE_BYTES)
        response.code == 404 || response.code == 403 -> null
        else -> throw java.io.IOException("Cover download HTTP ${response.code}")
      }
    }

  private fun readCapped(
    body: okhttp3.ResponseBody,
    limit: Long,
  ): ByteArray? {
    val source = body.source()
    // Over the cap is an anomaly to retry later, like an HTTP error, not a definite "no cover".
    if (body.contentLength() > limit || source.request(limit + 1)) throw java.io.IOException("Response over $limit bytes")
    return source.readByteArray()
  }

  private fun decode(
    file: File,
    maxDimension: Int,
  ): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
  }

  /** Keeps the cache to the newest [MAX_FILES] files. */
  private fun trim() {
    val files = directory.listFiles()?.sortedBy { it.lastModified() } ?: return
    files.take((files.size - MAX_FILES).coerceAtLeast(0)).forEach { it.delete() }
  }

  private fun digest(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

  @Serializable
  private data class Search(
    val results: List<Hit>? = null,
  )

  @Serializable
  private data class Hit(
    val trackName: String? = null,
    val artistName: String? = null,
    val artworkUrl100: String? = null,
  )

  private companion object {
    const val MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_JSON_BYTES = 512L * 1024
    const val MAX_IMAGE_BYTES = 6L * 1024 * 1024
    const val MAX_FILES = 200
  }
}

/** The 1200 px cover for an iTunes `artworkUrl100`, only if it is HTTPS on Apple's image host. */
internal fun itunesCoverUrl(artworkUrl100: String): String? {
  val url = runCatching { artworkUrl100.toHttpUrl() }.getOrNull() ?: return null
  if (url.scheme != "https" || !(url.host == "mzstatic.com" || url.host.endsWith(".mzstatic.com"))) return null
  return url.toString().replace(Regex("/\\d+x\\d+(bb)?\\.(jpg|png)$"), "/1200x1200bb.jpg")
}
