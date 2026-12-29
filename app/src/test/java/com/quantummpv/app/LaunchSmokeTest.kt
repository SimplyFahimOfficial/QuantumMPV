package com.quantummpv.app

import android.app.AppOpsManager
import android.os.Looper
import android.os.Process
import android.view.View
import org.junit.After
import org.junit.ClassRule
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment
import java.util.concurrent.TimeUnit

/** Starts the real Application and first screen, which compile checks and unit tests never did. */
@RunWith(RobolectricTestRunner::class)
// An SDK no other test uses gives this one its own class loader, so the app's global state cannot leak into them.
@Config(application = App::class, sdk = [35])
class LaunchSmokeTest {
  companion object {
    // A class rule runs before the Application is created, so it captures the handler the app replaces.
    @get:ClassRule
    @JvmStatic
    val crashHandler = RestoreCrashHandler()
  }

  @After
  fun tearDown() = org.koin.core.context.stopKoin()

  @Test
  fun firstScreenComposes() {
    // A fresh install has no storage access yet, so the first screen is onboarding.
    ShadowEnvironment.addExternalDir("sdcard")
    val app = RuntimeEnvironment.getApplication()
    shadowOf(app.getSystemService(AppOpsManager::class.java))
      .setMode("android:manage_external_storage", Process.myUid(), app.packageName, AppOpsManager.MODE_IGNORED)
    // Replace the app's crash handler, which would kill the test JVM.
    val crashes = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
    Thread.setDefaultUncaughtExceptionHandler { _, error -> crashes.add(error) }
    val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
    val decor = activity.window.decorView
    repeat(20) {
      // Scaffold and pager content composes during layout, which the fake window does not drive itself.
      decor.measure(
        View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY),
      )
      decor.layout(0, 0, 1080, 2340)
      Thread.sleep(100)
      shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
    }
    // libmpv is an Android binary, so the background warm-up cannot load it on a desktop JVM.
    val real = crashes.filterNot { error -> generateSequence(error) { it.cause }.any { it is UnsatisfiedLinkError } }
    assertEquals("", real.joinToString("\n") { it.stackTraceToString() })
  }
}
