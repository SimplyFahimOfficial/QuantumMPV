package com.quantummpv.app.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateIntegrityTest {
  private val hash = "9e9fb516e3b08a2d6efc136d103eac2d4c4300dda0baf9cff0dfd9a0764f0cdf"
  private val name = "QuantumMPV-arm64-v8a-v1.3.0.apk"

  private fun asset(
    digest: String? = null,
    sha256: String? = null,
  ) = Asset(downloadUrl = "https://example.com/$name", name = name, size = 1, contentType = "apk", digest = digest, sha256 = sha256)

  @Test
  fun prefersPreviewFeedHashThenGithubDigest() {
    assertEquals(hash, UpdateIntegrity.expectedSha256(asset(sha256 = hash.uppercase(), digest = "sha256:" + "0".repeat(64)), ""))
    assertEquals(hash, UpdateIntegrity.expectedSha256(asset(digest = "sha256:$hash"), ""))
  }

  @Test
  fun fallsBackToChecksumBlockInReleaseNotes() {
    val body =
      """
      ### SHA-256 checksums

      ```text
      ${"1".repeat(64)}  release-assets/QuantumMPV-universal-v1.3.0.apk
      $hash *release-assets/$name
      ```
      """.trimIndent()

    assertEquals(hash, UpdateIntegrity.expectedSha256(asset(), body))
  }

  @Test
  fun returnsNullWhenNoTrustworthyHashExists() {
    assertNull(UpdateIntegrity.expectedSha256(asset(digest = "md5:abc"), "no checksums here"))
    assertNull(UpdateIntegrity.expectedSha256(asset(sha256 = "not-a-hash"), "$hash  other.apk"))
  }

  private val certA = "aa".repeat(32)
  private val certB = "bb".repeat(32)
  private val certC = "cc".repeat(32)

  private fun stableRelease(tag: String = "v1.4.0") =
    Release(tagName = tag, name = tag, body = "", publishedAt = "", assets = emptyList())

  private fun previewRelease(commitCount: Int) =
    Release(
      tagName = "preview-r$commitCount",
      name = "preview-r$commitCount",
      body = "",
      publishedAt = "",
      assets = emptyList(),
      channel = "preview",
      commitCount = commitCount,
    )

  private fun identity(
    packageName: String = "com.quantummpv.app",
    versionCode: Long = 10400,
    versionName: String = "1.4.0",
    history: List<String> = listOf(certA),
    preview: Boolean = false,
    gitCount: Int = 100,
  ) = AppSigningIdentity(packageName, versionCode, versionName, history, preview, gitCount)

  @Test
  fun preflightAcceptsSameSignerNewerStableAndKeyRotation() {
    val installed = identity()
    assertEquals(
      UpdatePreflightResult.Allowed,
      UpdatePreflight.validate(identity(versionCode = 10500, versionName = "1.5.0"), installed, stableRelease("v1.5.0"), setOf("arm64-v8a"), setOf("arm64-v8a")),
    )
    // Legitimate rotation: new APK signed with certB whose lineage still includes installed certA.
    assertEquals(
      UpdatePreflightResult.Allowed,
      UpdatePreflight.validate(identity(versionCode = 10500, versionName = "1.5.0", history = listOf(certB, certA)), installed, stableRelease("v1.5.0"), null, setOf("arm64-v8a")),
    )
  }

  @Test
  fun preflightRejectsWrongPackageSignerDowngradeChannelAndAbi() {
    val installed = identity()
    val newer = identity(versionCode = 10500, versionName = "1.5.0")
    val release = stableRelease("v1.5.0")
    fun rejection(archive: AppSigningIdentity?, rel: Release = release, abis: Set<String>? = null, device: Set<String> = setOf("arm64-v8a")) =
      (UpdatePreflight.validate(archive, installed, rel, abis, device) as UpdatePreflightResult.Rejected).reason

    assertEquals("unreadable_package", rejection(null))
    assertEquals("package_mismatch", rejection(newer.copy(packageName = "com.example.other")))
    assertEquals("signer_mismatch", rejection(newer.copy(signingHistory = listOf(certB))))
    assertEquals("unsigned", rejection(newer.copy(signingHistory = emptyList())))
    assertEquals("downgrade", rejection(identity(versionCode = 10400, versionName = "1.4.0")))
    assertEquals("downgrade", rejection(identity(versionCode = 10300, versionName = "1.3.0"), stableRelease("v1.3.0")))
    assertEquals("abi_mismatch", rejection(newer, abis = setOf("x86_64")))
  }

  @Test
  fun preflightAllowsMovingBetweenStableAndPreviewWithoutDowngrading() {
    val stable = identity(versionCode = 10400, versionName = "1.4.0", gitCount = 100)
    val previewArchive = identity(versionCode = 20150, versionName = "1.4.0-beta.r150", preview = true, gitCount = 150)
    assertEquals(
      UpdatePreflightResult.Allowed,
      UpdatePreflight.validate(previewArchive, stable, previewRelease(150), null, setOf("arm64-v8a")),
    )
    val preview = identity(versionCode = 20150, versionName = "1.4.0-beta.r150", preview = true, gitCount = 150)
    val nextStable = identity(versionCode = 29999, versionName = "1.5.0", gitCount = 160)
    assertEquals(
      UpdatePreflightResult.Allowed,
      UpdatePreflight.validate(nextStable, preview, stableRelease("v1.5.0"), null, setOf("arm64-v8a")),
    )
  }

  @Test
  fun preflightAcceptsNewerPreviewAndRejectsRollback() {
    val installedPreview = identity(versionCode = 21500, versionName = "2.1.0-preview-r150", preview = true, gitCount = 150)
    val newerArchive = identity(versionCode = 21600, versionName = "2.1.0-preview-r160", preview = true, gitCount = 160)
    assertEquals(
      UpdatePreflightResult.Allowed,
      UpdatePreflight.validate(newerArchive, installedPreview, previewRelease(160), null, setOf("arm64-v8a")),
    )
    val olderArchive = identity(versionCode = 21400, versionName = "2.1.0-preview-r140", preview = true, gitCount = 140)
    assertEquals(
      "downgrade",
      (UpdatePreflight.validate(olderArchive, installedPreview, previewRelease(140), null, setOf("arm64-v8a")) as UpdatePreflightResult.Rejected).reason,
    )
  }
}
