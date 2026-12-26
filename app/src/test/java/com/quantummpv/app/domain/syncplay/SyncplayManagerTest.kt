package com.quantummpv.app.domain.syncplay

import android.content.Context
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SyncplayManagerTest {
  private lateinit var context: Context

  private val hello =
    """{"Hello":{"username":"alice","room":{"name":"room"},"version":"1.2.255","realversion":"1.2.7"}}"""

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    context.getSharedPreferences("syncplay_connection", Context.MODE_PRIVATE).edit().clear().commit()
  }

  private fun manager(handshakeTimeoutMs: Long = 400L) =
    SyncplayManager(
      context = context,
      client = SyncplayClient(readTimeoutMs = 5_000),
      dispatcher = Dispatchers.IO,
      handshakeTimeoutMs = handshakeTimeoutMs,
    )

  private fun waitUntil(timeoutMs: Long = 4_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      if (condition()) return
      Thread.sleep(15)
    }
    assertTrue("Condition not met within ${timeoutMs}ms", condition())
  }

  private class TestServer(payload: String?, private val onHello: () -> Unit = {}) : AutoCloseable {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    @Volatile private var clientSocket: Socket? = null
    val port: Int = server.localPort
    private val worker =
      thread {
        runCatching {
          server.accept().use { socket ->
            clientSocket = socket
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
            reader.readLine()
            onHello()
            if (payload != null) {
              val writer = OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)
              writer.write(payload)
              writer.write("\r\n")
              writer.flush()
              // Keep the socket open until the test closes the server.
              runCatching { while (reader.readLine() != null) { /* drain client traffic */ } }
            } else {
              Thread.sleep(10_000)
            }
          }
        }
      }

    override fun close() {
      runCatching { server.close() }
      runCatching { clientSocket?.close() }
      worker.interrupt()
    }
  }

  @Test
  fun secondSessionSurvivesLateTimeoutFromFirstHandshake() {
    val first = TestServer(payload = null)
    try {
      val manager = manager(handshakeTimeoutMs = 350L)
      manager.connect("127.0.0.1", first.port, "alice", "room", null)
      waitUntil { manager.state.value.isConnecting }
      Thread.sleep(60)

      manager.disconnect()
      val second = TestServer(payload = hello)
      try {
        manager.connect("127.0.0.1", second.port, "alice", "room", null)
        waitUntil { manager.state.value.isConnected }
        assertNull(manager.state.value.connectionFailure)

        Thread.sleep(650)
        assertTrue(manager.state.value.isConnected)
        assertFalse(manager.state.value.connectionFailed)
        assertNull(manager.state.value.connectionFailure)
        assertEquals("alice", manager.state.value.username)
        manager.disconnect()
      } finally {
        second.close()
      }
    } finally {
      first.close()
    }
  }

  @Test
  fun handshakeTimeoutReportsTaxonomyAndMalformedEndpointFailsFast() {
    val silent = TestServer(payload = null)
    try {
      val manager = manager(handshakeTimeoutMs = 150L)
      manager.connect("127.0.0.1", silent.port, "alice", "room", null)
      waitUntil { manager.state.value.connectionFailed }
      assertEquals(SyncplayConnectionFailure.HANDSHAKE_TIMEOUT, manager.state.value.connectionFailure)
    } finally {
      silent.close()
    }

    val manager = manager()
    manager.connect("bad host name", 8999, "alice", "room", null)
    assertTrue(manager.state.value.connectionFailed)
    assertEquals(SyncplayConnectionFailure.INVALID_ENDPOINT, manager.state.value.connectionFailure)
    assertFalse(manager.state.value.isConnecting)
  }

  @Test
  fun invalidHelloIsProtocolFailure() {
    val server = TestServer(payload = """{"Hello":{"username":"","room":{"name":""}}}""")
    try {
      val manager = manager(handshakeTimeoutMs = 2_000L)
      manager.connect("127.0.0.1", server.port, "alice", "room", null)
      waitUntil { manager.state.value.connectionFailed }
      assertEquals(SyncplayConnectionFailure.PROTOCOL, manager.state.value.connectionFailure)
    } finally {
      server.close()
    }
  }
}
