/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.quantummpv.app.data.network.client.DlnaXml
import com.quantummpv.app.domain.network.NetworkPath
import com.quantummpv.app.network.SharedHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A media server found on the local network, ready to prefill a connection. */
internal data class DlnaSuggestion(
  val name: String,
  val host: String,
  val port: Int,
  val path: String,
  val useHttps: Boolean,
)

/** Foreground SSDP discovery, run only when the user asks; sockets and HTTP requests are bounded to the active scan. */
internal class DlnaServerDiscovery(
  context: Context,
) {
  private companion object {
    const val MAX_DESCRIPTION_ATTEMPTS = 2
    const val DESCRIPTION_WORKERS = 4
  }

  private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)

  // No redirects: the description must come from the host that answered the search.
  private val http =
    SharedHttpClient.derive {
      callTimeout(3, TimeUnit.SECONDS)
      followRedirects(false)
      followSslRedirects(false)
    }

  @Suppress("DEPRECATION")
  suspend fun discover(onServer: (DlnaSuggestion) -> Unit) =
    coroutineScope {
      val networks =
        runCatching {
          manager?.allNetworks.orEmpty().filter { network ->
            val caps = manager?.getNetworkCapabilities(network)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
              caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
          }
        }.getOrDefault(emptyList())
      val seen = ConcurrentHashMap.newKeySet<String>()
      // Use each local network even if mobile data is the default route.
      val scanNetworks: List<Network?> = networks.ifEmpty { listOf(null) }
      scanNetworks.forEach { network ->
        launch(Dispatchers.IO) { scanNetwork(network, seen, onServer) }
      }
    }

  private suspend fun scanNetwork(
    network: Network?,
    seen: MutableSet<String>,
    onServer: (DlnaSuggestion) -> Unit,
  ) {
    try {
      val networkHttp =
        if (network == null) {
          http
        } else {
          http
            .newBuilder()
            .socketFactory(network.socketFactory)
            .dns { host -> network.getAllByName(host).toList() }
            .build()
        }
      coroutineScope { DatagramSocket().use { socket ->
        network?.bindSocket(socket)
        socket.soTimeout = 500
        val searchTypes = listOf("urn:schemas-upnp-org:device:MediaServer:1", "ssdp:all")
        val searches =
          searchTypes.map { type ->
            (
              "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
                "ST: $type\r\n\r\n"
            ).toByteArray(Charsets.US_ASCII)
          }
        val target = InetAddress.getByName("239.255.255.250")
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6)
        var nextSearch = 0L
        // Routers, TVs and casting devices answer ssdp:all on every search too; two looks at each
        // description (one may time out) are enough to tell they have no ContentDirectory.
        val failures = ConcurrentHashMap<String, Int>()
        val pending = ConcurrentHashMap.newKeySet<String>()
        val workers = Semaphore(DESCRIPTION_WORKERS)
        while (currentCoroutineContext().isActive && System.nanoTime() < end && seen.size < 100) {
          if (System.nanoTime() >= nextSearch) {
            searches.forEach { message ->
              runCatching { socket.send(DatagramPacket(message, message.size, target, 1900)) }
            }
            nextSearch = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
          }
          val packet = DatagramPacket(ByteArray(16 * 1024), 16 * 1024)
          try {
            socket.receive(packet)
          } catch (_: SocketTimeoutException) {
            continue
          }
          val response = String(packet.data, packet.offset, packet.length, Charsets.ISO_8859_1)
          val location =
            response
              .lineSequence()
              .mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon > 0 && line.substring(0, colon).trim().equals("location", true)) {
                  line.substring(colon + 1).trim()
                } else {
                  null
                }
              }.firstOrNull()
              ?.toHttpUrlOrNull() ?: continue
          // Only the device that answered may name the description host; a spoofed LOCATION cannot
          // make the app fetch from another machine.
          val sender = packet.address?.hostAddress
          if (location.username.isNotEmpty() ||
            location.password.isNotEmpty() ||
            location.query != null ||
            location.fragment != null ||
            sender == null ||
            location.host != sender.substringBefore('%') ||
            seen.contains(location.toString()) ||
            (failures[location.toString()] ?: 0) >= MAX_DESCRIPTION_ATTEMPTS ||
            !pending.add(location.toString())
          ) {
            continue
          }
          val path =
            runCatching { NetworkPath.from(location.pathSegments.joinToString("/")).value }.getOrNull()
          if (path == null) {
            pending.remove(location.toString())
            continue
          }
          // Descriptions are fetched beside the receive loop so a slow device cannot eat the scan window.
          launch(Dispatchers.IO) {
            try {
              val suggestion =
                workers.withPermit {
                  runCatching {
                    networkHttp.newCall(Request.Builder().url(location).get().build()).execute().use { result ->
                      if (!result.isSuccessful) return@use null
                      val device = DlnaXml.description(DlnaXml.readBounded(result.body.byteStream()), location)
                      DlnaSuggestion(
                        name = device.name.ifBlank { location.host },
                        host = location.host,
                        port = location.port,
                        path = path,
                        useHttps = location.isHttps,
                      )
                    }
                  }.getOrNull()
                }
              if (suggestion != null) {
                seen.add(location.toString())
                if (isActive) onServer(suggestion)
              } else {
                failures.merge(location.toString(), 1, Int::plus)
              }
            } finally {
              pending.remove(location.toString())
            }
          }
        }
      } }
    } catch (_: java.io.IOException) {
      // Other interfaces may still discover devices; manual entry remains available.
    } catch (_: SecurityException) {
      // Discovery can be unavailable on restricted devices or networks.
    }
  }
}
