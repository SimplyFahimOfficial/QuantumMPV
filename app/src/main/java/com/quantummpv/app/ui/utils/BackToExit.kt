/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.utils

import android.os.SystemClock

/** "Press Back again to leave" for one screen (mpvRx 599ee8e5): the second press must come within [windowMs]. */
internal class BackToExit(
  private val windowMs: Long = 2_000L,
  private val now: () -> Long = SystemClock::elapsedRealtime,
) {
  private var lastPressAt = 0L

  /** True when this press leaves; false when it only armed the confirmation (show the hint then). */
  fun press(): Boolean {
    val at = now()
    val confirmed = lastPressAt != 0L && at - lastPressAt <= windowMs
    lastPressAt = if (confirmed) 0L else at
    return confirmed
  }

  /** Whether a [press] now would leave, without recording one (for a back preview that may be cancelled). */
  fun wouldLeave(): Boolean = lastPressAt != 0L && now() - lastPressAt <= windowMs
}
