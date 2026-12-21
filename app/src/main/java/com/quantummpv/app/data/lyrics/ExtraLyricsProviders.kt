/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.lyrics

import com.quantummpv.app.domain.lyrics.Lyrics
import com.quantummpv.app.network.SharedHttpClient
import com.quantummpv.app.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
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
    return ExtraLyricsParser.betterLyricsToLyrics(body)
  }

  private suspend fun lrcRed(
    ref: TrackRef,
    durationSeconds: Int,
  ): Lyrics? {
    val search = "https://lrc.red/search.json".toHttpUrl().newBuilder().addQueryParameter("q", "${ref.title} ${ref.artist}".trim()).build().toString()
    val isrc = get(search)?.let { ExtraLyricsParser.lrcRedIsrc(it, ref, durationSeconds) } ?: return null
    // The ISRC was checked against its shape, so the document URL cannot be steered to another path or host.
    return get("https://lrc.red/s/$isrc.ttml")?.let(ExtraLyricsParser::toLyrics)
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

  private companion object {
    const val MAX_REFS = 2
    const val MAX_BODY = 2L * 1024 * 1024
  }
}
