package com.quantummpv.app.ui.player.floating

import android.os.PowerManager
import com.quantummpv.app.domain.lyrics.Lyrics
import com.quantummpv.app.domain.lyrics.SyncedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingLyricsTest {
  private val lyrics =
    Lyrics(
      plain = listOf("one", "", "two"),
      synced = listOf(SyncedLine(1000, "one"), SyncedLine(5000, ""), SyncedLine(9000, "two")),
    )

  @Test
  fun showsTheLineThatIsActiveNow() {
    assertEquals("one", floatingLine(lyrics, 2000))
    assertEquals("two", floatingLine(lyrics, 9500))
  }

  @Test
  fun showsNothingInGapsBeforeTheFirstLineOrWithoutTimedLyrics() {
    assertNull(floatingLine(lyrics, 6000))
    assertNull(floatingLine(lyrics, 100))
    assertNull(floatingLine(Lyrics(plain = listOf("only plain")), 100))
    assertNull(floatingLine(null, 100))
  }

  @Test
  fun aHeatingDeviceGetsNoOverlay() {
    assertFalse(isThermallyConstrained(PowerManager.THERMAL_STATUS_LIGHT))
    assertTrue(isThermallyConstrained(PowerManager.THERMAL_STATUS_MODERATE))
    assertTrue(isThermallyConstrained(PowerManager.THERMAL_STATUS_CRITICAL))
  }

  @Test
  fun theOverlayStaysWithinTheTouchThroughOpacity() {
    assertEquals(0.8f, overlayAlpha(null), 0f)
    assertEquals(0.8f, overlayAlpha(0.8f), 0f)
    assertEquals(0.5f, overlayAlpha(0.5f), 0f)
    assertEquals(0.8f, overlayAlpha(1f), 0f)
  }

  @Test
  fun thePlayersSyncCorrectionAppliesOnlyToTheLoadItWasSetIn() {
    LyricsSyncOffset.set(generation = 7, offsetMs = 1_500)
    // +1.5 s: at 3.6 s the corrected position reaches the "" gap at 5 s, so nothing shows.
    assertNull(floatingLine(lyrics, 3_600, LyricsSyncOffset.forGeneration(7)))
    // Reloading the same file is a new generation and starts uncorrected.
    assertEquals("one", floatingLine(lyrics, 3_600, LyricsSyncOffset.forGeneration(8)))
    LyricsSyncOffset.set(0, 0)
  }

  @Test
  fun thePillOutlastsOnlyAShortGapBetweenSongs() {
    assertTrue(withinPlaybackGap(10_000L, 11_999L))
    assertFalse(withinPlaybackGap(10_000L, 12_000L))
  }

  @Test
  fun onlyAVisibleAppScreenHidesTheOverlayNotThePlaybackServiceAlone() {
    assertTrue(isForegroundImportance(android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND))
    assertFalse(isForegroundImportance(android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE))
    assertFalse(isForegroundImportance(android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED))
    // Split screen's unfocused side or PiP: a started activity, while the service keeps the importance at 125.
    val service = android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
    assertTrue(anyActivityVisible(startedActivities = 1, importance = service))
    assertFalse(anyActivityVisible(startedActivities = 0, importance = service))
  }
}
