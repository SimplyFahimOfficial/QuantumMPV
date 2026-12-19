package com.quantummpv.app.domain.syncplay

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ProtocolException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread

class SyncplayClientTest {
  private suspend fun withServer(block: suspend (ServerSocket, (String) -> Unit) -> Unit) {
    val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val writers = mutableListOf<OutputStreamWriter>()
    try {
      block(server) { payload ->
        val worker =
          thread {
            val accepted = server.accept()
            val writer = OutputStreamWriter(accepted.getOutputStream(), StandardCharsets.UTF_8)
            synchronized(writers) { writers += writer }
            writer.write(payload)
            writer.flush()
            runCatching { accepted.close() }
          }
        worker.join(5_000)
      }
    } finally {
      synchronized(writers) { writers.forEach { runCatching { it.close() } } }
      runCatching { server.close() }
    }
  }

  @Test
  fun oversizedOrMalformedLinesFailWithoutEchoingPayload() =
    runBlocking {
      val secret = "{\"Error\":{\"message\":\"private-room-secret\"}}"
      withServer { server, serve ->
        serve("x".repeat(80) + secret + "\n")
        val client = SyncplayClient(maxLineLength = 64)
        assertEquals(Result.success(Unit), client.connect("127.0.0.1", server.localPort))
        val failure = client.listen().exceptionOrNull()
        assertTrue(failure is ProtocolException)
        assertFalse(failure!!.message.orEmpty().contains("private-room-secret"))
        client.disconnect()
      }

      withServer { server, serve ->
        serve("{$secret\n")
        val client = SyncplayClient()
        assertTrue(client.connect("127.0.0.1", server.localPort).isSuccess)
        val failure = client.listen().exceptionOrNull()
        assertTrue(failure is ProtocolException)
        assertFalse(failure!!.message.orEmpty().contains("private-room-secret"))
        client.disconnect()
      }

      withServer { server, serve ->
        serve(secret)
        val client = SyncplayClient()
        assertTrue(client.connect("127.0.0.1", server.localPort).isSuccess)
        val failure = client.listen().exceptionOrNull()
        assertTrue(failure is ProtocolException)
        client.disconnect()
      }
    }

  @Test
  fun silentServerTimesOutOnBoundedRead() =
    runBlocking {
      val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
      try {
        val client = SyncplayClient(readTimeoutMs = 150)
        assertEquals(Result.success(Unit), client.connect("127.0.0.1", server.localPort))
        val failure = client.listen().exceptionOrNull()
        assertTrue(failure is SocketTimeoutException)
        assertEquals(SyncplayConnectionFailure.TIMEOUT, SyncplayConnectionFailure.from(failure!!))
        client.disconnect()
      } finally {
        server.close()
      }
    }
}
