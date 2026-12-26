package com.quantummpv.app.domain.syncplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class SyncplayEndpointTest {
  @Test
  fun parsesHostnamesIpv4SchemesAndIpv6Literals() {
    assertEquals(SyncplayEndpoint("example.org", 8999), SyncplayEndpoint.parse("example.org", 8999))
    assertEquals(SyncplayEndpoint("127.0.0.1", 8998), SyncplayEndpoint.parse("127.0.0.1", 8998))
    assertEquals(SyncplayEndpoint("example.org", 9001), SyncplayEndpoint.parse("syncplay://example.org:9001", 8999))
    assertEquals(SyncplayEndpoint("2001:db8::1", 8999), SyncplayEndpoint.parse("2001:db8::1", 8999))
    assertEquals(SyncplayEndpoint("2001:db8::1", 8999), SyncplayEndpoint.parse("[2001:db8::1]", 8999))
    assertEquals(SyncplayEndpoint("2001:db8::1", 9100), SyncplayEndpoint.parse("syncplay://[2001:db8::1]:9100", 8999))
    assertEquals(SyncplayEndpoint("::1", 8999), SyncplayEndpoint.parse("  [::1]  ", 8999))
    assertEquals(SyncplayEndpoint("my_nas", 8999), SyncplayEndpoint.parse("my_nas", 8999))
    assertEquals(SyncplayEndpoint("b\u00fccher.de", 9000), SyncplayEndpoint.parse("b\u00fccher.de:9000", 8999))
  }

  @Test
  fun rejectsMalformedEndpoints() {
    val malformed =
      listOf(
        "",
        "   ",
        "bad host",
        "host\nnet",
        "http://example.org",
        "syncplay://user@example.org",
        "syncplay://example.org/path",
        "syncplay://example.org?x=1",
        "syncplay://example.org#frag",
        "example.org:notaport",
        "2001:zz::1",
        "[::1]:8999:extra",
        "user@my_nas",
        "my_nas:port",
      )
    malformed.forEach {
      val failed = runCatching { SyncplayEndpoint.parse(it, 8999) }.isFailure
      assertTrue("Expected malformed endpoint to be rejected: $it", failed)
    }
    assertTrue(runCatching { SyncplayEndpoint.parse("example.org", 0) }.isFailure)
    assertTrue(runCatching { SyncplayEndpoint.parse("example.org", 70000) }.isFailure)
  }

  @Test
  fun resolvesCustomHostsWithoutRedirectingAndKeepsOfficialFallback() {
    val expected = listOf(java.net.InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1)))
    assertEquals(expected, resolveSyncplayAddresses("custom.example") { expected })

    val fallback =
      runCatching {
        resolveSyncplayAddresses("syncplay.pl") { throw UnknownHostException("syncplay.pl") }
      }.getOrThrow()
    assertEquals(listOf("151.80.32.178"), fallback.map { it.hostAddress })

    val customFailure = runCatching {
      resolveSyncplayAddresses("custom.example") { throw UnknownHostException("custom.example") }
    }.exceptionOrNull()
    assertTrue(customFailure is UnknownHostException)
  }

  @Test
  fun classifiesConnectionFailures() {
    assertEquals(SyncplayConnectionFailure.NAME_LOOKUP, SyncplayConnectionFailure.from(UnknownHostException()))
    assertEquals(SyncplayConnectionFailure.TIMEOUT, SyncplayConnectionFailure.from(SocketTimeoutException()))
    assertEquals(SyncplayConnectionFailure.REFUSED, SyncplayConnectionFailure.from(ConnectException()))
    assertEquals(SyncplayConnectionFailure.UNREACHABLE, SyncplayConnectionFailure.from(NoRouteToHostException()))
    assertEquals(SyncplayConnectionFailure.PROTOCOL, SyncplayConnectionFailure.from(ProtocolException()))
    assertEquals(SyncplayConnectionFailure.NETWORK, SyncplayConnectionFailure.from(IllegalStateException()))
  }
}
