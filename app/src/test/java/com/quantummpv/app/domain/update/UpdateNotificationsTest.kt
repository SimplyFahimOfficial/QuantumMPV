package com.quantummpv.app.domain.update

import android.app.NotificationManager
import io.mockk.every
import io.mockk.spyk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class UpdateNotificationsTest {
  @Test
  fun resultNotificationsSurviveTheRemovalOfTheForegroundNotification() {
    // Unit tests run without the app's resources, so the channel name and title are stubbed.
    val context = spyk(RuntimeEnvironment.getApplication())
    val resources = spyk(context.resources)
    every { resources.getText(any()) } returns "text"
    every { resources.getString(any()) } returns "text"
    every { resources.getString(any(), *anyVararg()) } returns "text"
    every { context.resources } returns resources
    val manager = context.getSystemService(NotificationManager::class.java)
    val foregroundId = UpdateNotifications.foregroundInfo(context, 0).notificationId

    UpdateNotifications.notifyFailure(context, "offline")
    manager.cancel(foregroundId) // what WorkManager does when the worker ends

    assertNotEquals(foregroundId, UpdateNotifications.RESULT_NOTIFICATION_ID)
    assertEquals(1, shadowOf(manager).size())
    // A progress notification posted without a foreground service is removed by the worker itself.
    UpdateNotifications.updateProgress(context, 100)
    assertEquals(2, shadowOf(manager).size())
    UpdateNotifications.cancelProgress(context)
    assertEquals(1, shadowOf(manager).size())

    UpdateNotifications.cancel(context)
    assertEquals(0, shadowOf(manager).size())
  }
}
