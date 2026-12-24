package com.quantummpv.app.utils.permission

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PermissionRecoveryTest {
  @Test
  fun settingsOpenFromAnApplicationContextOnANewTask() {
    val app = RuntimeEnvironment.getApplication()

    assertTrue(PermissionRecovery.openAllFilesAccessSettings(app))

    val started = shadowOf(app).nextStartedActivity
    assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, started.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
  }
}
