/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import android.util.Log
import android.view.Surface
import `is`.xyz.mpv.MPVLib

/** FongMi 1.1.8.9's acknowledged nonzero-wid replacement, without tearing down vo or selecting vid. */
internal object SurfaceSwitch {
  fun canReplace(
    buildSupported: Boolean,
    attached: Boolean,
    previousOutput: String?,
    nextOutput: String,
  ): Boolean = buildSupported && attached && previousOutput == nextOutput && nextOutput != "null"

  /** Other flavors do not have this JNI method, so it must never be statically linked. */
  fun replace(surface: Surface): Boolean =
    runCatching {
      MPVLib::class.java.getMethod("replaceSurface", Surface::class.java).invoke(MPVLib, surface)
      true
    }.getOrElse {
      Log.w("SurfaceSwitch", "In-place replacement failed; rebuilding the renderer Surface", it)
      false
    }
}
