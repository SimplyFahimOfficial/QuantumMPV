package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatisticsDiagnosticsTest {
  @Test
  fun cacheAheadClampsPastCacheAndRejectsUnknown() {
    assertNull(StatisticsDiagnostics.cacheAheadSeconds(StatisticsDiagnostics.Snapshot()))
    assertNull(StatisticsDiagnostics.cacheAheadSeconds(StatisticsDiagnostics.Snapshot(playbackPositionMs = 1000L)))
    assertNull(StatisticsDiagnostics.cacheAheadSeconds(StatisticsDiagnostics.Snapshot(playbackPositionMs = -1L, cacheEndMs = 5000L)))
    assertEquals(12.5, StatisticsDiagnostics.cacheAheadSeconds(StatisticsDiagnostics.Snapshot(playbackPositionMs = 10_000L, cacheEndMs = 22_500L))!!, 0.001)
    assertEquals(0.0, StatisticsDiagnostics.cacheAheadSeconds(StatisticsDiagnostics.Snapshot(playbackPositionMs = 30_000L, cacheEndMs = 20_000L))!!, 0.001)
    assertEquals("Cache: unknown", StatisticsDiagnostics.cacheLine(StatisticsDiagnostics.Snapshot()))
    assertEquals("Cache: +12.5 s ahead", StatisticsDiagnostics.cacheLine(StatisticsDiagnostics.Snapshot(10_000L, 22_500L)))
  }

  @Test
  fun torrentLineHandlesPartialAndInactiveState() {
    assertEquals("Torrent: not active", StatisticsDiagnostics.torrentLine(StatisticsDiagnostics.Snapshot()))
    assertEquals(
      "Torrent: 12 peers, 1.5 MB/s",
      StatisticsDiagnostics.torrentLine(StatisticsDiagnostics.Snapshot(torrentPeers = 12, torrentDownBytesPerSecond = 1_500_000L)),
    )
    assertEquals(
      "Torrent: 0 peers, rate unknown",
      StatisticsDiagnostics.torrentLine(StatisticsDiagnostics.Snapshot(torrentPeers = -3)),
    )
    assertEquals(
      "Torrent: peers unknown, 500.0 KB/s",
      StatisticsDiagnostics.torrentLine(StatisticsDiagnostics.Snapshot(torrentDownBytesPerSecond = 500_000L)),
    )
  }

  @Test
  fun batteryLineClampsPercentAndDropsNonFiniteTemperature() {
    assertEquals("Battery: unknown", StatisticsDiagnostics.batteryLine(StatisticsDiagnostics.Snapshot()))
    assertEquals(
      "Battery: 100%, 31.5°C, charging",
      StatisticsDiagnostics.batteryLine(
        StatisticsDiagnostics.Snapshot(batteryPercent = 120, batteryTemperatureC = 31.5f, charging = true),
      ),
    )
    assertEquals(
      "Battery: 0%, discharging",
      StatisticsDiagnostics.batteryLine(
        StatisticsDiagnostics.Snapshot(batteryPercent = -5, batteryTemperatureC = Float.NaN, charging = false),
      ),
    )
  }

  @Test
  fun formatRateBoundaries() {
    assertEquals("0 B", StatisticsDiagnostics.formatRate(-10L))
    assertEquals("999 B", StatisticsDiagnostics.formatRate(999L))
    assertEquals("1.5 KB", StatisticsDiagnostics.formatRate(1_500L))
    assertEquals("2.0 MB", StatisticsDiagnostics.formatRate(2_000_000L))
    assertEquals("1.25 GB", StatisticsDiagnostics.formatRate(1_250_000_000L))
    assertEquals(3, StatisticsDiagnostics.lines(StatisticsDiagnostics.Snapshot()).size)
  }
}
