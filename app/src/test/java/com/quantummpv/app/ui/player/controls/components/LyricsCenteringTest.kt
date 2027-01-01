package com.quantummpv.app.ui.player.controls.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class LyricsCenteringTest {
  @get:Rule
  val compose = createEmptyComposeRule()

  private val list = LazyListState()
  private lateinit var scope: CoroutineScope

  private fun centersWithoutAnyFrame(target: Int) {
    // No test manifest in this project, so the activity is built directly.
    Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
      scope = rememberCoroutineScope()
      LazyColumn(state = list, modifier = Modifier.size(200.dp, 300.dp)) {
        items(100) { Box(Modifier.fillMaxWidth().height(50.dp)) }
      }
    }
    compose.waitForIdle()
    // With the clock stopped an animation could not finish.
    compose.mainClock.autoAdvance = false
    val job = compose.runOnUiThread { scope.launch { list.centerOnItem(target, 50, reducedMotion = true) } }
    compose.waitForIdle()

    assertFalse("still animating", job.isActive)
    compose.runOnIdle {
      val info = list.layoutInfo
      val item = info.visibleItemsInfo.first { it.index == target }
      val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2f
      assertEquals(viewportCenter, item.offset + item.size / 2f, 1f)
    }
  }

  @Test
  fun `reduced motion jumps to a visible line`() = centersWithoutAnyFrame(4)

  @Test
  fun `reduced motion jumps to a line far off screen`() = centersWithoutAnyFrame(60)
}
