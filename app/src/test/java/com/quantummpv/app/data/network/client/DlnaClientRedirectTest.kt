package com.quantummpv.app.data.network.client

import com.quantummpv.app.domain.network.NetworkConnection
import com.quantummpv.app.domain.network.NetworkProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class DlnaClientRedirectTest {
  @Test
  fun aRedirectedDescriptionIsNotFollowedToAnotherHost() {
    val requests = AtomicInteger()
    ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { server ->
      val worker =
        thread {
          while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            socket.use {
              requests.incrementAndGet()
              it.getInputStream().read(ByteArray(2048))
              it.getOutputStream().write(
                "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.2:9/x.xml\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                  .toByteArray(),
              )
            }
          }
        }
      val client =
        DlnaClient(
          NetworkConnection(
            name = "t",
            protocol = NetworkProtocol.DLNA,
            host = "127.0.0.1",
            port = server.localPort,
            path = "/desc/",
          ),
        )
      val result = runBlocking { client.connect() }
      server.close()
      worker.join(2000)
      assertTrue(result.isFailure)
      assertEquals(1, requests.get())
      assertTrue(!client.isConnected())
    }
  }
}
