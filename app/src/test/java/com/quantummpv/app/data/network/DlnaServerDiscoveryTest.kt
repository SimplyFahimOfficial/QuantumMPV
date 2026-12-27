package com.quantummpv.app.data.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class DlnaServerDiscoveryTest {
  private val sender = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 5))
  private val other = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 9))

  @Test
  fun aLocationMustNameTheAnsweringDevice() {
    val none: (String) -> List<InetAddress> = { error("must not resolve") }
    assertTrue(DlnaServerDiscovery.namesSender("192.168.1.5", sender, none))
    assertFalse(DlnaServerDiscovery.namesSender("192.168.1.9", sender, none))
    assertFalse(DlnaServerDiscovery.namesSender("[fe80::1]", sender, none))
  }

  @Test
  fun aHostnameCountsOnlyWhenItResolvesToTheSender() {
    assertTrue(DlnaServerDiscovery.namesSender("nas.home", sender) { listOf(other, sender) })
    assertFalse(DlnaServerDiscovery.namesSender("nas.home", sender) { listOf(other) })
    assertFalse(DlnaServerDiscovery.namesSender("nas.home", sender) { throw java.net.UnknownHostException() })
  }
}
