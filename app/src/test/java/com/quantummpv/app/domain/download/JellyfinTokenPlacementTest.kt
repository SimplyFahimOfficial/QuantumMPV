package com.quantummpv.app.domain.download

import android.app.Application
import com.quantummpv.app.data.jellyfin.JellyfinClient
import com.quantummpv.app.domain.jellyfin.JellyfinSessions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class JellyfinTokenPlacementTest {
  @Test
  fun urlsCarryNoTokenAndTheHeaderGoesOnlyToItsServer() {
    assertFalse(JellyfinClient.getStreamUrl("https://jf.example/jellyfin", "item").contains("api_key"))
    assertFalse(JellyfinClient.getImageUrl("https://jf.example", "item", token = "secret").contains("secret"))

    JellyfinSessions.put(1, "https://jf.example/jellyfin", "secret")
    try {
      val own = JellyfinSessions.headersFor("https://jf.example/jellyfin/Videos/item/stream?static=true")
      assertEquals(mapOf("X-Emby-Token" to "secret"), own)
      for (other in listOf(
        "https://jf.example/other/Videos/item/stream",
        "https://jf.example.evil.test/jellyfin/Videos/item/stream",
        "http://jf.example/jellyfin/Videos/item/stream",
      )) {
        assertEquals(other, emptyMap<String, String>(), JellyfinSessions.headersFor(other))
      }
    } finally {
      JellyfinSessions.remove(1)
    }
  }
}
