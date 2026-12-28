package com.quantummpv.app

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The installed app, native libraries included, must open and stay open. A crash fails the whole run. */
@RunWith(AndroidJUnit4::class)
class LaunchInstrumentedTest {
  @Test
  fun appOpensAndStaysUp() {
    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      // Long enough for the first screen and the background library warm-up.
      Thread.sleep(5_000)
      assertEquals(Lifecycle.State.RESUMED, scenario.state)
    }
  }
}
