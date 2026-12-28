package com.quantummpv.app.utils

import org.junit.Assert.assertFalse
import org.junit.Test

class CredentialRedactionTest {
  @Test
  fun logLinesLoseCredentials() {
    listOf(
      "Opening smb://me:hunter2@nas/share/a.mkv",
      "Opening rtsp://me:hunter2@cam/live",
      "GET https://jf.example/Videos/1/stream?static=true&api_key=hunter2",
      "Authorization: Basic hunter2",
      "Cookie: sp_dc=hunter2; other=1",
      "X-Emby-Token: hunter2",
    ).forEach { assertFalse(it, "hunter2" in CredentialRedaction.redactMessage(it).orEmpty()) }
  }

  @Test
  fun aSubsonicTokenAndSaltNeverReachALog() {
    val line = CredentialRedaction.redactMessage("Request failed: http://nas/rest/ping?u=me&t=abc123&s=salt9").orEmpty()

    assertFalse(line, "abc123" in line || "salt9" in line)
  }
}
