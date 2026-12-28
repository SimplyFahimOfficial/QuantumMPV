package com.quantummpv.app

import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quantummpv.app.ui.theme.ThemeTransitionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

  /** The reveal needs a picture of the real screen, hardware thumbnails and shaders included. */
  @Test
  fun themeRevealCapturesTheScreenBeforeTheThemeChanges() {
    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      Thread.sleep(3_000)
      val state = ThemeTransitionState()
      val changed = CountDownLatch(1)
      var capturedFirst = false
      scenario.onActivity { activity ->
        // The app hands over its Compose view, whose context is the activity (the decor view's is not).
        state.setView((activity.findViewById<ViewGroup>(android.R.id.content)).getChildAt(0))
        state.startTransition(Offset.Zero) {
          capturedFirst = state.isAnimating
          changed.countDown()
        }
      }
      assertTrue(changed.await(5, TimeUnit.SECONDS))
      assertTrue(capturedFirst)
    }
  }
}
