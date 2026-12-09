/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.lyrics

import com.quantummpv.app.domain.lyrics.Lyrics
import com.quantummpv.app.domain.lyrics.LyricsSourceType
import com.quantummpv.app.network.SharedHttpClient
import com.quantummpv.app.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Lyrics from LRC.red and Better Lyrics, asked only after LRCLIB has nothing and only when the user turned on "More
 * lyrics sources" (mpvRx 3.3 providers, a safe subset). Each lookup sends the track's title and artist to that
 * service. Both hosts are fixed HTTPS, nothing is followed to another host, responses are size-capped, and the TTML
 * parser refuses DOCTYPEs. Providers that need scraped pages, session tokens or URLs named by the response (Genius,
 * Musixmatch, YouTube, Megalobiz, Binimum) are not ported.
 */
class ExtraLyricsProviders {
  private val client by lazy {
    SharedHttpClient.derive {
      callTimeout(8, TimeUnit.SECONDS)
      connectTimeout(4, TimeUnit.SECONDS)
      followRedirects(false)
      followSslRedirects(false)
    }
  }

  private val json = Json { ignoreUnknownKeys = true }

  suspend fun fetch(
    refs: List<TrackRef>,
    durationSeconds: Int,
  ): Lyrics? =
    withContext(Dispatchers.IO) {
      for (ref in refs.filter { it.title.isNotBlank() }.distinct().take(MAX_REFS)) {
        betterLyrics(ref, durationSeconds)?.let { return@withContext it }
        lrcRed(ref, durationSeconds)?.let { return@withContext it }
      }
      null
    }

  private suspend fun betterLyrics(
    ref: TrackRef,
    durationSeconds: Int,
  ): Lyrics? {
    val url =
      "https://api.betterlyrics.org/getLyrics".toHttpUrl().newBuilder()
        .addQueryParameter("s", ref.title)
        .addQueryParameter("a", ref.artist)
        .apply { if (durationSeconds > 0) addQueryParameter("d", durationSeconds.toString()) }
        .build()
        .toString()
    val body = get(url) ?: return null
    // The answer is JSON with the TTML in it, or the TTML itself.
    val ttml =
      (runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject)
        ?.get("ttml")
        ?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        ?: body
    return toLyrics(ttml)
  }

  private suspend fun lrcRed(
    ref: TrackRef,
    durationSeconds: Int,
  ): Lyrics? {
    val search = "https://lrc.red/search.json".toHttpUrl().newBuilder().addQueryParameter("q", "${ref.title} ${ref.artist}".trim()).build().toString()
    val hits = get(search)?.let { runCatching { json.decodeFromString<LrcRedSearch>(it) }.getOrNull() }?.hits.orEmpty()
    val isrc =
      hits
        .firstOrNull {
          it.isrc?.uppercase(Locale.ROOT)?.matches(ISRC) == true &&
            LyricsTrackMatcher.matches(ref, it.title, it.artist, durationSeconds, it.duration ?: 0.0)
        }?.isrc?.uppercase(Locale.ROOT) ?: return null
    // The ISRC was checked against its shape, so the document URL cannot be steered to another path or host.
    return get("https://lrc.red/s/$isrc.ttml")?.let(::toLyrics)
  }

  private fun toLyrics(ttml: String): Lyrics? {
    if (!TtmlLyrics.looksLike(ttml)) return null
    val lines = TtmlLyrics.parse(ttml)?.takeIf { l -> l.any { it.line.isNotBlank() } } ?: return null
    val sorted = lines.sortedBy { it.time }
    return Lyrics(plain = sorted.map { it.line }, synced = sorted, areFromRemote = true, sourceType = LyricsSourceType.ONLINE)
      .takeIf { it.isValid() }
  }

  private suspend fun get(url: String): String? =
    try {
      val request = Request.Builder().url(url).header("User-Agent", "QuantumMPV").get().build()
      client.newCall(request).awaitResponse().use { response ->
        val body = response.body
        val source = body.source()
        // A miss (404) and an outage look the same to the caller: nothing to show.
        if (!response.isSuccessful || body.contentLength() > MAX_BODY || source.request(MAX_BODY + 1)) null else body.string().takeIf { it.isNotBlank() }
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (_: Exception) {
      // Messages can carry the query text; log nothing.
      null
    }

  @Serializable
  private data class LrcRedSearch(
    val hits: List<LrcRedHit>? = null,
  )

  @Serializable
  private data class LrcRedHit(
    val isrc: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val duration: Double? = null,
  )

  private companion object {
    const val MAX_REFS = 2
    const val MAX_BODY = 2L * 1024 * 1024
    val ISRC = Regex("[A-Z]{2}[A-Z0-9]{3}\\d{7}")
  }
}
