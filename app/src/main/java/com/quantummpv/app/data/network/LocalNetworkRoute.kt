/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.InetAddress
import javax.net.SocketFactory

/**
 * Android sends an unbound socket through the default network. When that is mobile data (Wi-Fi with no
 * internet, a NAS-only LAN), a LAN address such as 192.168.1.5 is unreachable even though the Wi-Fi or
 * Ethernet network has a route to it. This finds that network for a private address literal.
 */
class LocalNetworkRoute(
  context: Context,
) {
  private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)

  /** A socket factory bound to the LAN that routes [host], or null when the default network already does. */
  @Suppress("DEPRECATION")
  fun socketFactoryFor(host: String): SocketFactory? {
    val address = privateLiteral(host) ?: return null
    val manager = manager ?: return null
    return runCatching {
      val default = manager.activeNetwork
      val defaultRoutes = default?.let { manager.getLinkProperties(it) }?.routes.orEmpty()
      if (defaultRoutes.any { !it.isDefaultRoute && it.matches(address) }) return null
      manager.allNetworks
        .firstOrNull { network ->
          val caps = manager.getNetworkCapabilities(network)
          (
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
              caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
          ) &&
            manager.getLinkProperties(network)?.routes.orEmpty().any { !it.isDefaultRoute && it.matches(address) }
        }?.socketFactory
    }.getOrNull()
  }

  internal companion object {
    private val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    /** The address an IP literal names without any DNS lookup, or null for a hostname. */
    fun literalAddress(host: String): InetAddress? {
      val text = host.trim().removePrefix("[").removeSuffix("]")
      if (!ipv4.matches(text) && ':' !in text) return null
      return runCatching { InetAddress.getByName(text) }.getOrNull()
    }

    /** Only literals: a hostname would be resolved on the default network first, which is the problem. */
    fun privateLiteral(host: String): InetAddress? {
      val address = literalAddress(host) ?: return null
      val ula = address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc
      return address.takeIf { it.isSiteLocalAddress || it.isLinkLocalAddress || ula }
    }
  }
}
