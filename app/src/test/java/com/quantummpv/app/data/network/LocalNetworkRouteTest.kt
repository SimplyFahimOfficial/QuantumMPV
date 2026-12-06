package com.quantummpv.app.data.network

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LocalNetworkRouteTest {
  @Test
  fun onlyPrivateAddressLiteralsAreRoutedToALan() {
    listOf("192.168.1.5", "10.0.0.2", "172.16.4.1", "169.254.1.1", "[fe80::1]", "fd00::5").forEach {
      assertNotNull(it, LocalNetworkRoute.privateLiteral(it))
    }
    listOf("8.8.8.8", "nas.local", "2001:4860::8888").forEach {
      assertNull(it, LocalNetworkRoute.privateLiteral(it))
    }
  }
}
