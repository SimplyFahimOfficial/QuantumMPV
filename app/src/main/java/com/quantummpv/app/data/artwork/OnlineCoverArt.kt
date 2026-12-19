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
  private val cache = CoverCache(File(context.applicationContext.cacheDir, "online-cover-art"))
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
      when (val cached = cache.read(name)) {
        is CoverCache.Entry.Hit -> return@withContext decode(cached.file, maxDimension)
        CoverCache.Entry.Miss -> return@withContext null
        CoverCache.Entry.Absent -> Unit
      }
      val bytes =
        try {
          search(title, artist, album)?.let { download(it) }
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (_: Exception) {
          // Transient (offline, rate limit): ask again next time rather than recording a miss.
          return@withContext null
        }
      // Bytes that do not decode (a CDN placeholder or error page with status 200) are neither cached nor shown, so the
      // next play asks again. A cache that cannot be written still shows this cover; it is asked again next time.
      val bitmap = bytes?.let { decodeBytes(it, maxDimension) }
      if (bytes == null || bitmap != null) cache.store(name, bytes)
      bitmap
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
      }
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
        // The search named this image; 404/403 means Apple removed or restricted it, a miss that expires in seven days.
        response.code == 404 || response.code == 403 -> null
        else -> throw java.io.IOException("Cover download HTTP ${response.code}")
      }
    }

  private fun readCapped(
    body: okhttp3.ResponseBody,
    limit: Long,
  ): ByteArray {
    val source = body.source()
    // Over the cap is an anomaly to retry later, like an HTTP error, not a definite "no cover".
    if (body.contentLength() > limit || source.request(limit + 1)) throw java.io.IOException("Response over $limit bytes")
    return source.readByteArray()
  }

  private fun decode(
    file: File,
    maxDimension: Int,
  ): Bitmap? = decodeBytes(runCatching { file.readBytes() }.getOrNull() ?: return null, maxDimension)

  private fun decodeBytes(
    bytes: ByteArray,
    maxDimension: Int,
  ): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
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
    const val MAX_JSON_BYTES = 512L * 1024
    const val MAX_IMAGE_BYTES = 6L * 1024 * 1024
  }
}

/**
 * Covers (`name.jpg`) and misses (`name.miss`) on disk. Both expire after [ttlMs] and together never exceed
 * [maxFiles]. Every filesystem failure is a cache miss, never an exception: the cache is an optimisation.
 */
internal class CoverCache(
  private val directory: File,
  private val maxFiles: Int = 200,
  private val ttlMs: Long = 7L * 24 * 60 * 60 * 1000,
  private val now: () -> Long = System::currentTimeMillis,
) {
  sealed interface Entry {
    data class Hit(
      val file: File,
    ) : Entry

    data object Miss : Entry

    data object Absent : Entry
  }

  // One lock per cache: a read, a trim and a rename never interleave (the directory is shared by every caller).
  private val lock = Any()

  fun read(name: String): Entry =
    synchronized(lock) { readLocked(name) }

  fun store(
    name: String,
    bytes: ByteArray?,
  ): File? = synchronized(lock) { storeLocked(name, bytes) }

  private fun readLocked(name: String): Entry =
    runCatching {
      val hit = File(directory, "$name.jpg")
      val miss = File(directory, "$name.miss")
      when {
        hit.isFile && hit.length() > 0 && fresh(hit) -> Entry.Hit(hit)
        miss.isFile && fresh(miss) -> Entry.Miss
        else -> {
          hit.delete()
          miss.delete()
          Entry.Absent
        }
      }
    }.getOrDefault(Entry.Absent)

  /** Records a cover, or a miss when [bytes] is null. Returns the cover's file, or null when nothing was written. */
  private fun storeLocked(
    name: String,
    bytes: ByteArray?,
  ): File? =
    runCatching {
      if (!directory.isDirectory && !directory.mkdirs()) return null
      trim()
      val target = File(directory, if (bytes == null) "$name.miss" else "$name.jpg")
      // Written beside and renamed, so a full volume never leaves a truncated cover that later reads as a hit.
      // Unique per write, so a concurrent store's trim cannot take this one away before the rename.
      val partial = File(directory, "$name.${System.nanoTime()}.part")
      partial.writeBytes(bytes ?: ByteArray(0))
      if (!partial.renameTo(target)) {
        partial.delete()
        return null
      }
      target.setLastModified(now())
      // A cover replaces an earlier miss for the same track, and the other way round.
      File(directory, if (bytes == null) "$name.jpg" else "$name.miss").delete()
      target.takeIf { bytes != null }
    }.getOrNull()

  /** Drops expired entries and leftovers, then the oldest until one more file fits under [maxFiles]. */
  private fun trim() {
    val files = directory.listFiles()?.toMutableList() ?: return
    // A partial is a leftover only once it is older than any write could take.
    files.removeAll { file ->
      val stale = if (file.name.endsWith(".part")) now() - file.lastModified() > PARTIAL_TTL_MS else !fresh(file)
      (stale || file.name.endsWith(".part")).also { if (stale) file.delete() }
    }
    files.sortBy { it.lastModified() }
    files.take((files.size - maxFiles + 1).coerceAtLeast(0)).forEach { it.delete() }
  }

  private fun fresh(file: File): Boolean = now() - file.lastModified() < ttlMs

  private companion object {
    const val PARTIAL_TTL_MS = 60_000L
  }
}

/** The 1200 px cover for an iTunes `artworkUrl100`, only if it is HTTPS on Apple's image host. */
internal fun itunesCoverUrl(artworkUrl100: String): String? {
  val url = runCatching { artworkUrl100.toHttpUrl() }.getOrNull() ?: return null
  if (url.scheme != "https" || !(url.host == "mzstatic.com" || url.host.endsWith(".mzstatic.com"))) return null
  return url.toString().replace(Regex("/\\d+x\\d+(bb)?\\.(jpg|png)$"), "/1200x1200bb.jpg")
}
