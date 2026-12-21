/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.repository

import com.quantummpv.app.ui.player.SkipMarkerResolver
import com.quantummpv.app.ui.player.SkipSegmentType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SkipDbSegmentsTest {
  private val requests = mutableListOf<HttpUrl>()

  private fun repository(
    code: Int,
    body: String,
  ): IntroDbRepository {
    val client =
      OkHttpClient
        .Builder()
        .addInterceptor(
          Interceptor { chain ->
            requests += chain.request().url
            Response
              .Builder()
              .request(chain.request())
              .protocol(Protocol.HTTP_1_1)
              .code(code)
              .message("test")
              .body(body.toResponseBody("application/json".toMediaType()))
              .build()
          },
        ).build()
    return IntroDbRepository(client, Json { isLenient = true; ignoreUnknownKeys = true })
  }

  @Test
  fun skipDbSegmentsNormalizeMillisecondsAndFilterUnusableEntries() {
    val body =
      """
      {
        "imdb_id": "tt1234567",
        "segments": {
          "intro": {"start_ms": 61000, "end_ms": 91000, "match": "exact"},
          "recap": {"start_ms": 0, "end_ms": 40000, "match": "adjusted"},
          "outro": {"start_ms": 2700000, "end_ms": null, "match": "adjusted"},
          "preview": {"start_ms": 0, "end_ms": 0, "match": "none"},
          "credits": {"start_ms": 100000, "end_ms": 200000, "match": "out-of-range"}
        },
        "intro_length_estimate_ms": 30000
      }
      """.trimIndent()

    val segments =
      runBlocking {
        repository(200, body).getSkipDbSegments(
          imdbId = "tt1234567",
          season = 2,
          episode = 5,
          durationSeconds = 2760,
        )
      }.getOrThrow()

    val url = requests.single()
    assertEquals("api.skipdb.tv", url.host)
    assertEquals("/api/segments", url.encodedPath)
    assertEquals("tt1234567", url.queryParameter("imdb_id"))
    assertEquals("2", url.queryParameter("season"))
    assertEquals("5", url.queryParameter("episode"))
    assertEquals("2760", url.queryParameter("duration"))
    assertEquals("conservative", url.queryParameter("adjust"))

    assertEquals(listOf("intro", "recap", "outro"), segments.map { it.segmentType })
    assertEquals(61.0, segments[0].startSecondsOrNull!!, 1e-9)
    assertEquals(91.0, segments[0].endSecondsOrNull!!, 1e-9)
    assertEquals(0.0, segments[1].startSecondsOrNull!!, 1e-9)
    assertEquals(40.0, segments[1].endSecondsOrNull!!, 1e-9)
    assertEquals(2700.0, segments[2].startSecondsOrNull!!, 1e-9)
    assertEquals(2760.0, segments[2].endSecondsOrNull!!, 1e-9)

    val markerTypes =
      segments.map {
        SkipMarkerResolver.resolveProviderSegment(
          segmentType = it.segmentType,
          startSeconds = it.startSecondsOrNull,
          endSeconds = it.endSecondsOrNull,
          durationSeconds = 2760.0,
          source = "skipdb",
        )?.type
      }
    assertEquals(listOf(SkipSegmentType.INTRO, SkipSegmentType.RECAP, SkipSegmentType.OUTRO), markerTypes)
  }

  @Test
  fun movieLookupOmitsSeasonAndEpisodeAnd404YieldsNoSegments() {
    val segments =
      runBlocking {
        repository(404, "").getSkipDbSegments(imdbId = "tt1234567", durationSeconds = 5400)
      }.getOrThrow()

    assertEquals(emptyList<String>(), segments.map { it.segmentType })
    val url = requests.single()
    assertNull(url.queryParameter("season"))
    assertNull(url.queryParameter("episode"))
    assertEquals("5400", url.queryParameter("duration"))
  }
}
