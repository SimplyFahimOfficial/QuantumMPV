/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

/**
 * The cheap decoder a kept video track uses while no Surface shows it (mpvRx 0571a576): software,
 * keyframes only. An option mpv.conf owns is never touched, and each option is switched and put
 * back on its own, so one native failure cannot leave the other one changed for good.
 */
internal object DetachedVideoDecoder {
  const val HWDEC = "hwdec"
  const val SKIP_FRAME = "vd-lavc-skipframe"

  /** Values to put back; null for an option this switch did not change. */
  data class Saved(
    val hwdec: String?,
    val skipFrame: String?,
  )

  /** Switches every option that is not [owned]; null when none changed. */
  fun switch(
    owned: (String) -> Boolean,
    read: (String) -> String?,
    write: (String, String) -> Unit,
  ): Saved? {
    fun change(
      option: String,
      light: String,
      fallback: String,
    ): String? {
      if (owned(option)) return null
      val previous = runCatching { read(option) }.getOrNull() ?: fallback
      return previous.takeIf { runCatching { write(option, light) }.isSuccess }
    }
    val saved = Saved(hwdec = change(HWDEC, "no", "no"), skipFrame = change(SKIP_FRAME, "nonkey", "default"))
    return saved.takeIf { it.hwdec != null || it.skipFrame != null }
  }

  /** Puts back what [switch] changed, skip-frame first; true when every write succeeded. */
  fun restore(
    saved: Saved,
    write: (String, String) -> Unit,
  ): Boolean {
    val skipFrameRestored = saved.skipFrame?.let { runCatching { write(SKIP_FRAME, it) }.isSuccess } ?: true
    val hwdecRestored = saved.hwdec?.let { runCatching { write(HWDEC, it) }.isSuccess } ?: true
    return skipFrameRestored && hwdecRestored
  }
}
