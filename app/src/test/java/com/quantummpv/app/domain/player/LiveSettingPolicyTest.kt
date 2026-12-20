package com.quantummpv.app.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSettingPolicyTest {
  @Test
  fun liveSettingsMapToNativePropertiesAndRestartOnlyOnesDoNot() {
    val live = LiveSettingPolicy.plan(PlayerSettingKey.SPEED, "1.0", "1.5") as SettingApplyPlan.LiveUpdate
    assertEquals("speed", live.property)
    assertTrue(LiveSettingPolicy.plan(PlayerSettingKey.HWDEC, "auto", "mediacodec") is SettingApplyPlan.RestartRequired)
    assertTrue(LiveSettingPolicy.plan(PlayerSettingKey.PROFILE, "a", "b") is SettingApplyPlan.RestartRequired)
  }

  @Test
  fun unchangedValuesDoNothing() {
    assertEquals(SettingApplyPlan.NoChange, LiveSettingPolicy.plan(PlayerSettingKey.VOLUME, "80", "80"))
  }

  @Test
  fun userConfigOwnedOptionsAreNotOverriddenLive() {
    val plan = LiveSettingPolicy.plan(
      PlayerSettingKey.VIDEO_SYNC,
      "audio",
      "display-resample",
      userConfigOptions = setOf("video-sync"),
    )
    assertTrue(plan is SettingApplyPlan.RestartRequired)
  }

  @Test
  fun incompatibleHardwareSwitchNeedsDeliberateConfirmation() {
    val plan = LiveSettingPolicy.plan(
      key = PlayerSettingKey.HWDEC,
      currentValue = "auto-safe",
      newValue = "mediacodec-copy",
      hwdecIncompatibleWithCurrentFile = true,
    )
    val confirm = plan as SettingApplyPlan.ConfirmHardwareChange
    val request = HardwareSwitchRequest(confirm.explanation, deadlineMs = 10_000L)
    assertEquals(HardwareSwitchRequest.Outcome.PENDING, request.resolve(false, 999L))
    assertEquals(HardwareSwitchRequest.Outcome.CANCELLED, request.resolve(false, 5_000L))
    assertEquals(HardwareSwitchRequest.Outcome.TIMED_OUT, request.resolve(true, 10_000L))
    assertEquals(HardwareSwitchRequest.Outcome.CONFIRMED, request.resolve(true, 9_999L))
  }
}
