package com.quantummpv.app.utils.media

import android.net.Uri
import com.quantummpv.app.ui.player.DeclaredPlaybackMediaKind
import com.quantummpv.app.ui.player.PlaybackItem
import com.quantummpv.app.ui.player.declaredMediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HttpUtilsTest {
  private fun radio(url: String) = HttpUtils.isDirectRadioUrl(Uri.parse(url))

  private fun relay(url: String) = HttpUtils.requiresIcyRelay(Uri.parse(url))

  @Test
  fun shoutcastAndFastcastMountsAreDirectRadio() {
    assertTrue(radio("http://radio.example:8000/;"))
    assertTrue(radio("http://radio.example:8000/;/"))
    assertTrue(radio("http://radio.example:8000/;stream/1"))
    assertTrue(radio("https://radio.example/;stream/1"))
    assertTrue(radio("http://radio.example:8000/;?type=http&nocache=1"))
    assertTrue(radio("http://radio.example:8000/;#live"))
    assertTrue(radio("http://s3.fastcast4u.com:5000/proxy/abc123"))
    assertTrue(radio("https://eu1.fastcast4u.com/proxy/abc123/?mp=/stream"))
  }

  @Test
  fun ordinaryUrlsAreNotDirectRadio() {
    assertFalse(radio("http://radio.example:8000/live.mp3"))
    assertFalse(radio("http://radio.example:8000/;stream.mp3"))
    assertFalse(radio("https://example.com/proxy/abc123"))
    assertFalse(radio("https://fastcast4u.com.evil.example/proxy/abc123"))
    assertFalse(radio("https://example.com/watch?v=;"))
    assertFalse(radio("ftp://radio.example/;"))
    assertFalse(radio("rtmp://radio.example/;"))
    assertFalse(radio("http:///;"))
    assertFalse(HttpUtils.isDirectRadioUrl(null))
  }

  @Test
  fun onlyPlainHttpShoutcastStyleMountsUseTheIcyRelay() {
    assertTrue(relay("http://radio.example:8000/;"))
    assertTrue(relay("http://radio.example:8000/;stream.mp3"))
    assertTrue(relay("http://radio.example:8000/;stream/1?x=1"))
    assertTrue(relay("http://s3.fastcast4u.com:5000/proxy/abc123"))
    assertFalse(relay("https://radio.example:8000/;"))
    assertFalse(relay("https://s3.fastcast4u.com/proxy/abc123"))
    assertFalse(relay("http://radio.example:8000/live.mp3"))
    assertFalse(relay("http://example.com/page?a=/;"))
    assertFalse(HttpUtils.requiresIcyRelay(null))
  }

  @Test
  fun radioUserAgentIsNotABrowser() {
    assertFalse(HttpUtils.DIRECT_RADIO_USER_AGENT.contains("Mozilla", ignoreCase = true))
  }

  @Test
  fun ytdlHookExclusionsMatchRadioMountsOnly() {
    // ytdl_hook matches Lua patterns against the lowercased URL after "scheme://".
    val patterns =
      HttpUtils.directRadioHookExclusions.map { lua ->
        Regex(lua.replace("%.", "\\.").replace("%d", "\\d").replace("%-", "\\-"))
      }

    fun excluded(urlAfterScheme: String) = patterns.any { it.containsMatchIn(urlAfterScheme) }
    assertTrue(excluded("radio.example:8000/;"))
    assertTrue(excluded("radio.example:8000/;stream/1?x=1"))
    assertTrue(excluded("s3.fastcast4u.com:5000/proxy/abc123/"))
    assertTrue(excluded("eu1.fastcast4u.com/proxy/abc123#t"))
    assertFalse(excluded("www.youtube.com/watch?v=abc"))
    assertFalse(excluded("example.com/a/;"))
    assertFalse(excluded("example.com/proxy/abc123"))
  }

  @Test
  fun radioMountsAreDeclaredAudio() {
    assertEquals(DeclaredPlaybackMediaKind.AUDIO, PlaybackItem.fromUri("http://radio.example:8000/;").declaredMediaKind())
    assertEquals(DeclaredPlaybackMediaKind.UNKNOWN, PlaybackItem.fromUri("https://example.com/watch").declaredMediaKind())
  }
}
