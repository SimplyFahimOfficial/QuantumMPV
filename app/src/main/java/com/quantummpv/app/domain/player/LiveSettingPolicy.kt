/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.player

/** Whether a player setting can change while a file is playing or only on the next playback start. */
enum class SettingScope { LIVE, RESTART_ONLY }

/** Native capability classification for a player setting. */
enum class PlayerSettingKey(val property: String?, val scope: SettingScope) {
  VIDEO_SYNC(property = "video-sync", scope = SettingScope.LIVE),
  INTERPOLATION(property = "tscale", scope = SettingScope.LIVE),
  AUDIO_DELAY(property = "audio-delay", scope = SettingScope.LIVE),
  SUBTITLE_DELAY(property = "sub-delay", scope = SettingScope.LIVE),
  SUBTITLE_ASS(property = "sub-ass", scope = SettingScope.LIVE),
  SPEED(property = "speed", scope = SettingScope.LIVE),
  VOLUME(property = "volume", scope = SettingScope.LIVE),
  HWDEC(property = null, scope = SettingScope.RESTART_ONLY),
  VO(property = null, scope = SettingScope.RESTART_ONLY),
  PROFILE(property = null, scope = SettingScope.RESTART_ONLY),
  AUDIO_OUTPUT(property = null, scope = SettingScope.RESTART_ONLY),
}

/** Result of deciding how to apply a setting change from the in-player sheet. */
sealed interface SettingApplyPlan {
  data class LiveUpdate(val property: String, val value: String) : SettingApplyPlan

  data class RestartRequired(val key: PlayerSettingKey, val reason: String) : SettingApplyPlan

  data class ConfirmHardwareChange(val explanation: String) : SettingApplyPlan

  data object NoChange : SettingApplyPlan
}

object LiveSettingPolicy {
  fun classify(key: PlayerSettingKey): SettingScope = key.scope

  /** Whether an mpv.conf owned option must not be overridden by an in-player change. */
  fun isOwnedByUserConfig(option: String, userConfigOptions: Set<String>): Boolean =
    option in userConfigOptions

  fun plan(
    key: PlayerSettingKey,
    currentValue: String,
    newValue: String,
    userConfigOptions: Set<String> = emptySet(),
    hwdecIncompatibleWithCurrentFile: Boolean = false,
  ): SettingApplyPlan {
    if (currentValue == newValue) return SettingApplyPlan.NoChange
    if (key.property == null) {
      if (key == PlayerSettingKey.HWDEC && hwdecIncompatibleWithCurrentFile) {
        return SettingApplyPlan.ConfirmHardwareChange(
          "Hardware decoding cannot switch for this file without restarting playback. The change will apply after the current file is reloaded; your mpv.conf values are kept.",
        )
      }
      return SettingApplyPlan.RestartRequired(key, "This setting only takes effect when playback restarts")
    }
    if (isOwnedByUserConfig(key.property, userConfigOptions)) {
      return SettingApplyPlan.RestartRequired(key, "This option is set in mpv.conf and is not overridden while playing")
    }
    return SettingApplyPlan.LiveUpdate(key.property, newValue)
  }
}

/** Bounded confirmation for deliberate hardware decoding switches. */
class HardwareSwitchRequest(
  val explanation: String,
  private val deadlineMs: Long,
) {
  enum class Outcome { PENDING, CONFIRMED, CANCELLED, TIMED_OUT }

  fun resolve(confirmed: Boolean, nowMs: Long): Outcome =
    if (nowMs >= deadlineMs) Outcome.TIMED_OUT else if (confirmed) Outcome.CONFIRMED else Outcome.CANCELLED
}
