package com.quantummpv.app.ui.player

import com.quantummpv.app.domain.jellyfin.JellyfinItem
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOperation
import com.quantummpv.app.domain.jellyfin.JellyfinPendingOps
import com.quantummpv.app.domain.jellyfin.JellyfinRequestPolicy
import com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity
import com.quantummpv.app.utils.CredentialRedaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHttpHeadersTest {
  @Test
  fun preservesNativeMpvHeaderEntries() {
    assertEquals(
      linkedMapOf(
        "Authorization" to "Bearer token",
        "X-Values" to "one,two",
        "X-Path" to "a\\b",
      ),
      PlaybackHttpHeaders.fromMpvHeaderFields(
        listOf(
          "Authorization: Bearer token",
          "X-Values: one,two",
          "X-Path: a\\b",
        ),
      ),
    )
  }

  @Test
  fun generatedUserAgentWinsWhenNoConfiguredDefaultExists() {
    assertEquals(
      "generated-android-agent",
      PlaybackHttpHeaders.effectiveUserAgent(
        itemHeaders = mapOf("User-Agent" to "generated-android-agent"),
        defaultUserAgent = null,
        defaultHeaders = emptyMap(),
        hasCallerSuppliedHeaders = false,
      ),
    )
  }

  @Test
  fun configuredUserAgentWinsOverGeneratedFallback() {
    assertEquals(
      "configured-agent",
      PlaybackHttpHeaders.effectiveUserAgent(
        itemHeaders = mapOf("User-Agent" to "generated-android-agent"),
        defaultUserAgent = "configured-agent",
        defaultHeaders = emptyMap(),
        hasCallerSuppliedHeaders = false,
      ),
    )
  }

  @Test
  fun generatedFallbackHeadersDoNotReplaceConfiguredMpvHeaders() {
    val itemHeaders =
      linkedMapOf(
        "Referer" to "https://generated.example/",
        "User-Agent" to "generated-agent",
      )
    val defaults =
      linkedMapOf(
        "Authorization" to "Bearer configured",
        "Referer" to "https://configured.example/",
      )

    assertEquals(
      linkedMapOf(
        "User-Agent" to "generated-agent",
        "Authorization" to "Bearer configured",
        "Referer" to "https://configured.example/",
      ),
      PlaybackHttpHeaders.forPlaybackItem(itemHeaders, emptyMap(), defaults),
    )
  }

  @Test
  fun jellyfinIdentityKeysAreBoundToServerAccountItemAndEdition() {
    val baseline = JellyfinResourceIdentity(1, "acct", "item", "ed1")
    assertNotEquals(baseline.key, JellyfinResourceIdentity(2, "acct", "item", "ed1").key)
    assertNotEquals(baseline.key, JellyfinResourceIdentity(1, "other", "item", "ed1").key)
    assertNotEquals(baseline.key, JellyfinResourceIdentity(1, "acct", "other", "ed1").key)
    assertNotEquals(baseline.key, JellyfinResourceIdentity(1, "acct", "item", "ed2").key)
    assertEquals(baseline.key, JellyfinResourceIdentity(1, " acct ", " item ", " ed1 ").key)
  }

  @Test
  fun jellyfinCredentialPolicyStripsPercentEncodedCredentialParameters() {
    assertEquals(
      "https://jf.example/Videos/42/stream?static=true",
      JellyfinRequestPolicy.stripCredentialQuery(
        "https://jf.example/Videos/42/stream?api%5Fkey=SECRET&static=true",
      ),
    )
  }

  @Test
  fun jellyfinCredentialPolicyBlocksCrossOriginAndCleartextAndStripsQuery() {
    assertTrue(
      runCatching {
        JellyfinRequestPolicy.headersFor(
          serverUrl = "https://jf.example",
          requestUrl = "https://evil.example/Videos/1/stream",
          token = "secret",
          allowCleartext = true,
        )
      }.isFailure,
    )
    assertTrue(
      runCatching {
        JellyfinRequestPolicy.headersFor(
          serverUrl = "http://jf.example",
          requestUrl = "http://jf.example/Videos/1/stream",
          token = "secret",
          allowCleartext = false,
        )
      }.isFailure,
    )
    val headers =
      JellyfinRequestPolicy.headersFor(
        serverUrl = "https://jf.example",
        requestUrl = "https://jf.example/Videos/1/stream?static=true",
        token = "secret",
        allowCleartext = false,
      )
    assertEquals("secret", headers["X-Emby-Token"])
    assertEquals(
      "https://jf.example/Videos/1/stream?static=true",
      JellyfinRequestPolicy.stripCredentialQuery(
        "https://jf.example/Videos/1/stream?static=true&api_key=SECRET&token=OTHER",
      ),
    )
    assertEquals(
      "https://jf.example/Items/1/Images/Primary",
      JellyfinRequestPolicy.stripCredentialQuery("https://jf.example/Items/1/Images/Primary?api_key=SECRET"),
    )
  }

  @Test
  fun credentialRedactionHidesTokensInUrlsAndMessages() {
    val url = CredentialRedaction.redactUrl("https://jf.example/stream?api_key=SECRET&static=true")
    assertTrue(!url.contains("SECRET"))
    assertTrue(url.contains("static=true"))
    val message = CredentialRedaction.redactMessage("failed X-Emby-Token: SECRET for request")
    assertEquals(false, message?.contains("SECRET"))
  }

  @Test
  fun jellyfinPendingOperationsAreAccountIsolatedAndOverlayReconciles() {
    val identity = JellyfinResourceIdentity(1, "acct", "item")
    assertNotEquals(
      JellyfinPendingOps.operationKey(identity, JellyfinPendingOperation.PROGRESS),
      JellyfinPendingOps.operationKey(identity.copy(accountId = "other"), JellyfinPendingOperation.PROGRESS),
    )
    val item =
      JellyfinItem(
        id = "item",
        name = "Episode",
        type = "Episode",
        playbackPositionTicks = 1_000L,
      )
    val ops =
      listOf(
        JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.FAVORITE, updatedAt = 1_500L),
        JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.PROGRESS, positionTicks = 5_000L, updatedAt = 2_000L),
      )
    val overlaid = JellyfinPendingOps.overlay(item, ops)!!
    assertEquals(5_000L, overlaid.playbackPositionTicks)
    assertTrue(overlaid.isFavorite)

    val serverNewer = JellyfinPendingOps.overlay(item, ops, serverLastPlayedEpochMillis = 3_000L)!!
    assertEquals("newer server progress wins", 1_000L, serverNewer.playbackPositionTicks)
    assertTrue("favorite overlay is unaffected by server progress", serverNewer.isFavorite)
    assertEquals(
      listOf(JellyfinPendingOperation.PROGRESS),
      JellyfinPendingOps.staleOperations(ops, 3_000L).map { it.operation },
    )

    val deleteOp = listOf(JellyfinPendingOps.pendingOp(identity, JellyfinPendingOperation.DELETE, updatedAt = 2_500L))
    assertNull(JellyfinPendingOps.overlay(item, deleteOp))
  }

  @Test
  fun callerSuppliedHeadersKeepTheirExistingOverrideBehavior() {
    val itemHeaders =
      linkedMapOf(
        "Authorization" to "Bearer item",
        "Referer" to "https://generated.example/",
        "User-Agent" to "generated-agent",
      )
    val callerHeaders = mapOf("Authorization" to "Bearer item")

    assertEquals(
      itemHeaders,
      PlaybackHttpHeaders.forPlaybackItem(
        itemHeaders = itemHeaders,
        callerSuppliedHeaders = callerHeaders,
        defaultHeaders = mapOf("X-Configured" to "retained only for headerless items"),
      ),
    )
  }
}
