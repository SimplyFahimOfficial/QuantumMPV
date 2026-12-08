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
}
