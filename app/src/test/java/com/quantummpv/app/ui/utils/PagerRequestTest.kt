package com.quantummpv.app.ui.utils

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The tab code relies on a requested page being readable before the next measure. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class PagerRequestTest {
  @get:Rule
  val compose = createEmptyComposeRule()

  private val pager = PagerState { 5 }

  private fun show() {
    // No test manifest in this project, so the activity is built directly.
    Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
      HorizontalPager(state = pager) { Box(Modifier.fillMaxSize()) }
    }
    compose.waitForIdle()
  }

  @Test
  fun `a requested page is reported before it is measured`() {
    show()
    compose.runOnUiThread {
      pager.requestScrollToPage(3)
      assertEquals(3, pager.currentPage)
      assertEquals(3, pager.settledPage)
      assertEquals(3, pager.targetPage)
    }
  }

  @Test
  fun `a second request replaces a pending one`() {
    show()
    compose.runOnUiThread {
      pager.requestScrollToPage(3)
      pager.requestScrollToPage(0)
    }
    compose.waitForIdle()
    assertEquals(0, pager.settledPage)
    assertEquals(0, pager.layoutInfo.visiblePagesInfo.single().index)
  }
}
