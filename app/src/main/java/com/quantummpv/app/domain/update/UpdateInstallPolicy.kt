/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

sealed interface InstallHandoff {
  /** Launch the platform package installer for user confirmation. */
  data class LaunchInstaller(val intent: Intent) : InstallHandoff

  /** The user must allow installs for this app in system settings first. */
  data class RequestInstallPermission(val intent: Intent) : InstallHandoff

  data class Refused(val reason: String) : InstallHandoff
}

object UpdateInstallPolicy {
  const val PREF_AUTO_INSTALL = "auto_install"

  fun isAutoInstallEnabled(context: Context): Boolean =
    context.getSharedPreferences("mpvrx_prefs", Context.MODE_PRIVATE).getBoolean(PREF_AUTO_INSTALL, false)

  fun setAutoInstallEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences("mpvrx_prefs", Context.MODE_PRIVATE).edit().putBoolean(PREF_AUTO_INSTALL, enabled).apply()
  }

  fun canRequestPackageInstalls(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      context.packageManager.canRequestPackageInstalls()
    } else {
      true
    }

  /**
   * Decides how to hand a verified APK to the platform installer. The platform always shows its
   * own confirmation screen; auto-install only removes the extra in-app tap, never the OS prompt.
   * A missing unknown-sources permission opens the per-app settings screen instead of guessing.
   */
  fun planInstall(
    context: Context,
    apk: File,
    canRequestPackageInstalls: Boolean = canRequestPackageInstalls(context),
  ): InstallHandoff {
    if (!apk.isFile) return InstallHandoff.Refused("missing_apk")
    if (!canRequestPackageInstalls) {
      val intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
          data = Uri.parse("package:${context.packageName}")
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      return InstallHandoff.RequestInstallPermission(intent)
    }
    val uri =
      FileProvider.getUriForFile(
        context,
        "${context.packageName}.provider",
        apk,
      )
    val intent =
      Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    return InstallHandoff.LaunchInstaller(intent)
  }
}
