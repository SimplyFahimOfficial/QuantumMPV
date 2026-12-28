package com.quantummpv.app.ui.browser

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.preference.PreferenceManager
import androidx.test.platform.app.InstrumentationRegistry
import com.quantummpv.app.App
import com.quantummpv.app.MainActivity
import com.quantummpv.app.R
import com.quantummpv.app.RestoreCrashHandler
import org.junit.ClassRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment
import java.util.concurrent.atomic.AtomicBoolean

/** With Liquid Glass on, the More menu is drawn over the screen (a popup cannot sample it). */
@RunWith(RobolectricTestRunner::class)
// Own SDK, so the real app's global state stays in its own class loader (see LaunchSmokeTest).
@Config(application = App::class, sdk = [33], qualifiers = "w411dp-h891dp")
class GlassMoreMenuTest {
  companion object {
    // A class rule runs before the Application is created, so it captures the handler the app replaces.
    @get:ClassRule
    @JvmStatic
    val crashHandler = RestoreCrashHandler()
  }

  private val compose = createAndroidComposeRule<MainActivity>()
  private val context: Context = RuntimeEnvironment.getApplication()

  /** Settings the activity reads on creation, so they are written before the compose rule launches it. */
  private val glassOn =
    object : ExternalResource() {
      override fun before() {
        ShadowEnvironment.addExternalDir("sdcard")
        // libmpv cannot load on a desktop JVM, so mark its deferred thumbnail warm-up as already done.
        val warmUp = App::class.java.getDeclaredField("fastThumbnailsStarted").apply { isAccessible = true }
        (warmUp.get(context) as AtomicBoolean).set(true)
        PreferenceManager
          .getDefaultSharedPreferences(context)
          .edit()
          .putBoolean("liquid_glass_enabled", true)
          .putBoolean("onboarding_completed", true)
          .commit()
      }

      // Runs after the compose rule closed the activity, which still needs Koin on the way out.
      override fun after() {
        org.koin.core.context.stopKoin()
      }
    }

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(glassOn).around(compose)

  @Test
  fun theButtonStandsBesideTheBarByDefaultAndCanJoinIt() {
    fun bounds(label: Int) =
      compose.onNodeWithContentDescription(context.getString(label)).fetchSemanticsNode().boundsInRoot

    val beside = bounds(R.string.ui_menu)
    assertEquals("as tall as the bar", bounds(R.string.ui_home).height, beside.height, 1f)
    assertEquals("round", beside.width, beside.height, 1f)

    PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean("more_menu_in_nav_bar", true).commit()
    compose.waitForIdle()

    assertEquals("as wide as a tab", bounds(R.string.ui_home).width, bounds(R.string.ui_menu).width, 1f)
  }

  @Test
  fun theMenuOffersItsOwnSettingsUnlessTurnedOff() {
    val customize = context.getString(R.string.pref_more_menu_customize)
    val button = compose.onNodeWithContentDescription(context.getString(R.string.ui_menu))
    button.performClick()
    compose.onAllNodesWithText(customize).assertCountEquals(1)

    PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean("show_more_menu_customize", false).commit()
    compose.waitForIdle()
    compose.onAllNodesWithText(customize).assertCountEquals(0)
  }

  @Test
  fun opensInTheSameWindowAndClosesOnOutsideTap() {
    val settings = context.getString(R.string.ui_settings)
    val button = compose.onNodeWithContentDescription(context.getString(R.string.ui_menu))
    InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    button.performClick()
    compose.onAllNodesWithText(settings).assertCountEquals(1)
    val anchor = button.fetchSemanticsNode().boundsInRoot
    val row = compose.onAllNodesWithText(settings)[0].fetchSemanticsNode().boundsInRoot
    assertTrue("menu hangs above the button: $row vs $anchor", row.bottom <= anchor.top && row.right <= anchor.right)
    compose.onAllNodes(isPopup()).assertCountEquals(0)
    // With a keyboard, focus moves into the menu.
    compose.onAllNodesWithText(settings)[0].assertIsFocused()

    compose.onNodeWithContentDescription(context.getString(R.string.generic_close)).performClick()
    compose.onAllNodesWithText(settings).assertCountEquals(0)
  }
}
