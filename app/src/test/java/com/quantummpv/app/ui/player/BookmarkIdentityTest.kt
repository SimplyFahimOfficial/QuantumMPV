package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BookmarkIdentityTest {
  @Test
  fun localContentAndFileUrisUseLocalIdentity() {
    assertEquals("local:content://media/external/video/1", BookmarkIdentity.forMedia("x", "content://media/external/video/1"))
    assertEquals("local:file:///storage/emulated/0/a.mp4", BookmarkIdentity.forMedia("x", "file:///storage/emulated/0/a.mp4"))
    assertEquals("local:/sdcard/a.mp4", BookmarkIdentity.forMedia("x", "/sdcard/a.mp4"))
  }

  @Test
  fun remoteIdentityDropsCredentialsFragmentAndDefaultPort() {
    assertEquals(
      "remote:https://example.com/a/b.mp4?x=1",
      BookmarkIdentity.remoteMediaId("HTTPS://user:secret@Example.com:443/a/b.mp4?x=1#t=10"),
    )
    assertEquals(
      "remote:smb://nas/share/video.mkv",
      BookmarkIdentity.remoteMediaId("smb://user:pass@NAS/share/video.mkv#frag"),
    )
    assertEquals(
      "remote:http://example.com:8080/a.mp4",
      BookmarkIdentity.remoteMediaId("http://example.com:8080/a.mp4"),
    )
    val id = BookmarkIdentity.remoteMediaId("https://u:p@host/path")
    assertFalse(id.contains("u") && id.contains("p@"))
    assertFalse(id.contains("@"))
    assertFalse(id.contains("#"))
  }

  @Test
  fun audiobookAndOpaqueMediaKeepSeparateIdentity() {
    assertEquals(
      "audiobook:42",
      BookmarkIdentity.forMedia("stable", "content://x", isAudiobook = true, audiobookId = 42L),
    )
    assertEquals(
      "item:stable-1",
      BookmarkIdentity.forMedia("stable-1", "opaque:whatever"),
    )
    assertEquals(
      "item:stable-2",
      BookmarkIdentity.forMedia("stable-2", ""),
    )
  }
}
