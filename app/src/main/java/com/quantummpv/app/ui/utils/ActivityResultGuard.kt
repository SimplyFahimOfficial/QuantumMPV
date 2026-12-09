/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.utils

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import com.quantummpv.app.R

/**
 * Starts a result launch, and shows a toast instead of crashing when no app can handle it (mpvRx da921f75). TVs and
 * stripped devices often ship without a document picker; every ActivityResultLauncher ends up here.
 */
internal inline fun Activity.startForResultOrToast(
  intent: Intent,
  onUnavailable: () -> Unit = { Toast.makeText(this, R.string.no_app_for_action, Toast.LENGTH_SHORT).show() },
  start: (Intent) -> Unit,
) {
  try {
    start(intent)
  } catch (_: ActivityNotFoundException) {
    onUnavailable()
  }
}
