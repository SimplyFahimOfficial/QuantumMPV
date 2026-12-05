/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.preferences

import androidx.annotation.StringRes
import com.quantummpv.app.R

/** mpv output preference with its other drivers retained as fallback (mpvRx 7711a516). */
enum class AudioOutput(
  @StringRes val titleRes: Int,
  private val driver: String?,
) {
  Auto(R.string.pref_audio_output_auto, null),
  AudioTrack(R.string.pref_audio_output_audiotrack, "audiotrack"),
  AAudio(R.string.pref_audio_output_aaudio, "aaudio"),
  OpenSles(R.string.pref_audio_output_opensles, "opensles"),
  ;

  val mpvValue: String get() = driver?.let { "$it," }.orEmpty()
}

enum class AudioPassthrough(
  @StringRes val titleRes: Int,
  val codecs: String,
) {
  Off(R.string.pref_audio_passthrough_off, ""),
  DolbyDigital(R.string.pref_audio_passthrough_dolby, "ac3,eac3"),
  DolbyDigitalAndDts(R.string.pref_audio_passthrough_dolby_dts, "ac3,eac3,dts"),
  All(R.string.pref_audio_passthrough_all, "ac3,eac3,dts,dts-hd,truehd"),
  ;

  // AudioTrack can bitstream; OpenSL ES and older AAudio instead open the format as PCM.
  fun audioOutput(output: AudioOutput): String = if (this == Off) output.mpvValue else AudioOutput.AudioTrack.mpvValue
}
