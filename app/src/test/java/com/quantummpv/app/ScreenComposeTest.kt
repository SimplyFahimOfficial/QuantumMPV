package com.quantummpv.app

import android.os.Looper
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation3.runtime.NavBackStack
import com.quantummpv.app.presentation.Screen
import com.quantummpv.app.ui.theme.MpvrxTheme
import com.quantummpv.app.ui.utils.LocalBackStack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.ClassRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowEnvironment
import java.io.File
import java.time.Duration
import java.util.Collections
import java.util.concurrent.TimeUnit

/** Opens every `object ... : Screen` the way the app does, so a missing theme or provider fails here. */
@RunWith(RobolectricTestRunner::class)
// An SDK no other test uses gives this one its own class loader, so the app's global state cannot leak into them.
@Config(application = App::class, sdk = [31])
class ScreenComposeTest {
  companion object {
    @get:ClassRule
    @JvmStatic
    val crashHandler = RestoreCrashHandler()
  }

  @After
  fun tearDown() = org.koin.core.context.stopKoin()

  @Test
  fun everyObjectScreenComposes() {
    ShadowEnvironment.addExternalDir("sdcard")
    // A real install grants the app its own receiver permission; Robolectric does not below Android 13.
    val app = RuntimeEnvironment.getApplication()
    shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
    // Endless animations would otherwise keep the main looper busy for ever.
    ShadowChoreographer.setPaused(true)
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(100))
    val crashes = Collections.synchronizedList(mutableListOf<Throwable>())
    Thread.setDefaultUncaughtExceptionHandler { _, error -> crashes.add(error) }
    val failures = mutableListOf<String>()
    val screens = objectScreens()
    assertTrue("found only ${screens.size} screens", screens.size > 30)
    assertTrue("qualified declarations are skipped", screens.any { it.javaClass.simpleName == "FileSystemBrowserRootScreen" })

    for (screen in screens) {
      crashes.clear()
      runCatching { compose(screen) }.onFailure { crashes.add(it) }
      // libmpv is an Android binary, so it cannot load on a desktop JVM.
      crashes
        .toList()
        .filterNot { error -> generateSequence(error) { it.cause }.any { it is UnsatisfiedLinkError } }
        .firstOrNull()
        ?.let { failures += "${screen.javaClass.simpleName}: ${it.stackTraceToString().take(1500)}" }
    }
    assertEquals("", failures.joinToString("\n\n"))
  }

  private fun compose(screen: Screen) {
    val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    try {
      val activity = controller.get()
      idle()
      activity.setContent {
        MpvrxTheme {
          CompositionLocalProvider(LocalBackStack provides NavBackStack(screen)) { screen.Content() }
        }
      }
      val decor = activity.window.decorView
      repeat(4) {
        // Lazy lists compose during layout; a very tall window makes them compose every row.
        decor.measure(
          View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(20_000, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, 1080, 20_000)
        idle()
      }
    } finally {
      controller.pause().stop().destroy()
    }
  }

  private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)

  private fun objectScreens(): List<Screen> {
    // Private objects are left out: the only one is the player panel's empty start page.
    val declaration =
      Regex("""^(?:(?:internal|public) )?(?:data )?object (\w+)\s*:\s*(?:[\w.]+\.)?\w*Screen\b""", RegexOption.MULTILINE)
    return File("src/main/java")
      .walk()
      .filter { it.extension == "kt" }
      .flatMap { file ->
        val source = file.readText()
        val pkg = Regex("""^package ([\w.]+)""", RegexOption.MULTILINE).find(source)?.groupValues?.get(1)
        declaration.findAll(source).map { "$pkg.${it.groupValues[1]}" }
      }.map { Class.forName(it).getField("INSTANCE").apply { isAccessible = true }.get(null) as Screen }
      .toList()
  }
}
