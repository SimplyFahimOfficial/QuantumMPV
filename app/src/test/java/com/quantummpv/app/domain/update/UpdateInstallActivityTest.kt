package com.quantummpv.app.domain.update

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class UpdateInstallActivityTest {
  @Test
  fun withoutAPendingVerifiedReleaseNothingReachesTheInstaller() {
    val controller = Robolectric.buildActivity(UpdateInstallActivity::class.java).setup()
    shadowOf(android.os.Looper.getMainLooper()).idle()
    Thread.sleep(300)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertTrue(controller.get().isFinishing)
    assertNull(shadowOf(controller.get()).nextStartedActivity)
  }
}
