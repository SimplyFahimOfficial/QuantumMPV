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
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.quantummpv.app.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

data class AppSigningIdentity(
  val packageName: String,
  val versionCode: Long,
  val versionName: String?,
  /** SHA-256 digests of the certificates in the signing lineage, newest first. */
  val signingHistory: List<String>,
  val isPreviewBuild: Boolean = BuildConfig.IS_PREVIEW_BUILD,
  val gitCount: Int = BuildConfig.GIT_COUNT,
)

sealed interface UpdatePreflightResult {
  data object Allowed : UpdatePreflightResult

  data class Rejected(
    val reason: String,
  ) : UpdatePreflightResult
}

object UpdatePreflight {
  fun validate(
    archive: AppSigningIdentity?,
    installed: AppSigningIdentity,
    release: Release,
    archiveNativeAbis: Set<String>?,
    deviceAbis: Set<String>,
  ): UpdatePreflightResult {
    if (archive == null) return UpdatePreflightResult.Rejected("unreadable_package")
    if (archive.packageName != installed.packageName) {
      return UpdatePreflightResult.Rejected("package_mismatch")
    }
    // Stable and preview share the application ID and key, so moving between channels is allowed
    // (docs/RELEASE.md); the version code and version/build checks below still refuse a downgrade.
    if (archive.versionCode <= installed.versionCode) {
      return UpdatePreflightResult.Rejected("downgrade")
    }
    if (release.isPreview) {
      val remoteBuild = release.previewBuildNumber
      if (remoteBuild == null || remoteBuild <= installed.gitCount) {
        return UpdatePreflightResult.Rejected("downgrade")
      }
    } else {
      val currentVersion = installed.versionName?.substringBefore('-')
      val remoteVersion = release.tagName.removePrefix("v")
      if (currentVersion == null || !isNewerVersion(remoteVersion, currentVersion)) {
        return UpdatePreflightResult.Rejected("downgrade")
      }
    }
    if (archive.signingHistory.isEmpty()) {
      return UpdatePreflightResult.Rejected("unsigned")
    }
    // The archive may carry a rotated key only when its lineage still includes every certificate
    // the installed build was signed with.
    val archiveHistory = archive.signingHistory.map(String::lowercase).toSet()
    val installedSigners = installed.signingHistory.map(String::lowercase).toSet()
    if (installedSigners.isEmpty() || !archiveHistory.containsAll(installedSigners)) {
      return UpdatePreflightResult.Rejected("signer_mismatch")
    }
    if (archiveNativeAbis != null && archiveNativeAbis.isNotEmpty()) {
      val device = deviceAbis.map(String::lowercase).toSet()
      if (archiveNativeAbis.none { it.lowercase() in device }) {
        return UpdatePreflightResult.Rejected("abi_mismatch")
      }
    }
    return UpdatePreflightResult.Allowed
  }

  fun readInstalledIdentity(
    context: Context,
    packageName: String = context.packageName,
  ): AppSigningIdentity? =
    runCatching {
      val info = context.packageManager.getPackageInfo(packageName, signingFlags())
      info.toIdentity(packageName)
    }.getOrNull()

  fun readArchiveIdentity(
    context: Context,
    apk: File,
  ): AppSigningIdentity? =
    runCatching {
      @Suppress("DEPRECATION")
      val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, signingFlags()) ?: return null
      @Suppress("DEPRECATION")
      info.applicationInfo?.let { app ->
        app.sourceDir = apk.absolutePath
        app.publicSourceDir = apk.absolutePath
      }
      info.toIdentity(info.packageName ?: "")
    }.getOrNull()

  /** Returns the ABIs of native libraries bundled in the archive, or an empty set when universal. */
  fun readNativeAbis(apk: File): Set<String>? =
    runCatching {
      ZipFile(apk).use { zip ->
        zip.entries().asSequence().mapNotNull { entry ->
          val parts = entry.name.split('/')
          if (parts.size >= 3 && parts[0] == "lib" && parts[1].isNotBlank()) parts[1] else null
        }.toSet()
      }
    }.getOrNull()

  fun validateDownloadedApk(
    context: Context,
    apk: File,
    release: Release,
    deviceAbis: Set<String> = Build.SUPPORTED_ABIS.toSet(),
    archiveAbis: Set<String>? = readNativeAbis(apk),
  ): UpdatePreflightResult {
    val installed = readInstalledIdentity(context) ?: return UpdatePreflightResult.Rejected("installed_unreadable")
    val archive = readArchiveIdentity(context, apk)
    return validate(archive, installed, release, archiveAbis, deviceAbis)
  }

  private fun isNewerVersion(
    remote: String,
    current: String,
  ): Boolean {
    val rParts = remote.split(".").map { it.toIntOrNull() ?: 0 }
    val cParts = current.split(".").map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(rParts.size, cParts.size)) {
      val r = rParts.getOrElse(i) { 0 }
      val c = cParts.getOrElse(i) { 0 }
      if (r > c) return true
      if (r < c) return false
    }
    return false
  }

  private fun signingFlags(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      // Android 9 and 10 only collect an archive's certificates when GET_SIGNATURES is also set.
      @Suppress("DEPRECATION")
      (PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES)
    } else {
      @Suppress("DEPRECATION")
      PackageManager.GET_SIGNATURES
    }

  private fun PackageInfo.toIdentity(packageName: String): AppSigningIdentity {
    val history = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val info = signingInfo
      if (info != null) {
        info.signingCertificateHistory?.forEach { history += sha256(it.toByteArray()) }
        if (history.isEmpty()) {
          info.apkContentsSigners?.forEach { history += sha256(it.toByteArray()) }
        }
      }
      if (history.isEmpty()) {
        @Suppress("DEPRECATION")
        signatures?.forEach { history += sha256(it.toByteArray()) }
      }
    } else {
      @Suppress("DEPRECATION")
      signatures?.forEach { history += sha256(it.toByteArray()) }
    }
    val code =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        longVersionCode
      } else {
        @Suppress("DEPRECATION")
        versionCode.toLong()
      }
    return AppSigningIdentity(
      packageName = packageName,
      versionCode = code,
      versionName = versionName,
      signingHistory = history,
    )
  }

  private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
