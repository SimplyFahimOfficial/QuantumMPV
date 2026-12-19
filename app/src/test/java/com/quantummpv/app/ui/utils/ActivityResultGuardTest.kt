package com.quantummpv.app.ui.utils

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ActivityResultGuardTest {
  @Test
  fun aMissingPickerShowsAToastInsteadOfCrashing() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    var told = false
    activity.startForResultOrToast(Intent(Intent.ACTION_OPEN_DOCUMENT), onUnavailable = { told = true }) { throw ActivityNotFoundException() }
    assertEquals(true, told)
  }

  @Test
  fun aHandledLaunchIsPassedThrough() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    var started: Intent? = null
    val intent = Intent(Intent.ACTION_GET_CONTENT)
    activity.startForResultOrToast(intent) { started = it }
    assertEquals(intent, started)
  }
}
