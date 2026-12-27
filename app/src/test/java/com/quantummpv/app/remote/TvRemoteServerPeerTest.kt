package com.quantummpv.app.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class TvRemoteServerPeerTest {
  @Test
  fun onlyLocalPeersAreAccepted() {
    listOf("127.0.0.1", "192.168.1.5", "10.0.0.2", "172.16.4.1", "169.254.1.1", "fe80::1", "fd00::5").forEach {
      assertTrue(it, isLocalPeer(InetAddress.getByName(it)))
    }
    listOf("8.8.8.8", "100.64.0.1", "2001:4860::8888").forEach {
      assertFalse(it, isLocalPeer(InetAddress.getByName(it)))
    }
  }
}
