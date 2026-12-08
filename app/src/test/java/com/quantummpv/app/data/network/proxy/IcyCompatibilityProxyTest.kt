package com.quantummpv.app.data.network.proxy

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class IcyCompatibilityProxyTest {
  private val loopback = InetAddress.getByName("127.0.0.1")
  private val registered = mutableListOf<String>()
  private val origins = mutableListOf<ServerSocket>()

  @After
  fun tearDown() {
    registered.forEach(IcyCompatibilityProxy::unregister)
    origins.forEach { runCatching { it.close() } }
  }

  private fun bytes(text: String) = text.toByteArray(Charsets.ISO_8859_1)

  @Test
  fun icyStatusLineIsRewrittenAndHeadersKept() {
    val head = "ICY 200 OK\r\nicy-name: Test FM\r\nicy-metaint: 8192\r\n\r\n"
    assertEquals(
      "HTTP/1.0 200 OK\r\nicy-name: Test FM\r\nicy-metaint: 8192\r\n\r\n",
      String(IcyCompatibilityProxy.rewriteResponseHead(bytes(head))!!, Charsets.ISO_8859_1),
    )
    assertEquals("HTTP/1.0 404 Not Found\n\n", String(IcyCompatibilityProxy.rewriteResponseHead(bytes("icy 404 Not Found\n\n"))!!, Charsets.ISO_8859_1))
  }

  @Test
  fun httpResponsesPassThroughUnchanged() {
    val head = bytes("HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\n\r\n")
    assertArrayEquals(head, IcyCompatibilityProxy.rewriteResponseHead(head))
    val redirect = bytes("HTTP/1.1 302 Found\r\nLocation: https://cdn.example/live\r\n\r\n")
    assertArrayEquals(redirect, IcyCompatibilityProxy.rewriteResponseHead(redirect))
  }

  @Test
  fun unsafeOrMalformedResponsesAreRefused() {
    assertNull(IcyCompatibilityProxy.rewriteResponseHead(bytes("HTTP/1.1 302 Found\r\nLocation: file:///data/x\r\n\r\n")))
    assertNull(IcyCompatibilityProxy.rewriteResponseHead(bytes("ICY 301 Moved\r\nlocation: rtmp://evil/x\r\n\r\n")))
    assertNull(IcyCompatibilityProxy.rewriteResponseHead(bytes("HTTP/1.1 302 Found\r\nLocation: other/path\r\n\r\n")))
    assertNull(IcyCompatibilityProxy.rewriteResponseHead(bytes("<html>\r\n\r\n")))
    assertNull(IcyCompatibilityProxy.rewriteResponseHead(bytes("ICY OK\r\n\r\n")))
  }

  @Test
  fun originParsingRejectsWhatTheRelayMustNotServe() {
    assertNull(IcyCompatibilityProxy.parseOrigin("https://radio.example/;"))
    assertNull(IcyCompatibilityProxy.parseOrigin("http://user:pass@radio.example/;"))
    assertNull(IcyCompatibilityProxy.parseOrigin("http://radio.example\r\nX-Evil: 1/;"))
    assertNull(IcyCompatibilityProxy.parseOrigin("http://radio.example:99999/;"))
    assertNull(IcyCompatibilityProxy.parseOrigin("ftp://radio.example/;"))

    val origin = IcyCompatibilityProxy.parseOrigin("http://Radio.Example:8000/;stream/1?a=b c#frag")!!
    assertEquals("Radio.Example", origin.host)
    assertEquals(8000, origin.port)
    assertEquals("/;stream/1?a=b%20c", origin.requestTarget)
    assertEquals("Radio.Example:8000", origin.hostHeader)
    assertEquals("radio.example", IcyCompatibilityProxy.parseOrigin("http://radio.example")!!.hostHeader)
    assertEquals("[::1]:8000", IcyCompatibilityProxy.parseOrigin("http://[::1]:8000/;")!!.hostHeader)
  }

  @Test
  fun originRequestUsesRegisteredTargetAndReplacesHopHeaders() {
    val origin = IcyCompatibilityProxy.parseOrigin("http://radio.example:8000/;stream/1")!!
    val request =
      IcyCompatibilityProxy.buildOriginRequest(
        "GET",
        "HTTP/1.1",
        listOf("Host: 127.0.0.1:1234", "Connection: keep-alive", "Icy-MetaData: 1", "garbage", ""),
        origin,
      )
    assertEquals(
      "GET /;stream/1 HTTP/1.1\r\nIcy-MetaData: 1\r\nHost: radio.example:8000\r\nConnection: close\r\n\r\n",
      request,
    )
  }

  @Test
  fun oversizedHeadsAreRejected() {
    assertNull(IcyCompatibilityProxy.readHead(ByteArrayInputStream(ByteArray(9 * 1024) { 'a'.code.toByte() }), 5_000))
    val manyLines = "X: y\r\n".repeat(4_000) + "\r\n"
    assertNull(IcyCompatibilityProxy.readHead(ByteArrayInputStream(bytes(manyLines)), 5_000))
    assertNull(IcyCompatibilityProxy.readHead(ByteArrayInputStream(bytes("GET / HTTP/1.1\r\n")), 5_000))
    assertNotNull(IcyCompatibilityProxy.readHead(ByteArrayInputStream(bytes("GET / HTTP/1.1\r\n\r\nbody")), 5_000))
  }

  @Test
  fun registerRefusesUrlsItCannotRelay() {
    assertNull(IcyCompatibilityProxy.register("https", "https://radio.example/;"))
    assertNull(IcyCompatibilityProxy.register("credentials", "http://u:p@radio.example/;"))
  }

  @Test
  fun relaysRegisteredOriginOnlyAndClosesOnUnregister() {
    val originRequest = AtomicReference<String>()
    val originServer = ServerSocket(0, 4, loopback).also(origins::add)
    val originClosed = CountDownLatch(1)
    thread(isDaemon = true) {
      originServer.accept().use { socket ->
        val head = IcyCompatibilityProxy.readHead(socket.getInputStream(), 5_000)
        originRequest.set(head?.let { String(it, Charsets.ISO_8859_1) })
        socket.getOutputStream().apply {
          write(bytes("ICY 200 OK\r\nicy-metaint: 8192\r\n\r\nAUDIO"))
          flush()
        }
        // Hold the stream open like a live mount until the relay drops it.
        runCatching { while (socket.getInputStream().read() >= 0) Unit }
        originClosed.countDown()
      }
    }

    val relayUrl = IcyCompatibilityProxy.register("live", "http://127.0.0.1:${originServer.localPort}/;stream/1")!!
    registered += "live"
    val relay = URI(relayUrl)
    assertEquals("127.0.0.1", relay.host)
    val token = relay.rawPath.removePrefix("/").substringBefore('/')
    assertTrue("token must be long and random", token.length >= 32)
    assertTrue(relay.rawPath.endsWith("/;stream/1"))

    // A wrong token never reaches the origin.
    assertTrue(request(relay.port, "/not-a-token/;stream/1").startsWith("HTTP/1.0 404"))

    Socket(loopback, relay.port).use { client ->
      client.soTimeout = 5_000
      // The path after the token is ignored: only the registered origin target is fetched.
      client.getOutputStream().write(bytes("GET /$token/elsewhere?x=1 HTTP/1.1\r\nHost: 127.0.0.1\r\nIcy-MetaData: 1\r\n\r\n"))
      val received = readUntil(client, "AUDIO")
      assertTrue(received, received.startsWith("HTTP/1.0 200 OK\r\nicy-metaint: 8192\r\n\r\n"))
      val forwarded = originRequest.get()
      assertTrue(forwarded, forwarded.startsWith("GET /;stream/1 HTTP/1.1\r\n"))
      assertTrue(forwarded, forwarded.contains("Host: 127.0.0.1:${originServer.localPort}\r\n"))
      assertTrue(forwarded, forwarded.contains("Icy-MetaData: 1\r\n"))

      IcyCompatibilityProxy.unregister("live")
      registered -= "live"
      assertFalse("relay must close the player socket on unregister", readsMoreData(client))
      assertTrue("relay must close the origin socket on unregister", originClosed.await(5, TimeUnit.SECONDS))
    }
  }

  private fun request(
    port: Int,
    path: String,
  ): String =
    Socket(loopback, port).use { socket ->
      socket.soTimeout = 5_000
      socket.getOutputStream().write(bytes("GET $path HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n"))
      String(socket.getInputStream().readBytes(), Charsets.ISO_8859_1)
    }

  private fun readUntil(
    socket: Socket,
    marker: String,
  ): String {
    val received = ByteArrayOutputStream()
    val input = socket.getInputStream()
    while (!String(received.toByteArray(), Charsets.ISO_8859_1).contains(marker)) {
      val byte = input.read()
      if (byte < 0) break
      received.write(byte)
    }
    return String(received.toByteArray(), Charsets.ISO_8859_1)
  }

  /** True only if the peer keeps the socket open (a read timeout); EOF or reset means closed. */
  private fun readsMoreData(socket: Socket): Boolean =
    try {
      socket.getInputStream().read() >= 0
    } catch (_: SocketTimeoutException) {
      true
    } catch (_: IOException) {
      false
    }
}
