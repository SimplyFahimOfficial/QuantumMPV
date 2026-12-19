package com.quantummpv.app.data.network.client

import com.quantummpv.app.domain.network.NetworkConnection
import com.quantummpv.app.domain.network.NetworkProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class DlnaClientRedirectTest {
  /** A one-request-per-connection HTTP server that answers each request path with [respond]. */
  private class TinyServer(
    address: String,
    private val respond: (String) -> String,
  ) : AutoCloseable {
    val socket = ServerSocket(0, 8, InetAddress.getByName(address))
    val paths = CopyOnWriteArrayList<String>()
    private val worker =
      thread {
        while (!socket.isClosed) {
          val client = runCatching { socket.accept() }.getOrNull() ?: break
          client.use {
            val line = it.getInputStream().bufferedReader().readLine().orEmpty()
            val path = line.split(' ').getOrElse(1) { "" }
            paths += path
            it.getOutputStream().write(respond(path).toByteArray())
          }
        }
      }

    override fun close() {
      socket.close()
      worker.join(2000)
    }
  }

  private val description =
    """<root xmlns="urn:schemas-upnp-org:device-1-0"><device><serviceList><service>
      <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
      <controlURL>/ctl</controlURL></service></serviceList></device></root>"""

  private fun redirect(to: String) = "HTTP/1.1 302 Found\r\nLocation: $to\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"

  private fun ok(body: String) =
    "HTTP/1.1 200 OK\r\nContent-Type: text/xml\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"

  private fun client(port: Int) =
    DlnaClient(NetworkConnection(name = "t", protocol = NetworkProtocol.DLNA, host = "127.0.0.1", port = port, path = "/desc/"))

  @Test
  fun aRedirectToAnotherHostIsNeverRequested() {
    TinyServer("127.0.0.2") { ok(description) }.use { target ->
      TinyServer("127.0.0.1") { redirect("http://127.0.0.2:${target.socket.localPort}/x.xml") }.use { origin ->
        val dlna = client(origin.socket.localPort)
        assertTrue(runBlocking { dlna.connect() }.isFailure)
        assertEquals(listOf("/desc/"), origin.paths)
        assertEquals(emptyList<String>(), target.paths)
      }
    }
  }

  @Test
  fun aRedirectOnTheSameHostIsFollowed() {
    TinyServer("127.0.0.1") { path -> if (path == "/desc/") redirect("/real.xml") else ok(description) }.use { origin ->
      val dlna = client(origin.socket.localPort)
      assertTrue(runBlocking { dlna.connect() }.isSuccess)
      assertEquals(listOf("/desc/", "/real.xml"), origin.paths)
    }
  }

  @Test
  fun typedAndDiscoveredDescriptionPathsBothBecomeValidUrls() {
    fun url(path: String) =
      DlnaClient(NetworkConnection(name = "t", protocol = NetworkProtocol.DLNA, host = "nas", port = 8200, path = path))
        .descriptionUrl()
        .encodedPath
    assertEquals("/My%20Server/desc.xml", url("/My Server/desc.xml"))
    assertEquals("/a%2Fb/desc.xml", url("/a%2Fb/desc.xml"))
    assertEquals("/desc/", url("/desc/"))
    assertEquals("/100%25/x.xml", url("/100%/x.xml"))
    val withQuery =
      DlnaClient(NetworkConnection(name = "t", protocol = NetworkProtocol.DLNA, host = "nas", port = 8200, path = "/description.xml?device=1&x=%2F"))
        .descriptionUrl()
    assertEquals("/description.xml", withQuery.encodedPath)
    assertEquals("device=1&x=%2F", withQuery.encodedQuery)
  }
}
