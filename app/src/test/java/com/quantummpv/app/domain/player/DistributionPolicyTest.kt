package com.quantummpv.app.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DistributionPolicyTest {
  @Test
  fun restrictedProfileDisablesSideloadUpdaterYtdlpAndTorrentAndLimitsLyrics() {
    val restricted = DistributionPolicy.capabilitiesFor(DistributionProfile.RESTRICTED)
    assertFalse(restricted.supports(AppFeature.SIDELOAD_PAYLOADS))
    assertFalse(restricted.supports(AppFeature.UPDATER))
    assertFalse(restricted.supports(AppFeature.YTDLP))
    assertFalse(restricted.supports(AppFeature.LIBTORRENT))
    assertTrue(restricted.supports(AppFeature.LYRICS_NETWORK))
    assertEquals(setOf(DistributionPolicy.LRCLIB), restricted.lyricsSources)
    assertEquals(
      setOf(AppFeature.SIDELOAD_PAYLOADS, AppFeature.LIBTORRENT),
      restricted.hiddenFeatures(setOf(AppFeature.SIDELOAD_PAYLOADS, AppFeature.LIBTORRENT, AppFeature.LYRICS_NETWORK)),
    )
    val full = DistributionPolicy.capabilitiesFor(DistributionProfile.FULL)
    assertTrue(full.supports(AppFeature.LIBTORRENT))
    assertTrue(full.lyricsSources.size > 1)
  }

  @Test
  fun mimeMatchingHonorsTorrentCapability() {
    assertTrue(DistributionPolicy.acceptsMime("video/mp4", DistributionProfile.RESTRICTED))
    assertFalse(DistributionPolicy.acceptsMime("application/x-bittorrent", DistributionProfile.RESTRICTED))
    assertTrue(DistributionPolicy.acceptsMime("application/x-bittorrent", DistributionProfile.FULL))
    assertFalse(DistributionPolicy.acceptsMime("", DistributionProfile.FULL))
  }

  @Test
  fun customEndpointRejectsNonHttpsCredentialsAndLocalOrPrivateTargets() {
    assertEquals(EndpointCheck.Valid, CustomEndpointPolicy.validate("https://api.example.com/v1/chat"))
    listOf(
      "http://api.example.com",
      "https://user:pass@api.example.com",
      "https://localhost:8080",
      "https://127.0.0.1",
      "https://10.0.0.5",
      "https://192.168.1.2",
      "https://172.20.1.1",
      "https://[::1]",
      "not a url",
      "",
    ).forEach { url ->
      assertTrue("expected reject for $url", CustomEndpointPolicy.validate(url) is EndpointCheck.Rejected)
    }
  }

  @Test
  fun failureLogRedactsBodyAndKey() {
    val line = CustomEndpointPolicy.redactedLogLine(401, "https://api.example.com/v1", "invalid key sk-secret")
    assertTrue(line.contains("HTTP 401"))
    assertTrue(line.contains("api.example.com"))
    assertFalse(line.contains("sk-secret"))
  }

  @Test
  fun overlappingSkipIntervalsMergeAndJumpTargetsRespectClamps() {
    val merged = SkipIntervalPolicy.merge(
      listOf(
        SkipInterval(10_000, 20_000),
        SkipInterval(15_000, 30_000),
        SkipInterval(-500, 0),
        SkipInterval(0, 5_000),
        SkipInterval(90_000, 120_000),
      ),
      durationMs = 100_000,
    )
    assertEquals(listOf(SkipInterval(0, 5_000), SkipInterval(10_000, 30_000), SkipInterval(90_000, 100_000)), merged)
    assertEquals(5_000L, SkipIntervalPolicy.nextSkipTarget(2_000, merged, 100_000))
    assertEquals(30_000L, SkipIntervalPolicy.nextSkipTarget(12_000, merged, 100_000))
    assertEquals(90_000L, SkipIntervalPolicy.nextSkipTarget(50_000, merged, 100_000))
    assertEquals(100_000L, SkipIntervalPolicy.nextSkipTarget(95_000, merged, 100_000))
    assertNull(SkipIntervalPolicy.nextSkipTarget(100_000, merged, 100_000))
    assertEquals(0L, SkipIntervalPolicy.previousSkipTarget(3_000, merged, 100_000))
    assertEquals(10_000L, SkipIntervalPolicy.previousSkipTarget(25_000, merged, 100_000))
    assertEquals(90_000L, SkipIntervalPolicy.previousSkipTarget(95_000, merged, 100_000))
  }
}
